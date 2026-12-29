import 'package:flutter/foundation.dart';

import '../../core/models/enums.dart';

/// Откуда брать push-токен. Для настоящего нужен проект Firebase, его настроек в проекте нет (QUESTIONS.md).
/// Когда они появятся: добавить firebase_messaging и вернуть здесь FirebaseMessaging.instance.getToken().
abstract interface class PushTokenSource {
  Future<String?> token();
}

class NoPushTokens implements PushTokenSource {
  const NoPushTokens();
  @override
  Future<String?> token() async => null;
}

Platform currentPlatform() {
  if (kIsWeb) return Platform.WEB;
  return defaultTargetPlatform == TargetPlatform.iOS ? Platform.IOS : Platform.ANDROID;
}
