import 'dart:async';
import 'dart:convert';

import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:tulpar_mobile/core/network/api_client.dart';
import 'package:tulpar_mobile/core/network/api_exception.dart';
import 'package:tulpar_mobile/core/network/token_manager.dart';
import 'package:tulpar_mobile/core/storage/secure_store.dart';
import 'package:tulpar_mobile/core/util/server_clock.dart';

final uuidV4 = RegExp(r'^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$');

http.Response json(Object? body, [int status = 200, Map<String, String> headers = const {}]) =>
    http.Response(jsonEncode(body), status, headers: {'content-type': 'application/json', ...headers});
http.Response problem(int status, String code, {Map<String, String> headers = const {}, List<Object>? fields}) => json(
  {'title': code, 'status': status, 'detail': 'detail', 'errorCode': code, 'traceId': 'trace-1', 'fieldErrors': ?fields},
  status,
  {'content-type': 'application/problem+json', ...headers},
);
Map<String, String> tokenJson(int n) => {
  'accessToken': 'access$n',
  'accessTokenExpiresAt': DateTime.now().toUtc().add(const Duration(minutes: 15)).toIso8601String(),
  'refreshToken': 'refresh$n',
  'refreshTokenExpiresAt': DateTime.now().toUtc().add(const Duration(days: 30)).toIso8601String(),
};

