import 'package:shared_preferences/shared_preferences.dart';
import 'package:uuid/uuid.dart';

/// Несекретные настройки: язык, идентификатор устройства, данные тестового режима.
class AppPrefs {
  AppPrefs(this._p);
  final SharedPreferences _p;

  static Future<AppPrefs> open() async => AppPrefs(await SharedPreferences.getInstance());

  String get lang => _p.getString('lang') == 'ky' ? 'ky' : 'en';
  set lang(String v) => _p.setString('lang', v);

  /// Свой случайный номер установки для /devices/push-token и /auth/logout.
  String get deviceId {
    final saved = _p.getString('deviceId');
    if (saved != null) return saved;
    final id = const Uuid().v4();
    _p.setString('deviceId', id);
    return id;
  }

  String? get mockDb => _p.getString('mockDb');
  set mockDb(String? v) => v == null ? _p.remove('mockDb') : _p.setString('mockDb', v);
}
