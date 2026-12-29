import 'package:flutter/foundation.dart';

/// ЕДИНСТВЕННАЯ НАСТРОЙКА РЕЖИМА.
///
/// `local` настоящий сервер на компьютере разработчика, порт 8080. Так приложение запускается само, без настроек;
/// `prod`  рабочий сервер api.tulpar.kg;
/// `mock`  тестовый режим: сервер не нужен, данные выдуманы и живут в телефоне.
///
/// Режим указывают при запуске: flutter run --dart-define=TULPAR_MODE=mock
const String kAppMode = String.fromEnvironment('TULPAR_MODE', defaultValue: 'local');

/// Адрес компьютера с сервером для режима `local`. Нужен только настоящему телефону: --dart-define=TULPAR_HOST=192.168.1.5
const String _host = String.fromEnvironment('TULPAR_HOST');

enum AppMode { mock, local, prod }

class AppConfig {
  const AppConfig({required this.mode, required this.apiBaseUrl, required this.wsUrl, this.mapUrl = ''});

  final AppMode mode;
  final String apiBaseUrl;
  final String wsUrl;

  /// Сервер настоящей карты со схемой данных OpenMapTiles. Пусто: рисуем встроенную схему города.
  final String mapUrl;

  bool get isMock => mode == AppMode.mock;

  /// Тестовая оплата mock-confirm в prod запрещена контрактом (раздел 8).
  bool get mockPaymentAllowed => mode != AppMode.prod;

  static const appVersion = '1.1.0+2';

  /// Для эмулятора Android «localhost» это сам эмулятор, а компьютер виден по адресу 10.0.2.2.
  static String localHost(TargetPlatform platform, {required bool web}) => !web && platform == TargetPlatform.android ? '10.0.2.2' : 'localhost';

  factory AppConfig.fromEnvironment() {
    final mode = AppMode.values.firstWhere(
      (m) => m.name == kAppMode,
      orElse: () => throw StateError('TULPAR_MODE must be mock, local or prod, got "$kAppMode"'),
    );
    const api = String.fromEnvironment('TULPAR_API_BASE_URL');
    const ws = String.fromEnvironment('TULPAR_WS_URL');
    final prod = mode == AppMode.prod;
    final local = '${_host.isNotEmpty ? _host : localHost(defaultTargetPlatform, web: kIsWeb)}:8080';
    return AppConfig(
      mode: mode,
      apiBaseUrl: api.isNotEmpty ? api : (prod ? 'https://api.tulpar.kg/api/v1' : 'http://$local/api/v1'),
      wsUrl: ws.isNotEmpty ? ws : (prod ? 'wss://api.tulpar.kg/ws' : 'ws://$local/ws'),
      mapUrl: const String.fromEnvironment('TULPAR_MAP_URL', defaultValue: 'https://tiles.openfreemap.org'),
    );
  }
}
