import 'dart:convert';
import 'dart:io';

import 'package:http/http.dart' as http;
import 'package:tulpar_mobile/core/models/json.dart';

/// Сверяет каждый успешный запрос приложения и каждый ответ тестового сервера со схемой бэкенда
/// (test/fixtures/openapi-generated.json). Когда бэкенд пришлёт новую схему, достаточно заменить этот файл.
class ContractClient extends http.BaseClient {
  ContractClient(this._inner);
  final http.Client _inner;

  /// Найденные расхождения. Проверяются после каждого теста.
  final errors = <String>[];
  final covered = <String>{};

  static final Json _spec = (jsonDecode(File('test/fixtures/openapi-generated.json').readAsStringSync()) as Map).cast<String, dynamic>();
  static final Json _schemas = _spec.obj('components').obj('schemas');

  /// Все операции мобильного приложения, то есть всё, кроме админки.
  static final Set<String> operations = {
    for (final p in _spec.obj('paths').entries)
      if (!p.key.contains('/admin/'))
        for (final m in (p.value as Map).keys) '${'$m'.toUpperCase()} ${p.key}',
  };

  static final _patterns = {
    for (final o in operations) o: RegExp('^${o.split(' ').last.replaceAll('.', r'\.').replaceAllMapped(RegExp(r'\{\w+\}'), (_) => r'[^/]+')}\$'),
  };

  @override
  Future<http.StreamedResponse> send(http.BaseRequest request) async {
    final res = await _inner.send(request);
    final bytes = await res.stream.toBytes();
    // Точные адреса раньше шаблонов: /trips/active похож и на /trips/{tripId}.
    final found = operations.where((o) => o.startsWith('${request.method} ') && _patterns[o]!.hasMatch(request.url.path)).toList()
      ..sort((a, b) => '{'.allMatches(a).length.compareTo('{'.allMatches(b).length));
    if (found.isEmpty) {
      errors.add('Нет в схеме: ${request.method} ${request.url.path}');
    } else if (res.statusCode < 400) {
      _checkCall(found.first, request, res, bytes);
    }
    return http.StreamedResponse(Stream.value(bytes), res.statusCode, headers: res.headers, request: request);
  }

  void _checkCall(String name, http.BaseRequest request, http.StreamedResponse res, List<int> bytes) {
    covered.add(name);
    final [method, path] = name.split(' ');
    final op = _spec.obj('paths').obj(path).obj(method.toLowerCase());

    final known = {for (final p in (op['parameters'] as List? ?? []).cast<Json>()) '${p['in']}:${p['name']}': p};
    for (final q in request.url.queryParameters.keys) {
      if (!known.containsKey('query:$q')) errors.add('$name: лишний параметр $q');
    }
    for (final MapEntry(:key, :value) in known.entries) {
      if (value['in'] == 'query' && value['required'] == true && !request.url.queryParameters.containsKey(key.substring(6))) {
        errors.add('$name: нет параметра $key');
      }
      if (key == 'header:Idempotency-Key' && !request.headers.containsKey('Idempotency-Key')) errors.add('$name: нет Idempotency-Key');
    }

    final text = request is http.Request ? request.body : '';
    final body = op.objOrNull('requestBody');
    if (text.isNotEmpty && body == null) errors.add('$name: тело не ожидается');
    if (text.isEmpty && body?['required'] == true) errors.add('$name: нет тела');
    if (text.isNotEmpty && body != null) _check('$name запрос', jsonDecode(text), _schemaOf(body)!, request: true);

    final reply = op.obj('responses').objOrNull('${res.statusCode}');
    if (reply == null) {
      // 204 у /trips/active описан в контракте словами, генератор схемы его не видит.
      if (name != 'GET /api/v1/trips/active' || res.statusCode != 204) errors.add('$name: статус ${res.statusCode} не описан');
      return;
    }
    final schema = _schemaOf(reply);
    if (schema != null && !path.endsWith('.png')) _check('$name ответ', jsonDecode(utf8.decode(bytes)), schema, request: false);
  }

  static Json? _schemaOf(Json holder) => (holder.objOrNull('content')?.values.first as Json?)?.obj('schema');

  void _check(String at, Object? v, Json schema, {required bool request}) {
    final ref = schema['\$ref'];
    if (ref != null) return _check(at, v, _schemas.obj('$ref'.split('/').last), request: request);
    // null в ответе допустим: обязательность полей ответа схема не описывает.
    if (v == null) return;
    void bad(String what) => errors.add('$at: $what, получили $v');
    final values = schema['enum'] as List?;
    if (values != null && !values.contains(v)) bad('ожидали одно из $values');
    switch (schema['type']) {
      case 'object' when v is Map:
        final props = schema.objOrNull('properties') ?? const {};
        for (final k in v.keys) {
          if (!props.containsKey(k)) errors.add('$at: лишнее поле $k');
        }
        for (final MapEntry(:key, :value) in props.entries) {
          final required = request ? (schema['required'] as List? ?? []).contains(key) : true;
          if (required && (!v.containsKey(key) || request && v[key] == null)) errors.add('$at: нет поля $key');
          _check('$at.$key', v[key], value as Json, request: request);
        }
      case 'array' when v is List:
        for (final x in v) {
          _check('$at[]', x, schema.obj('items'), request: request);
        }
      case 'string' when v is String:
        if (v.length < (schema['minLength'] as int? ?? 0) || v.length > (schema['maxLength'] as int? ?? 1 << 30)) bad('неверная длина');
        if (schema['pattern'] != null && !RegExp('${schema['pattern']}').hasMatch(v)) bad('не подходит под ${schema['pattern']}');
        if (schema['format'] == 'uuid' && !RegExp(r'^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$').hasMatch(v)) bad('ожидали uuid');
        if (schema['format'] == 'date-time' && (DateTime.tryParse(v) == null || !v.endsWith('Z'))) bad('ожидали время в UTC');
      case 'integer' when v is int:
        if (v < (schema['minimum'] as num? ?? v) || v > (schema['maximum'] as num? ?? v)) bad('вне пределов');
      case 'number' when v is num:
      case 'boolean' when v is bool:
        break;
      default:
        bad('ожидали тип ${schema['type']}');
    }
  }
}
