import 'dart:async';
import 'dart:convert';

import 'package:clock/clock.dart';
import 'package:http/http.dart' as http;

import '../core/location/location_source.dart';
import '../core/models/json.dart';
import '../core/stomp/stomp_transport.dart';
import '../features/auth/push_tokens.dart';
import 'mock_server.dart';
import 'mock_tiles.dart';

const _days = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'];
const _months = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
String _httpDate(DateTime t) {
  String p(int n) => n.toString().padLeft(2, '0');
  return '${_days[t.weekday - 1]}, ${p(t.day)} ${_months[t.month - 1]} ${t.year} ${p(t.hour)}:${p(t.minute)}:${p(t.second)} GMT';
}

/// Подменяет только сетевой слой: весь остальной код работает так же, как с настоящим сервером.
class MockHttpClient extends http.BaseClient {
  MockHttpClient(this.server, {this.latency = const Duration(milliseconds: 250), this.renderTiles = true});
  final MockServer server;
  final Duration latency;
  final bool renderTiles;

  @override
  Future<http.StreamedResponse> send(http.BaseRequest request) async {
    if (latency > Duration.zero) await Future<void>.delayed(latency);
    if (server.settings.offline) throw http.ClientException('Test mode: the internet is off', request.url);
    final path = request.url.path.split('/api/v1').last;
    final headers = {for (final e in request.headers.entries) e.key.toLowerCase(): e.value};
    final tile = RegExp(r'^/traffic/tiles/(\d+)/(\d+)/(\d+)\.png$').firstMatch(path);
    final MockResponse r;
    if (tile != null && server.userByToken(headers['authorization']) != null) {
      final bytes = renderTiles ? await drawTrafficTile(int.parse(tile[1]!), int.parse(tile[2]!), int.parse(tile[3]!)) : _emptyPng;
      r = MockResponse(200, bytes: bytes, headers: {'content-type': 'image/png', 'cache-control': 'max-age=60, public', 'x-traffic-source': 'TOMTOM_LIVE'});
    } else {
      r = await server.handle(request.method, path, request.url.queryParameters, headers, request is http.Request ? request.body : '');
    }
    final body = r.bytes ?? (r.json == null ? const <int>[] : utf8.encode(jsonEncode(r.json)));
    return http.StreamedResponse(
      Stream.value(body),
      r.status,
      request: request,
      headers: {'date': _httpDate(clock.now().toUtc()), 'x-request-id': ?headers['x-request-id'], 'content-type': 'application/json', ...r.headers},
    );
  }
}

final _emptyPng = base64.decode('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==');

class MockStompTransport implements StompTransport {
  const MockStompTransport(this.server);
  final MockServer server;

  @override
  Future<StompLink> open(Map<String, String> connectHeaders, {required void Function() onClosed}) async {
    await Future<void>.delayed(const Duration(milliseconds: 100));
    if (server.settings.offline) throw StateError('Test mode: the internet is off');
    final share = connectHeaders['X-Share-Token'];
    if (share != null) {
      final t = server.tripByShareToken(share);
      if (t == null || !server.shareIsLive(t)) throw const StompRejected('Share token is not valid');
      return _MockLink(server, null, onClosed);
    }
    final user = server.userByToken(connectHeaders['Authorization']);
    if (user == null) throw const StompRejected('Access token is not valid');
    return _MockLink(server, user['id'] as String, onClosed);
  }
}

class _MockLink implements StompLink {
  _MockLink(this._server, this._userId, void Function() onClosed) {
    _kill = () {
      close();
      onClosed();
    };
    _server.closeLinks.add(_kill);
  }
  final MockServer _server;
  final String? _userId;
  late final void Function() _kill;
  final List<void Function()> _offs = [];

  @override
  void Function() subscribe(String destination, void Function(Json) onMessage) {
    if (destination.endsWith('/driver/offers') && !_server.mayReceiveOffers(_userId)) {
      // Настоящий сервер на такую подписку закрывает всё соединение.
      scheduleMicrotask(_kill);
      return () {};
    }
    final off = _server.addSubscriber(destination.startsWith('/user/') ? _userId : null, destination, onMessage);
    _offs.add(off);
    return off;
  }

  @override
  void send(String destination, Json body) {
    if (_userId != null) _server.receive(_userId, destination, (jsonDecode(jsonEncode(body)) as Map).cast<String, dynamic>());
  }

  @override
  void close() {
    _server.closeLinks.remove(_kill);
    for (final off in _offs) {
      off();
    }
    _offs.clear();
  }
}

/// Выдуманный GPS: пассажир стоит в центре города, машина водителя едет по маршруту тестовой поездки.
class MockLocationSource implements LocationSource {
  MockLocationSource(this.server, this.userId);
  final MockServer server;
  final String? Function() userId;

  @override
  Future<Fix> current() async {
    final (p, heading, speed) = server.simulatedPosition(userId() ?? '');
    return Fix(p, heading: heading, speedKmh: speed, accuracyMeters: 5, time: nowUtc());
  }

  @override
  Stream<Fix> watch({required String title, required String text}) async* {
    yield await current();
    yield* Stream.periodic(const Duration(seconds: 3)).asyncMap((_) => current());
  }
}

class MockPushTokens implements PushTokenSource {
  const MockPushTokens();
  @override
  Future<String?> token() async => 'mock-fcm-token';
}
