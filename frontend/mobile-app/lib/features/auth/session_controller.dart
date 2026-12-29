import 'dart:async';

import 'package:flutter/foundation.dart';

import '../../app_services.dart';
import '../../core/config/app_config.dart';
import '../../core/models/enums.dart';
import '../../core/network/api_exception.dart';
import '../../core/network/token_manager.dart';
import 'auth_models.dart';
import 'push_tokens.dart';

enum SessionPhase { restoring, restoreFailed, signedOut, signedIn }

/// Кто сейчас вошёл. По роли пользователя приложение показывает экраны пассажира или водителя.
class SessionController extends ChangeNotifier {
  SessionController(this._app, this._pushTokens) {
    _app.tokens.onSessionLost = () => _set(SessionPhase.signedOut, lost: true);
  }
  final AppServices _app;
  final PushTokenSource _pushTokens;

  SessionPhase phase = SessionPhase.restoring;
  UserDto? user;
  Object? restoreError;

  /// Сервер завершил сессию: экран входа объяснит, почему просит войти снова.
  bool sessionLost = false;

  void _set(SessionPhase p, {UserDto? user, bool lost = false}) {
    phase = p;
    this.user = user;
    sessionLost = lost;
    notifyListeners();
  }

  Future<void> restore() async {
    _set(SessionPhase.restoring);
    await _app.tokens.load();
    if (!_app.tokens.hasSession) return _set(SessionPhase.signedOut);
    try {
      _enter(await _app.auth.me());
    } catch (e) {
      // Если refresh отклонён, TokenManager уже перевёл нас на экран входа.
      if (phase == SessionPhase.signedOut) return;
      if (e is ApiException && e.code == ErrorCode.ACCOUNT_BLOCKED) {
        await _app.tokens.clear();
        return _set(SessionPhase.signedOut);
      }
      restoreError = e;
      _set(SessionPhase.restoreFailed);
    }
  }

  /// Вызывается после успешной проверки кода.
  Future<void> signIn(Tokens tokens, UserDto u) async {
    await _app.tokens.save(tokens);
    _enter(u);
    pushLanguage();
  }

  void _enter(UserDto u) {
    _set(SessionPhase.signedIn, user: u);
    unawaited(_registerPush().catchError((Object _) {}));
  }

  Future<void> _registerPush() async {
    final token = await _pushTokens.token();
    if (token == null || user == null) return;
    await _app.auth.registerPushToken(deviceId: _app.prefs.deviceId, platform: currentPlatform(), pushToken: token, appVersion: AppConfig.appVersion);
  }

  Future<void> reload() async {
    final u = await _app.auth.me();
    if (phase == SessionPhase.signedIn) _set(SessionPhase.signedIn, user: u);
  }

  Future<void> rename(String firstName, String lastName) async {
    final u = await _app.auth.updateMe(firstName: firstName, lastName: lastName);
    _set(SessionPhase.signedIn, user: u);
  }

  /// Язык нужен серверу для сообщений. Неудача не мешает: язык уже сохранён в телефоне.
  void pushLanguage() {
    if (user == null) return;
    unawaited(_app.auth.updateMe(preferredLocale: _app.language.value).then<void>((_) {}, onError: (Object _) {}));
  }

  /// [beforeLogout]: последние действия роли, например уход водителя с линии.
  Future<void> signOut({Future<void> Function()? beforeLogout}) async {
    try {
      await beforeLogout?.call();
      final refresh = _app.tokens.refreshToken;
      if (refresh != null) await _app.auth.logout(refreshToken: refresh, deviceId: _app.prefs.deviceId);
    } catch (_) {
      // Нет сети: всё равно выходим на этом телефоне.
    }
    await _app.tokens.clear();
    _app.client.forgetIdempotencyKeys();
    _set(SessionPhase.signedOut);
  }

  bool get isDriver => user?.role == UserRole.DRIVER;
}
