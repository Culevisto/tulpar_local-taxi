import 'package:flutter/widgets.dart';
import 'package:http/http.dart' as http;

import 'core/config/app_config.dart';
import 'core/l10n/strings.dart';
import 'core/location/location_source.dart';
import 'core/network/api_client.dart';
import 'core/network/token_manager.dart';
import 'core/stomp/stomp_service.dart';
import 'core/stomp/stomp_transport.dart';
import 'core/stomp/websocket_transport.dart';
import 'core/storage/app_prefs.dart';
import 'core/storage/secure_store.dart';
import 'core/util/server_clock.dart';
import 'features/auth/auth_api.dart';
import 'features/auth/push_tokens.dart';
import 'features/auth/session_controller.dart';
import 'features/driver/driver_api.dart';
import 'features/geo/geo_api.dart';
import 'features/payments/payments_api.dart';
import 'features/pricing/pricing_api.dart';
import 'features/share/share_api.dart';
import 'features/trips/trips_api.dart';
import 'mocks/mock_server.dart';
import 'mocks/mock_transports.dart';

/// Собирает приложение из частей. Mock и настоящий сервер отличаются только здесь.
class AppServices {
  AppServices({
    required this.config,
    required this.prefs,
    required SecureStore secureStore,
    required http.Client httpClient,
    required this.stompTransport,
    required LocationSource Function(AppServices) location,
    required PushTokenSource pushTokens,
    this.mock,
  }) : language = ValueNotifier(prefs.lang),
       tokens = TokenManager(secureStore) {
    client = ApiClient(baseUrl: config.apiBaseUrl, httpClient: httpClient, tokens: tokens, serverClock: serverClock, language: () => language.value);
    auth = AuthApi(client);
    geo = GeoApi(client);
    pricing = PricingApi(client);
    trips = TripsApi(client);
    driver = DriverApi(client);
    payments = PaymentsApi(client);
    share = ShareApi(client);
    session = SessionController(this, pushTokens);
    this.location = location(this);
  }

  final AppConfig config;
  final AppPrefs prefs;
  final StompTransport stompTransport;
  final MockServer? mock;
  final serverClock = ServerClock();
  final ValueNotifier<String> language;
  final TokenManager tokens;
  late final ApiClient client;
  late final AuthApi auth;
  late final GeoApi geo;
  late final PricingApi pricing;
  late final TripsApi trips;
  late final DriverApi driver;
  late final PaymentsApi payments;
  late final ShareApi share;
  late final SessionController session;
  late final LocationSource location;

  static Future<AppServices> create() async {
    final config = AppConfig.fromEnvironment();
    final prefs = await AppPrefs.open();
    if (!config.isMock) {
      return AppServices(
        config: config,
        prefs: prefs,
        secureStore: const DeviceSecureStore(),
        httpClient: http.Client(),
        stompTransport: WebSocketStompTransport(config.wsUrl),
        location: (_) => const DeviceLocationSource(),
        pushTokens: const NoPushTokens(),
      );
    }
    final mock = MockServer(saved: prefs.mockDb, persist: (json) => prefs.mockDb = json);
    return AppServices.mocked(config: config, prefs: prefs, secureStore: const DeviceSecureStore(), mock: mock);
  }

  factory AppServices.mocked({
    required AppConfig config,
    required AppPrefs prefs,
    required SecureStore secureStore,
    required MockServer mock,
    http.Client? httpClient,
  }) => AppServices(
    config: config,
    prefs: prefs,
    secureStore: secureStore,
    mock: mock,
    httpClient: httpClient ?? MockHttpClient(mock),
    stompTransport: MockStompTransport(mock),
    location: (app) => MockLocationSource(mock, () => app.session.user?.id),
    pushTokens: const MockPushTokens(),
  );

  /// Личное соединение пользователя (офферы и поездка).
  StompService userStomp() => StompService(
    transport: stompTransport,
    connectHeaders: ({required afterReject}) async {
      final token = afterReject ? await tokens.refresh(rejected: tokens.accessToken) : await tokens.validAccessToken();
      return {'Authorization': 'Bearer $token'};
    },
  );

  /// Соединение зрителя чужой поездки: без входа, только токен ссылки.
  StompService shareStomp(String token) => StompService(transport: stompTransport, connectHeaders: ({required afterReject}) async => {'X-Share-Token': token});

  void setLanguage(String code) {
    if (language.value == code) return;
    prefs.lang = code;
    language.value = code;
    session.pushLanguage();
  }
}

class AppScope extends InheritedNotifier<ValueNotifier<String>> {
  AppScope({super.key, required this.app, required super.child}) : super(notifier: app.language);
  final AppServices app;
  static AppScope of(BuildContext c) => c.dependOnInheritedWidgetOfExactType<AppScope>()!;
}

extension AppContext on BuildContext {
  /// Сервисы. Можно вызывать и из initState, подписки не создаёт.
  AppServices get app => getInheritedWidgetOfExactType<AppScope>()!.app;
  String get lang => AppScope.of(this).app.language.value;

  /// Текст на текущем языке. Экран перерисуется сам, когда язык поменяют.
  String t(String key) => translate(key, lang);
}
