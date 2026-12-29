@Timeout(Duration(seconds: 60))
library;

import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:shared_preferences/shared_preferences.dart';
import 'package:tulpar_mobile/app_services.dart';
import 'package:tulpar_mobile/core/config/app_config.dart';
import 'package:tulpar_mobile/core/models/enums.dart';
import 'package:tulpar_mobile/core/stomp/websocket_transport.dart';
import 'package:tulpar_mobile/core/storage/app_prefs.dart';
import 'package:tulpar_mobile/core/storage/secure_store.dart';
import 'package:tulpar_mobile/features/auth/push_tokens.dart';
import 'package:tulpar_mobile/features/driver/driver_controller.dart';
import 'package:tulpar_mobile/features/share/share_api.dart';
import 'package:tulpar_mobile/features/trips/trip_controller.dart';
import 'package:tulpar_mobile/mocks/mock_server.dart';
import 'package:tulpar_mobile/mocks/mock_transports.dart';

import 'mock_server_test.dart' show single;
import 'support/bridge_server.dart';
import 'support/harness.dart';

/// Режим local целиком: настоящие HTTP и WebSocket, но сервер на другом конце наш. С сервером Tulpar это не проверка.
void main() {
  late MockServer mock;
  late BridgeServer server;
  late AppServices app;

  setUp(() async {
    SharedPreferences.setMockInitialValues({});
    mock = MockServer()..settings.speed = 4;
    server = await BridgeServer.start(mock);
    final ws = 'ws://localhost:${server.port}/ws';
    app = AppServices(
      config: AppConfig(mode: AppMode.local, apiBaseUrl: 'http://localhost:${server.port}/api/v1', wsUrl: ws),
      prefs: await AppPrefs.open(),
      secureStore: MemorySecureStore(),
      httpClient: http.Client(),
      stompTransport: WebSocketStompTransport(ws),
      location: (a) => MockLocationSource(mock, () => a.session.user?.id),
      pushTokens: const NoPushTokens(),
    );
  });
  tearDown(() => server.stop());

  Future<void> until(bool Function() ok, String what) async {
    for (var i = 0; i < 200 && !ok(); i++) {
      await Future<void>.delayed(const Duration(milliseconds: 100));
    }
    expect(ok(), isTrue, reason: 'не дождались: $what');
  }

  test('пассажир: события STOMP ведут поездку, обрыв связи восстанавливается, ссылка видна без входа', () async {
    await login(app, '+996700123456');
    final stomp = app.userStomp(), trips = TripController(api: app.trips, stomp: stomp, isDriver: false);
    trips.start();
    stomp.start();
    await until(() => stomp.connected && trips.loaded, 'подключение');
    expect(server.connects.single['heart-beat'], '10000,10000');
    expect(server.connects.single['Authorization'], startsWith('Bearer '));

    final q = await app.pricing.quote(single());
    trips.adopt(await app.trips.create(quoteId: q.quotes.first.quoteId, paymentMethod: PaymentMethod.CASH));
    await until(() => trips.trip?.driver?.currentLocation != null, 'координаты водителя');

    final link = await app.share.create(trips.trip!.id);
    final viewer = app.shareStomp(link.token), updates = <Map<String, dynamic>>[];
    viewer
      ..subscribe('/topic/track/${shareTokenFrom(link.shareUrl)}', updates.add)
      ..start();
    await until(() => updates.isNotEmpty, 'публичный трекинг');
    expect(server.connects.last['X-Share-Token'], link.token);
    expect(server.connects.last.containsKey('Authorization'), isFalse);
    expect(updates.first['eventType'], 'TRACK_UPDATE');

    final before = server.connects.length;
    mock.expireAccessTokens();
    await server.dropSockets();
    await until(() => !stomp.connected, 'обрыв');
    await until(() => stomp.connected && server.connects.length > before, 'переподключение с новым токеном');
    await until(() => trips.trip?.status == TripStatus.COMPLETED, 'завершение');
    expect(trips.trip!.driver!.phone, isNull);
    await until(() => updates.last['eventType'] == 'TRACK_TERMINATED', 'конец трекинга');
    viewer.dispose();
    trips.dispose();
    stomp.dispose();
  });

  test('водитель: оффер по STOMP, принятие, телеметрия, B2B и завершение', () async {
    mock.settings.nextOffer = 'B2B';
    app.session.user = await login(app, '+996555987654');
    final stomp = app.userStomp(), trips = TripController(api: app.trips, stomp: stomp, isDriver: true);
    final driver = DriverController(app, stomp, trips);
    trips.start();
    driver.start();
    stomp.start();
    await until(() => driver.offers.isNotEmpty, 'оффер');
    final o = driver.offers.single;
    expect((o.stopsCount, o.orderType, o.pickupBarrierCode), (4, OrderType.B2B_BATCH, '#7732'));
    await driver.accept(o);
    expect(trips.trip!.status, TripStatus.DRIVER_ASSIGNED);
    expect(driver.offers, isEmpty);
    expect(trips.trip!.commuter!.phone, isNotNull);
    for (final s in const [TripStatus.DRIVER_EN_ROUTE, TripStatus.DRIVER_ARRIVED, TripStatus.IN_PROGRESS]) {
      await trips.advance(s);
      expect(trips.trip!.status, s);
    }
    await expectLater(trips.advance(TripStatus.COMPLETED), throwsA(anything));
    while (trips.trip!.openWaypoints.isNotEmpty) {
      await trips.completeStop(trips.trip!.openWaypoints.first.id!);
    }
    await until(() => server.telemetry.isNotEmpty, 'телеметрия');
    expect(server.telemetry.first.keys, ['lat', 'lng', 'heading', 'speedKmh', 'accuracyMeters', 'recordedAt']);
    await trips.advance(TripStatus.COMPLETED);
    expect(trips.trip!.status, TripStatus.COMPLETED);
    final (_, page) = await app.driver.ledger(limit: 1);
    expect(page.items.single.type, LedgerEntryType.B2B_TRIP_CREDIT);
    driver.dispose();
    trips.dispose();
    stomp.dispose();
  });
}