void main() {
  late MemorySecureStore store;
  late TokenManager tokens;
  late List<http.Request> log;

  Future<ApiClient> client(FutureOr<http.Response> Function(http.Request) handler, {bool signedIn = true}) async {
    store = MemorySecureStore();
    tokens = TokenManager(store);
    log = [];
    final c = ApiClient(
      baseUrl: 'http://localhost:8080/api/v1',
      httpClient: MockClient((r) async {
        log.add(r);
        return handler(r);
      }),
      tokens: tokens,
      serverClock: ServerClock(),
      language: () => 'ky',
    );
    if (signedIn) await tokens.save(Tokens.fromJson(tokenJson(1)));
    return c;
  }

  test('заголовки раздела 1.2', () async {
    final c = await client((_) => json({}));
    await c.get('/users/me');
    await c.postIdempotent('/trips', body: {'quoteId': 'q'});
    final [get, post] = log;
    expect(get.url.toString(), 'http://localhost:8080/api/v1/users/me');
    expect(get.headers['Authorization'], 'Bearer access1');
    expect(get.headers['Accept-Language'], 'ky');
    expect(get.headers['X-Request-Id'], matches(uuidV4));
    expect(get.headers.containsKey('Idempotency-Key'), isFalse);
    expect(post.headers['content-type'], 'application/json');
    expect(post.headers['Idempotency-Key'], matches(uuidV4));
    expect(post.headers['X-Request-Id'], isNot(get.headers['X-Request-Id']));
    expect(log.any((r) => r.headers.keys.any((k) => k.toLowerCase() == 'cookie')), isFalse);
  });

  test('пять одновременных 401 дают ровно одно обновление токена', () async {
    final c = await client((r) async {
      if (r.url.path.endsWith('/auth/refresh')) {
        await Future<void>.delayed(const Duration(milliseconds: 20));
        expect(jsonDecode(r.body), {'refreshToken': 'refresh1'});
        expect(r.headers.containsKey('Authorization'), isFalse);
        return json(tokenJson(2));
      }
      return r.headers['Authorization'] == 'Bearer access2' ? json({'ok': true}) : problem(401, 'UNAUTHORIZED');
    });
    final all = await Future.wait([for (var i = 0; i < 5; i++) c.get('/trips/$i')]);
    expect(all, everyElement({'ok': true}));
    expect(log.where((r) => r.url.path.endsWith('/auth/refresh')), hasLength(1));
    expect(store.data.values, ['refresh2']);
  });

  test('опоздавший 401 со старым токеном не обновляет ещё раз', () async {
    final slow = Completer<void>();
    final c = await client((r) async {
      if (r.url.path.endsWith('/auth/refresh')) return json(tokenJson(2));
      if (r.headers['Authorization'] == 'Bearer access2') return json({'ok': true});
      if (r.url.path.endsWith('/slow')) await slow.future;
      return problem(401, 'UNAUTHORIZED');
    });
    final late = c.get('/slow');
    await c.get('/fast');
    slow.complete();
    expect(await late, {'ok': true});
    expect(log.where((r) => r.url.path.endsWith('/auth/refresh')), hasLength(1));
  });

  test('отозванный refresh завершает сессию, обрыв сети нет', () async {
    var offline = true, lost = 0;
    final c = await client((r) {
      if (!r.url.path.endsWith('/auth/refresh')) return problem(401, 'UNAUTHORIZED');
      if (offline) throw http.ClientException('no network');
      return problem(401, 'REFRESH_TOKEN_INVALID');
    });
    tokens.onSessionLost = () => lost++;
    await expectLater(c.get('/users/me'), throwsA(isA<ApiException>().having((e) => e.kind, 'kind', FailureKind.network)));
    expect((lost, tokens.hasSession), (0, true));
    offline = false;
    await expectLater(c.get('/users/me'), throwsA(isA<ApiException>().having((e) => e.code, 'code', ErrorCode.REFRESH_TOKEN_INVALID)));
    expect((lost, tokens.hasSession), (1, false));
    expect(store.data, isEmpty);
  });

  test('если вышли, пока обновлялся токен, старая сессия не воскресает', () async {
    final gate = Completer<void>();
    final c = await client((r) async {
      if (!r.url.path.endsWith('/auth/refresh')) return problem(401, 'UNAUTHORIZED');
      await gate.future;
      return json(tokenJson(2));
    });
    final pending = expectLater(c.get('/users/me'), throwsA(isA<ApiException>()));
    await Future<void>.delayed(const Duration(milliseconds: 10));
    await tokens.clear();
    gate.complete();
    await pending;
    expect(tokens.hasSession, isFalse);
    expect(store.data, isEmpty);
  });

  test('Idempotency-Key: тот же после обрыва и 5xx, новый после ответа и для других данных', () async {
    var step = 0;
    final c = await client(
      (_) => switch (step++) {
        0 => throw http.ClientException('reset'),
        1 => problem(500, 'INTERNAL_SERVER_ERROR'),
        2 => json({'id': 1}, 201),
        3 => problem(409, 'QUOTE_EXPIRED'),
        _ => json({'id': 2}, 201),
      },
    );
    Future<void> send(String q) => c.postIdempotent('/trips', body: {'quoteId': q}).then((_) {}, onError: (Object _) {});
    for (final q in ['a', 'a', 'a', 'a', 'a', 'b']) {
      await send(q);
    }
    final k = [for (final r in log) r.headers['Idempotency-Key']!];
    expect(k[0], k[1]);
    expect(k[1], k[2]);
    expect(k[3], isNot(k[2]));
    expect(k[4], isNot(k[3]));
    expect(k[5], isNot(k[4]));
  });

  test('401 посреди операции повторяет её с тем же ключом', () async {
    final c = await client((r) {
      if (r.url.path.endsWith('/auth/refresh')) return json(tokenJson(2));
      return r.headers['Authorization'] == 'Bearer access2' ? json({}) : problem(401, 'UNAUTHORIZED');
    });
    await c.postIdempotent('/trips', body: {'quoteId': 'a'});
    final posts = log.where((r) => r.url.path.endsWith('/trips')).toList();
    expect(posts, hasLength(2));
    expect(posts[0].headers['Idempotency-Key'], posts[1].headers['Idempotency-Key']);
  });

  test('разбор problem+json, fieldErrors, Retry-After, 204 и чужих ответов', () async {
    var step = 0;
    final c = await client(
      (_) => switch (step++) {
        0 => problem(
          400,
          'VALIDATION_ERROR',
          fields: [
            {'field': 'vehicle.plateNumber', 'code': 'INVALID', 'message': 'Bad plate'},
          ],
        ),
        1 => problem(429, 'RATE_LIMIT_EXCEEDED', headers: {'retry-after': '42'}),
        2 => http.Response('<html>502</html>', 502),
        3 => problem(418, 'BRAND_NEW_CODE'),
        4 => http.Response('', 204),
        _ => http.Response('not json', 200),
      },
      signedIn: false,
    );
    Future<ApiException> err() async {
      try {
        await c.get('/x', auth: false);
      } on ApiException catch (e) {
        return e;
      }
      fail('expected an error');
    }

    final a = await err();
    expect((a.code, a.traceId, a.fieldMessage('plateNumber')), (ErrorCode.VALIDATION_ERROR, 'trace-1', 'Bad plate'));
    final b = await err();
    expect((b.code, b.retryAfterSeconds, b.isDefinitive), (ErrorCode.RATE_LIMIT_EXCEEDED, 42, false));
    expect((await err()).kind, FailureKind.unexpected);
    expect((await err()).kind, FailureKind.unexpected);
    expect(await c.get('/x', auth: false), isNull);
    expect((await err()).kind, FailureKind.unexpected);
  });
}
