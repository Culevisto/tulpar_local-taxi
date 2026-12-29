import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:tulpar_mobile/core/models/json.dart';
import 'package:tulpar_mobile/mocks/mock_server.dart';

/// Настоящий HTTP- и WebSocket-сервер на localhost поверх тестового. Проверяет, что режим local говорит по сети правильно.
class BridgeServer {
  BridgeServer._(this._http, this.mock);
  final HttpServer _http;
  final MockServer mock;
  final connects = <Map<String, String>>[];
  final telemetry = <Json>[];
  final _sockets = <WebSocket>[];
  int get port => _http.port;

  static Future<BridgeServer> start(MockServer mock) async {
    final s = BridgeServer._(await HttpServer.bind(InternetAddress.loopbackIPv4, 0), mock);
    s._http.listen(s._onRequest);
    return s;
  }

  Future<void> dropSockets() async {
    for (final s in [..._sockets]) {
      await s.close();
    }
  }

  Future<void> stop() async {
    await dropSockets();
    await _http.close(force: true);
  }

  Future<void> _onRequest(HttpRequest r) async {
    if (r.uri.path == '/ws') return _stomp(await WebSocketTransformer.upgrade(r));
    final headers = <String, String>{};
    r.headers.forEach((k, v) => headers[k.toLowerCase()] = v.join(','));
    final body = await utf8.decodeStream(r);
    final res = await mock.handle(r.method, r.uri.path.replaceFirst('/api/v1', ''), r.uri.queryParameters, headers, body);
    r.response.statusCode = res.status;
    r.response.headers.contentType = ContentType.json;
    res.headers.forEach(r.response.headers.set);
    if (res.json != null) r.response.add(utf8.encode(jsonEncode(res.json)));
    await r.response.close();
  }

  void _stomp(WebSocket socket) {
    _sockets.add(socket);
    String? userId;
    final offs = <String, void Function()>{};
    void send(String command, Map<String, String> headers, [String body = '']) {
      if (socket.readyState == WebSocket.open) socket.add('$command\n${headers.entries.map((e) => '${e.key}:${e.value}\n').join()}\n$body\u0000');
    }

    socket.listen(
      (dynamic raw) {
        final text = raw is String ? raw : utf8.decode(raw as List<int>);
        if (text.trim().isEmpty) return; // heartbeat
        final [head, ...rest] = text.replaceAll('\u0000', '').split('\n\n');
        final [command, ...lines] = head.trim().split('\n');
        final h = {for (final l in lines) l.substring(0, l.indexOf(':')): l.substring(l.indexOf(':') + 1).trim()};
        switch (command) {
          case 'CONNECT' || 'STOMP':
            connects.add(h);
            userId = mock.userByToken(h['Authorization'])?['id'] as String?;
            if (userId == null && h['X-Share-Token'] == null) {
              send('ERROR', {'message': 'UNAUTHORIZED'});
              socket.close();
              return;
            }
            send('CONNECTED', {'version': '1.2', 'heart-beat': '10000,10000'});
          case 'SUBSCRIBE':
            final id = h['id']!, to = h['destination']!;
            offs[id] = mock.addSubscriber(to.startsWith('/user/') ? userId : null, to, (e) {
              send('MESSAGE', {'subscription': id, 'message-id': '1', 'destination': to, 'content-type': 'application/json'}, jsonEncode(e));
            });
          case 'UNSUBSCRIBE':
            offs.remove(h['id'])?.call();
          case 'SEND':
            final body = (jsonDecode(rest.join('\n\n')) as Map).cast<String, dynamic>();
            telemetry.add(body);
            mock.receive(userId!, h['destination']!, body);
        }
      },
      onDone: () {
        _sockets.remove(socket);
        for (final off in offs.values) {
          off();
        }
      },
    );
  }
}
