typedef Json = Map<String, dynamic>;

/// Строгое чтение ответов сервера: если поле не того типа, получаем понятную ошибку, а не тихую подмену.
extension JsonRead on Json {
  Never _bad(String key, String expected) => throw FormatException('Field "$key": expected $expected, got ${this[key]}');

  String str(String key) => this[key] is String ? this[key] as String : _bad(key, 'string');
  String? strOrNull(String key) => this[key] == null ? null : str(key);

  bool boolean(String key) => this[key] is bool ? this[key] as bool : _bad(key, 'bool');
  bool? boolOrNull(String key) => this[key] == null ? null : boolean(key);

  /// Целые числа, в том числе деньги в тыйынах. Дробное значение считаем ошибкой, а не округляем.
  int integer(String key) => this[key] is int ? this[key] as int : _bad(key, 'integer');
  int? intOrNull(String key) => this[key] == null ? null : integer(key);

  double number(String key) => this[key] is num ? (this[key] as num).toDouble() : _bad(key, 'number');
  double? numOrNull(String key) => this[key] == null ? null : number(key);

  DateTime time(String key) => DateTime.parse(str(key)).toUtc();
  DateTime? timeOrNull(String key) => this[key] == null ? null : time(key);

  T enumOf<T extends Enum>(String key, List<T> values) => enumOrNull(key, values) ?? _bad(key, 'one of ${values.map((v) => v.name).join('|')}');

  /// Незнакомое значение превращается в null: новое значение на сервере не должно ронять приложение.
  T? enumOrNull<T extends Enum>(String key, List<T> values) {
    for (final v in values) {
      if (v.name == this[key]) return v;
    }
    return null;
  }

  Json obj(String key) => this[key] is Map ? (this[key] as Map).cast<String, dynamic>() : _bad(key, 'object');
  Json? objOrNull(String key) => this[key] == null ? null : obj(key);

  List<T> list<T>(String key, T Function(Json) parse) => this[key] is List ? parseList(this[key], parse) : _bad(key, 'array');
}

List<T> parseList<T>(Object? raw, T Function(Json) parse) => [for (final e in raw as List) parse((e as Map).cast<String, dynamic>())];

/// Обычный список с курсором (раздел 1.5).
class CursorPage<T> {
  const CursorPage(this.items, this.nextCursor, this.hasNext);
  final List<T> items;
  final String? nextCursor;
  final bool hasNext;

  factory CursorPage.fromJson(Json j, T Function(Json) parse) {
    final info = j.obj('pageInfo');
    return CursorPage(j.list('items', parse), info.strOrNull('nextCursor'), info.boolean('hasNext'));
  }
}
