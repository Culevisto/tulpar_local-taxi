import 'dart:async';
import 'dart:convert';

import 'package:stomp_dart_client/stomp_dart_client.dart';

import '../models/json.dart';
import 'stomp_transport.dart';

/// STOMP поверх обычного WebSocket, heartbeats 10000,10000 (раздел 10).
/// Своё переподключение библиотеки выключено: за него отвечает StompService.
class WebSocketStompTransport implements StompTransport {
  const WebSocketStompTransport(this.url);
  final String url;

  static const heartbeat = Duration(milliseconds: 10000);

  @override
  Future<StompLink> open(Map<String, String> connectHeaders, {required void Function() onClosed}) {
    final opened = Completer<StompLink>();
    var closed = false;
    late final StompClient client;

    void fail(Object error) {
      if (closed) return;
      closed = true;
      _shutDown(client);
      opened.isCompleted ? onClosed() : opened.completeError(error);
    }

    client = StompClient(
      config: StompConfig(
        url: url,
        reconnectDelay: Duration.zero,
        heartbeatIncoming: heartbeat,
        heartbeatOutgoing: heartbeat,
        connectionTimeout: const Duration(seconds: 10),
        stompConnectHeaders: connectHeaders,
        onConnect: (_) {
          if (!opened.isCompleted) opened.complete(_WebSocketLink(client, () => closed = true));
        },
        onStompError: (f) => fail(StompRejected(f.headers['message'] ?? f.body ?? 'ERROR frame')),
        onWebSocketError: (dynamic e) => fail(StateError('WebSocket error: $e')),
        onWebSocketDone: () => fail(StateError('WebSocket closed')),
      ),
    );
    client.activate();
    return opened.future.timeout(
      const Duration(seconds: 15),
      onTimeout: () {
        fail(TimeoutException('STOMP CONNECT timed out'));
        throw TimeoutException('STOMP CONNECT timed out');
      },
    );
  }
}

/// Библиотека при закрытии шлёт кадр DISCONNECT и бросает исключение, если сокет уже оборван сервером. Для нас это не ошибка:
/// без этой защиты исключение прервало бы переподключение.
void _shutDown(StompClient client) {
  try {
    client.deactivate();
  } on StompBadStateException {
    // Сокет уже закрыт, прощаться не с кем.
  }
}

class _WebSocketLink implements StompLink {
  _WebSocketLink(this._client, this._markClosed);
  final StompClient _client;
  final void Function() _markClosed;

  @override
  void Function() subscribe(String destination, void Function(Json) onMessage) {
    final off = _client.subscribe(
      destination: destination,
      callback: (frame) {
        final body = frame.body;
        if (body == null || body.isEmpty) return;
        final decoded = jsonDecode(body);
        if (decoded is Map) onMessage(decoded.cast<String, dynamic>());
      },
    );
    return () => off();
  }

  @override
  void send(String destination, Json body) {
    try {
      _client.send(destination: destination, body: jsonEncode(body), headers: {'content-type': 'application/json'});
    } on StompBadStateException {
      // Сокет закрылся мгновение назад: сейчас придёт onClosed, и служба переподключится.
    }
  }

  @override
  void close() {
    _markClosed();
    _shutDown(_client);
  }
}
