import '../models/json.dart';

/// Одно открытое соединение STOMP.
abstract interface class StompLink {
  void Function() subscribe(String destination, void Function(Json) onMessage);
  void send(String destination, Json body);
  void close();
}

/// Умеет открыть соединение. Настоящий вариант: websocket_transport.dart, тестовый: mocks/mock_transports.dart.
abstract interface class StompTransport {
  /// Завершается после кадра CONNECTED. [onClosed] вызывается один раз, когда соединение пропало.
  Future<StompLink> open(Map<String, String> connectHeaders, {required void Function() onClosed});
}

/// Сервер отклонил CONNECT (например, истёк токен).
class StompRejected implements Exception {
  const StompRejected(this.message);
  final String message;
  @override
  String toString() => 'StompRejected($message)';
}
