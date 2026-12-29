import 'dart:async';
import 'dart:convert';
import 'dart:typed_data';

import 'package:clock/clock.dart';
import 'package:http/http.dart' as http;
import 'package:uuid/uuid.dart';

import '../util/server_clock.dart';
import 'api_exception.dart';
import 'token_manager.dart';

/// Единственное место, где приложение ходит на сервер: заголовки, токены, повтор после 401, разбор ошибок.
class ApiClient {
  ApiClient({required this.baseUrl, required this.httpClient, required this.tokens, required this.serverClock, required this.language}) {
    tokens.performRefresh = (refreshToken) async =>
        Tokens.fromJson((await post('/auth/refresh', body: {'refreshToken': refreshToken}, auth: false) as Map).cast<String, dynamic>());
  }

  final String baseUrl;
  final http.Client httpClient;
  final TokenManager tokens;
  final ServerClock serverClock;

  /// Текущий язык для Accept-Language: en или ky.
  final String Function() language;

  static const timeout = Duration(seconds: 20);
  static const _uuid = Uuid();
  final Map<String, String> _idempotencyKeys = {};

  Future<Object?> get(String path, {Map<String, String?> query = const {}, bool auth = true}) => _json('GET', path, query: query, auth: auth);

  Future<Object?> post(String path, {Object? body, bool auth = true}) => _json('POST', path, body: body, auth: auth);
  Future<Object?> put(String path, {Object? body}) => _json('PUT', path, body: body);
  Future<Object?> patch(String path, {Object? body}) => _json('PATCH', path, body: body);
  Future<Object?> delete(String path) => _json('DELETE', path);

  /// Критичная операция с Idempotency-Key. Если ответа не было (обрыв, 5xx), повтор того же действия уйдёт
  /// с тем же ключом, и сервер не выполнит его дважды. После окончательного ответа ключ меняется.
  Future<Object?> postIdempotent(String path, {Object? body}) async {
    final signature = '$path ${jsonEncode(body)}';
    final key = _idempotencyKeys.putIfAbsent(signature, _uuid.v4);
    try {
      final r = await _json('POST', path, body: body, idempotencyKey: key);
      _idempotencyKeys.remove(signature);
      return r;
    } on ApiException catch (e) {
      if (e.isDefinitive) _idempotencyKeys.remove(signature);
      rethrow;
    }
  }

  /// Ключи принадлежат пользователю, после выхода они не нужны.
  void forgetIdempotencyKeys() => _idempotencyKeys.clear();

  /// Картинка с авторизацией: плитки пробок.
  Future<(Uint8List, Map<String, String>)> getBytes(String path) async {
    final r = await _authorized('GET', path);
    return (r.bodyBytes, r.headers);
  }

  Future<Object?> _json(String method, String path, {Map<String, String?> query = const {}, Object? body, bool auth = true, String? idempotencyKey}) async {
    final r = auth
        ? await _authorized(method, path, query: query, body: body, idempotencyKey: idempotencyKey)
        : _check(await _send(method, path, query: query, body: body));
    if (r.statusCode == 204 || r.bodyBytes.isEmpty) return null;
    try {
      return jsonDecode(utf8.decode(r.bodyBytes));
    } on FormatException catch (e) {
      throw ApiException.unexpected(detail: e.message);
    }
  }

  Future<http.Response> _authorized(String method, String path, {Map<String, String?> query = const {}, Object? body, String? idempotencyKey}) async {
    final token = await tokens.validAccessToken();
    var r = await _send(method, path, query: query, body: body, token: token, idempotencyKey: idempotencyKey);
    if (r.statusCode == 401) {
      final fresh = await tokens.refresh(rejected: token);
      r = await _send(method, path, query: query, body: body, token: fresh, idempotencyKey: idempotencyKey);
    }
    return _check(r);
  }

  Future<http.Response> _send(String method, String path, {Map<String, String?> query = const {}, Object? body, String? token, String? idempotencyKey}) async {
    final params = {
      for (final e in query.entries)
        if (e.value != null) e.key: e.value!,
    };
    final uri = Uri.parse('$baseUrl$path').replace(queryParameters: params.isEmpty ? null : params);
    final request = http.Request(method, uri)
      ..headers.addAll({
        'Accept': 'application/json, application/problem+json, image/png',
        'Accept-Language': language(),
        'X-Request-Id': _uuid.v4(),
        'Authorization': ?(token == null ? null : 'Bearer $token'),
        'Idempotency-Key': ?idempotencyKey,
      });
    if (method != 'GET') {
      // Байты, а не строка: иначе пакет http допишет к заголовку charset, а в контракте ровно application/json.
      if (body != null) request.bodyBytes = utf8.encode(jsonEncode(body));
      request.headers['Content-Type'] = 'application/json';
    }
    final sentAt = clock.now().toUtc();
    try {
      final r = await httpClient.send(request).then(http.Response.fromStream).timeout(timeout);
      serverClock.sync(r.headers['date'], sentAt, clock.now().toUtc());
      return r;
    } on TimeoutException {
      throw const ApiException.network('timeout');
    } on http.ClientException catch (e) {
      throw ApiException.network(e.message);
    }
  }

  http.Response _check(http.Response r) {
    if (r.statusCode >= 200 && r.statusCode < 300) return r;
    Object? body;
    try {
      body = jsonDecode(utf8.decode(r.bodyBytes));
    } on FormatException {
      body = null;
    }
    throw ApiException.fromProblem(r.statusCode, body, retryAfterSeconds: _retryAfter(r.headers['retry-after']));
  }

  /// Retry-After бывает числом секунд или датой.
  int? _retryAfter(String? h) {
    if (h == null) return null;
    final date = parseHttpDate(h);
    return int.tryParse(h.trim()) ?? (date == null ? null : serverClock.secondsUntil(date));
  }
}
