import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:tulpar_mobile/app_services.dart';
import 'package:tulpar_mobile/core/config/app_config.dart';
import 'package:tulpar_mobile/core/storage/app_prefs.dart';
import 'package:tulpar_mobile/core/storage/secure_store.dart';
import 'package:tulpar_mobile/features/auth/auth_models.dart';
import 'package:tulpar_mobile/mocks/mock_server.dart';
import 'package:tulpar_mobile/mocks/mock_transports.dart';

import 'contract_client.dart';

const mockConfig = AppConfig(mode: AppMode.mock, apiBaseUrl: 'http://localhost:8080/api/v1', wsUrl: 'ws://localhost:8080/ws');

/// Приложение на тестовом сервере, без задержек и без рисования плиток.
Future<AppServices> makeApp({MockServer? server, SecureStore? store, Map<String, Object> prefs = const {}}) async {
  TestWidgetsFlutterBinding.ensureInitialized();
  SharedPreferences.setMockInitialValues(prefs);
  final mock = server ?? MockServer();
  final client = ContractClient(MockHttpClient(mock, latency: Duration.zero, renderTiles: false));
  addTearDown(() => expect(client.errors, isEmpty, reason: 'Расхождения со схемой бэкенда'));
  final app = AppServices.mocked(config: mockConfig, prefs: await AppPrefs.open(), secureStore: store ?? MemorySecureStore(), mock: mock, httpClient: client);
  _contracts[app] = client;
  return app;
}

final _contracts = Expando<ContractClient>();
ContractClient contractOf(AppServices app) => _contracts[app]!;

Future<UserDto> login(AppServices app, String phone) async {
  await app.auth.requestOtp(phone);
  final (tokens, user) = await app.auth.verifyOtp(phone: phone, code: '123456');
  await app.tokens.save(tokens);
  return user;
}
