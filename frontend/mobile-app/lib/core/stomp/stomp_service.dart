import 'dart:async';
import 'dart:math';

import 'package:flutter/foundation.dart';

import '../models/json.dart';
import 'stomp_transport.dart';

class _Subscription {
  _Subscription(this.destination, this.onMessage);
  final String destination;
  final void Function(Json) onMessage;
  void Function()? off;
}

/// Держит соединение: переподключается с растущей паузой, восстанавливает подписки и после КАЖДОГО
/// подключения просит экраны перечитать состояние через REST (обязательное правило раздела 10).
class StompService extends ChangeNotifier {
  StompService({required this.transport, required this.connectHeaders, Random? random}) : _random = random ?? Random();

  final StompTransport transport;

  /// [afterReject] true: сервер отклонил прошлый CONNECT, токен нужно обновить.
  final Future<Map<String, String>> Function({required bool afterReject}) connectHeaders;
  final Random _random;

  static const _firstDelay = Duration(seconds: 1);
  static const maxDelay = Duration(seconds: 30);
  static const _stableAfter = Duration(seconds: 10);

  final List<_Subscription> _subs = [];
  final List<Future<void> Function()> _resync = [];
  StompLink? _link;
  Timer? _retry, _stable;
  int _attempt = 0, _generation = 0;
  bool _running = false, _connecting = false, _rejected = false, _disposed = false;

  bool get connected => _link != null;

  /// Запущен, но связи нет: показываем плашку «переподключаемся».
  bool get reconnecting => _running && _link == null && _attempt > 0;

  void start() {
    if (_running) return;
    _running = true;
    _attempt = 0;
    _connect();
  }

  void stop() {
    _running = false;
    _generation++;
    _connecting = false;
    _retry?.cancel();
    _stable?.cancel();
    _drop()?.close();
    _notify();
  }

  /// Приложение вернулось на экран или появилась сеть: не ждём окончания паузы.
  void reconnectNow() {
    if (!_running || _connecting) return;
    if (_link != null) {
      _runResync();
      return;
    }
    _retry?.cancel();
    _connect();
  }

  VoidCallback subscribe(String destination, void Function(Json) onMessage) {
    final s = _Subscription(destination, onMessage);
    _subs.add(s);
    s.off = _link?.subscribe(destination, onMessage);
    return () {
      _subs.remove(s);
      s.off?.call();
      s.off = null;
    };
  }

  VoidCallback onResync(Future<void> Function() action) {
    _resync.add(action);
    return () => _resync.remove(action);
  }

  bool send(String destination, Json body) {
    final link = _link;
    if (link == null) return false;
    link.send(destination, body);
    return true;
  }

  static Duration backoff(int attempt, Random random) {
    final base = _firstDelay * pow(2, min(attempt, 5)).toInt();
    final capped = base > maxDelay ? maxDelay : base;
    // Разброс ±20 %, чтобы после сбоя сервера все телефоны не пришли в одну секунду.
    return capped * (0.8 + random.nextDouble() * 0.4);
  }

  Future<void> _connect() async {
    if (_connecting) return;
    _connecting = true;
    final generation = ++_generation;
    try {
      final headers = await connectHeaders(afterReject: _rejected);
      if (generation != _generation) return;
      final link = await transport.open(headers, onClosed: () => _onClosed(generation));
      if (generation != _generation) return link.close();
      _connecting = false;
      _rejected = false;
      _link = link;
      for (final s in _subs) {
        s.off = link.subscribe(s.destination, s.onMessage);
      }
      _stable = Timer(_stableAfter, () => _attempt = 0);
      _notify();
      _runResync();
    } catch (e) {
      if (generation != _generation) return;
      _connecting = false;
      _rejected = e is StompRejected;
      _scheduleRetry();
    }
  }

  void _runResync() {
    for (final action in [..._resync]) {
      // Ошибку показывает сам экран; здесь важно, чтобы одна неудача не помешала остальным.
      unawaited(action().catchError((Object _) {}));
    }
  }

  void _onClosed(int generation) {
    if (generation != _generation) return;
    _drop();
    if (_running) _scheduleRetry();
  }

  StompLink? _drop() {
    final link = _link;
    _link = null;
    _stable?.cancel();
    for (final s in _subs) {
      s.off = null;
    }
    return link;
  }

  void _scheduleRetry() {
    _retry?.cancel();
    _retry = Timer(backoff(_attempt++, _random), _connect);
    _notify();
  }

  void _notify() {
    if (!_disposed) notifyListeners();
  }

  @override
  void dispose() {
    _disposed = true;
    stop();
    super.dispose();
  }
}
