import 'package:clock/clock.dart';

import '../models/json.dart';
import '../storage/secure_store.dart';
import 'api_exception.dart';

class Tokens {
  const Tokens({required this.access, required this.accessExpiresAt, required this.refresh});
  final String access;
  final DateTime accessExpiresAt;
  final String refresh;

  factory Tokens.fromJson(Json j) => Tokens(access: j.str('accessToken'), accessExpiresAt: j.time('accessTokenExpiresAt'), refresh: j.str('refreshToken'));
}

/// Хранит пару токенов и обновляет её.
///
/// Refresh-токен одноразовый: повторное использование отзывает всю семью токенов. Поэтому обновление всегда одно
/// на всех, даже если пять запросов одновременно получили 401. accessToken живёт только в памяти.
class TokenManager {
  TokenManager(this._store);
  final SecureStore _store;
  static const _key = 'tulpar.refreshToken';

  /// Выполняет POST /auth/refresh. Подключает ApiClient, чтобы не было круговой зависимости.
  late Future<Tokens> Function(String refreshToken) performRefresh;

  /// Сервер отозвал сессию, нужен новый вход.
  void Function()? onSessionLost;

  String? _access;
  DateTime? _expiresAt;
  String? _refresh;
  Future<String>? _inFlight;
  int _epoch = 0;

  String? get accessToken => _access;
  String? get refreshToken => _refresh;
  bool get hasSession => _refresh != null;

  Future<void> load() async => _refresh = await _store.read(_key);

  Future<void> save(Tokens t) async {
    _epoch++;
    await _apply(t);
  }

  Future<void> _apply(Tokens t) async {
    _access = t.access;
    _expiresAt = t.accessExpiresAt;
    _refresh = t.refresh;
    await _store.write(_key, t.refresh);
  }

  Future<void> clear() async {
    _epoch++;
    _access = _refresh = _expiresAt = null;
    await _store.delete(_key);
  }

  /// Действующий токен. Обновляет заранее, если до конца срока меньше 30 секунд.
  Future<String> validAccessToken() async {
    final a = _access, e = _expiresAt;
    if (a != null && e != null && e.difference(clock.now().toUtc()) > const Duration(seconds: 30)) return a;
    return refresh(rejected: a);
  }

  /// [rejected]: токен, который сервер только что отклонил. Если его уже успели заменить, новый запрос не нужен.
  Future<String> refresh({String? rejected}) {
    if (_inFlight != null) return _inFlight!;
    if (rejected != null && _access != null && _access != rejected) return Future.value(_access);
    return _inFlight = _run().whenComplete(() => _inFlight = null);
  }

  Future<String> _run() async {
    final token = _refresh;
    if (token == null) throw const ApiException(kind: FailureKind.server, status: 401, code: ErrorCode.UNAUTHORIZED);
    final epoch = _epoch;
    try {
      final t = await performRefresh(token);
      if (epoch != _epoch) throw const ApiException(kind: FailureKind.server, status: 401, code: ErrorCode.UNAUTHORIZED);
      await _apply(t);
      return t.access;
    } on ApiException catch (e) {
      // Выходим только при явном отказе. Обрыв сети или ошибка 5xx сессию не заканчивают.
      if (epoch == _epoch && e.isDefinitive) {
        await clear();
        onSessionLost?.call();
      }
      rethrow;
    }
  }
}
