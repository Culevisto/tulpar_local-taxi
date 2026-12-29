import 'dart:math';

import 'package:fake_async/fake_async.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tulpar_mobile/core/models/json.dart';
import 'package:tulpar_mobile/core/stomp/stomp_service.dart';
import 'package:tulpar_mobile/core/stomp/stomp_transport.dart';

class FakeLink implements StompLink {
  FakeLink(this.onClosed);
  final void Function() onClosed;
  final subs = <String, void Function(Json)>{};
  bool closed = false;
  @override
  void Function() subscribe(String destination, void Function(Json) onMessage) {
    subs[destination] = onMessage;
    return () => subs.remove(destination);
  }

  @override
  void send(String destination, Json body) {}
  @override
  void close() => closed = true;
}

class FakeTransport implements StompTransport {
  final attempts = <Duration>[], links = <FakeLink>[], headers = <Map<String, String>>[];
  final watch = Stopwatch();
  Object? failure;
  late Duration Function() elapsed;
  @override
  Future<StompLink> open(Map<String, String> h, {required void Function() onClosed}) async {
    attempts.add(elapsed());
    headers.add(h);
    if (failure != null) throw failure!;
    final l = FakeLink(onClosed);
    links.add(l);
    return l;
  }
}

void main() {
  (StompService, FakeTransport) make(FakeAsync async, {List<bool>? rejects}) {
    final t = FakeTransport()..elapsed = () => async.elapsed;
    final s = StompService(
      transport: t,
      random: Random(1),
      connectHeaders: ({required afterReject}) async {
        rejects?.add(afterReject);
        return {'Authorization': 'Bearer x'};
      },
    );
    return (s, t);
  }

  test('пауза растёт вдвое и не превышает 30 секунд с разбросом 20 %', () {
    fakeAsync((async) {
      final (s, t) = make(async);
      t.failure = StateError('down');
      s.start();
      async.elapse(const Duration(minutes: 4));
      expect(s.reconnecting, isTrue);
      final gaps = [for (var i = 1; i < t.attempts.length; i++) (t.attempts[i] - t.attempts[i - 1]).inMilliseconds / 1000];
      for (final (i, base) in const [1, 2, 4, 8, 16, 30, 30, 30].indexed) {
        expect(gaps[i], inInclusiveRange(base * 0.8, base * 1.2), reason: 'gap $i');
      }
      s.dispose();
    });
  });

  test('после каждого подключения подписки восстановлены и выполнен resync', () {
    fakeAsync((async) {
      final (s, t) = make(async);
      var resyncs = 0;
      final got = <Json>[];
      s
        ..onResync(() async => resyncs++)
        ..subscribe('/user/queue/driver/offers', got.add)
        ..start();
      async.flushMicrotasks();
      expect((s.connected, resyncs), (true, 1));
      t.links.single.onClosed();
      expect(s.connected, isFalse);
      async.elapse(const Duration(seconds: 2));
      expect((s.connected, resyncs), (true, 2));
      t.links.last.subs['/user/queue/driver/offers']!({'n': 1});
      expect(got, [
        {'n': 1},
      ]);
      s.dispose();
      expect(t.links.last.closed, isTrue);
      async.elapse(const Duration(minutes: 5));
      expect(t.attempts, hasLength(2));
    });
  });

  test('ошибка одного resync не мешает остальным', () {
    fakeAsync((async) {
      final (s, _) = make(async);
      var ok = 0;
      s
        ..onResync(() async => throw StateError('x'))
        ..onResync(() async => ok++)
        ..start();
      async.flushMicrotasks();
      expect(ok, 1);
      s.dispose();
    });
  });

  test('отклонённый CONNECT просит обновить токен', () {
    fakeAsync((async) {
      final rejects = <bool>[];
      final (s, t) = make(async, rejects: rejects);
      t.failure = const StompRejected('expired');
      s.start();
      async.flushMicrotasks();
      t.failure = null;
      async.elapse(const Duration(seconds: 2));
      expect(rejects, [false, true]);
      expect(s.connected, isTrue);
      s.dispose();
    });
  });

  test('возврат приложения на экран не ждёт паузу', () {
    fakeAsync((async) {
      final (s, t) = make(async);
      t.failure = StateError('down');
      s.start();
      async.elapse(const Duration(seconds: 40));
      final before = t.attempts.length;
      t.failure = null;
      s.reconnectNow();
      async.flushMicrotasks();
      expect((t.attempts.length, s.connected), (before + 1, true));
      s.dispose();
    });
  });
}
