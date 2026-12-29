import 'dart:async';

import 'package:flutter/foundation.dart';

import '../../core/models/enums.dart';
import '../../core/models/json.dart';
import '../../core/network/api_exception.dart';
import '../../core/stomp/stomp_service.dart';
import '../../core/util/geo.dart';
import 'trip_models.dart';
import 'trips_api.dart';

/// Активная поездка, общая для пассажира и водителя.
///
/// Главный источник правды: REST. События STOMP обновляют экран сразу, а затем поездка перечитывается.
class TripController extends ChangeNotifier {
  TripController({required this.api, required this.stomp, required this.isDriver});
  final TripsApi api;
  final StompService stomp;
  final bool isDriver;

  TripDto? trip;
  bool loaded = false;
  Object? loadError;

  Timer? _poll, _recheck;
  VoidCallback? _offResync, _offEvents;
  String? _subscribedTo;
  Future<void>? _refreshing;
  bool _again = false, _disposed = false;

  /// Растёт при каждом изменении. Ответ REST, запрошенный до изменения, устарел и выбрасывается.
  int _revision = 0;

  void start() {
    _offResync = stomp.onResync(refresh);
    unawaited(refresh());
    _poll = Timer.periodic(const Duration(seconds: 10), (_) {
      final t = trip;
      if (t == null) {
        if (!loaded || !stomp.connected) unawaited(refresh());
        return;
      }
      // Водителю события движения не приходят, а о выполненной остановке B2B событий нет вообще (раздел 6).
      // Пока ищем водителя, перепроверяем тоже: пассажир не должен ждать поездку, которую сервер уже закрыл.
      final silent = isDriver || t.orderType == OrderType.B2B_BATCH || t.status == TripStatus.SEARCHING_DRIVER;
      final waitingPayment = t.status == TripStatus.COMPLETED && t.paymentStatus == PaymentStatus.PENDING;
      if ((!t.status.isTerminal && silent) || (!stomp.connected && (!t.status.isTerminal || waitingPayment))) unawaited(refresh());
    });
  }

  Future<void> refresh() {
    if (_refreshing != null) {
      _again = true;
      return _refreshing!;
    }
    return _refreshing = _refresh().whenComplete(() => _refreshing = null);
  }

  Future<void> _refresh() async {
    var attempts = 0;
    do {
      _again = false;
      final revision = _revision, known = trip;
      try {
        var t = await api.active();
        // 204: активной нет. Если мы её показывали, значит она закончилась, и нужен итог.
        if (t == null && known != null) t = await api.byId(known.id);
        if (_disposed) return;
        if (revision != _revision) {
          _again = true;
          continue;
        }
        loaded = true;
        loadError = null;
        _show(t == null ? null : _keepEta(t));
      } catch (e) {
        if (_disposed) return;
        loadError = e;
        notifyListeners();
        return;
      }
    } while (_again && ++attempts < 5);
  }

  void _show(TripDto? t) {
    trip = t;
    if (_subscribedTo != t?.id) {
      _offEvents?.call();
      _subscribedTo = t?.id;
      _offEvents = t == null ? null : stomp.subscribe('/user/queue/trips/${t.id}', _onEvent);
    }
    notifyListeners();
  }

  /// REST не знает времени прибытия, поэтому сохраняем последнее из события, пока не сменился статус.
  TripDto _keepEta(TripDto t) {
    final known = trip, eta = known?.raw['etaSeconds'];
    return eta == null || known!.id != t.id || known.status != t.status ? t : t.patched({'etaSeconds': eta});
  }

  /// Поездка пришла прямо в ответе на действие.
  void adopt(TripDto t) {
    _revision++;
    loaded = true;
    loadError = null;
    final isNew = _subscribedTo != t.id;
    _show(_keepEta(t));
    // Если машин нет, сервер закрывает заказ в ту же секунду, раньше, чем мы успеваем подписаться на его события.
    if (isNew && !t.status.isTerminal) {
      _recheck?.cancel();
      _recheck = Timer(const Duration(seconds: 1), refresh);
    }
  }

  /// Пользователь закрыл итоговый экран.
  void dismiss() {
    _revision++;
    _show(null);
  }

  void _onEvent(Json e) {
    final t = trip;
    if (t == null || e['tripId'] != t.id) return;
    try {
      switch (e['eventType']) {
        case 'TRIP_STATUS_CHANGED':
          if (!t.status.isTerminal && e.enumOrNull('status', TripStatus.values) != null) {
            _patch(t, {
              'status': e['status'],
              'cancellationAllowed': e['cancellationAllowed'],
              'progressPercent': e['progressPercent'],
              // Прошлая оценка относилась к другой точке.
              if (e['status'] != t.status.name) 'etaSeconds': null,
            });
          }
          unawaited(refresh());
        case 'DRIVER_LOCATION_UPDATED':
          if (t.status.isTerminal) return;
          _patch(t, {
            'driver': {
              ...?t.raw.objOrNull('driver'),
              'currentLocation': {'lat': e.number('lat'), 'lng': e.number('lng'), 'heading': e['heading']},
            },
            for (final k in ['etaSeconds', 'coveredDistanceMeters', 'progressPercent', 'cancellationAllowed']) k: e[k],
          });
        case 'PAYMENT_STATUS_CHANGED':
          _patch(t, {'paymentStatus': e['paymentStatus']});
      }
    } on FormatException {
      // Событие не по контракту: просто перечитаем поездку.
      unawaited(refresh());
    }
  }

  void _patch(TripDto t, Json patch) {
    _revision++;
    _show(t.patched(patch));
  }

  Future<void> cancel(String reason) async {
    final id = trip!.id;
    try {
      adopt(await api.cancel(id, reason));
    } on ApiException catch (e) {
      if (e.code == ErrorCode.TRIP_CANCELLATION_THRESHOLD_EXCEEDED && trip?.id == id) _patch(trip!, {'cancellationAllowed': false});
      if (e.status == 409) unawaited(refresh());
      rethrow;
    }
  }

  // --- только водитель

  Future<void> advance(TripStatus target, {GeoPoint? at}) async {
    try {
      adopt(await api.setStatus(trip!.id, target, at: at));
    } on ApiException catch (e) {
      // Обрыв или 409: статус мог измениться без нас, показываем настоящий.
      if (e.status == 409 || e.kind == FailureKind.network) unawaited(refresh());
      rethrow;
    }
  }

  Future<void> completeStop(String stopId) async {
    try {
      adopt(await api.completeStop(trip!.id, stopId));
    } on ApiException {
      unawaited(refresh());
      rethrow;
    }
  }

  @override
  void notifyListeners() {
    if (!_disposed) super.notifyListeners();
  }

  @override
  void dispose() {
    _disposed = true;
    _poll?.cancel();
    _recheck?.cancel();
    _offResync?.call();
    _offEvents?.call();
    super.dispose();
  }
}
