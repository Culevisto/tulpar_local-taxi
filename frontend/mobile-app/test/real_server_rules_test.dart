import 'dart:async';

import 'package:clock/clock.dart';
import 'package:fake_async/fake_async.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:tulpar_mobile/app_services.dart';
import 'package:tulpar_mobile/core/config/app_config.dart';
import 'package:tulpar_mobile/core/location/location_source.dart';
import 'package:tulpar_mobile/core/models/enums.dart';
import 'package:tulpar_mobile/core/storage/app_prefs.dart';
import 'package:tulpar_mobile/core/storage/secure_store.dart';
import 'package:tulpar_mobile/core/util/geo.dart';
import 'package:tulpar_mobile/features/driver/driver_controller.dart';
import 'package:tulpar_mobile/features/geo/geo_models.dart';
import 'package:tulpar_mobile/features/pricing/booking_controller.dart';
import 'package:tulpar_mobile/features/trips/trip_controller.dart';
import 'package:tulpar_mobile/features/trips/trip_models.dart';
import 'package:tulpar_mobile/mocks/mock_server.dart';
import 'package:tulpar_mobile/mocks/mock_transports.dart';

import 'mock_server_test.dart' show a, b, single;
import 'support/harness.dart';

/// Правила, найденные при проверке на настоящем бэкенде. Каждое здесь закреплено, чтобы не сломаться снова.
void main() {
  test('по умолчанию приложение идёт на настоящий сервер, эмулятор Android видит компьютер как 10.0.2.2', () {
    expect(AppConfig.fromEnvironment().mode, AppMode.local);
    expect(AppConfig.localHost(TargetPlatform.android, web: false), '10.0.2.2');
    expect(AppConfig.localHost(TargetPlatform.android, web: true), 'localhost');
    expect(AppConfig.localHost(TargetPlatform.iOS, web: false), 'localhost');
  });

  test('до начала поездки время подачи считаем сами, а не берём длительность всей поездки', () {
    TripDto trip(TripStatus s) => TripDto.fromJson({
      'id': 't',
      'status': s.name,
      'etaSeconds': 1500,
      'stops': [
        {'sequence': 0, 'type': 'PICKUP', 'lat': 42.8184, 'lng': 74.6289},
      ],
      'driver': {
        'currentLocation': {'lat': 42.8284, 'lng': 74.6289, 'heading': null},
      },
    });
    expect(trip(TripStatus.DRIVER_EN_ROUTE).etaSeconds, closeTo(1112 / 8, 1));
    expect(trip(TripStatus.DRIVER_EN_ROUTE).driver!.heading, 0);
    expect(trip(TripStatus.DRIVER_ARRIVED).etaSeconds, isNull);
    expect(trip(TripStatus.IN_PROGRESS).etaSeconds, 1500);
    expect(pickupEtaSeconds(a.point, a.point), 60);
  });

  test('вместо координат показываем ближайший въезд', () {
    ReverseResult at(String address, {int? meters = 40}) =>
        ReverseResult(address, EntryPoint(id: 'e', name: 'Asia Mall', point: a.point, distanceMeters: meters));
    expect(at('Bishkek (42.85590, 74.58580)').readableAddress, 'Asia Mall (~40 m)');
    expect(at('Chuy Ave 148').readableAddress, 'Chuy Ave 148');
    expect(const ReverseResult('Bishkek (42.85590, 74.58580)', null).readableAddress, 'Bishkek (42.85590, 74.58580)');
  });

  test('прямая линия вместо маршрута распознаётся', () {
    expect(isStraightLine(encodePolyline([a.point, b.point]), 2), isTrue);
    expect(isStraightLine(encodePolyline([a.point, GeoPoint.center, b.point]), 2), isFalse);
    expect(isStraightLine(null, 2), isFalse);
  });

  test('точку GPS неточнее 100 метров или вне города не отправляем', () {
    Fix fix(double? accuracy, [GeoPoint at = GeoPoint.center]) => Fix(at, accuracyMeters: accuracy, time: DateTime.utc(2026));
    expect([fix(null), fix(100), fix(101), fix(5, const GeoPoint(43.06, 74.47))].map((f) => f.acceptable), [true, true, false, false]);
  });

  test('класс без машин заменяем сами, но выбор пассажира не трогаем', () async {
    final app = await makeApp();
    final user = await login(app, '+996700654321');
    app.session.user = user;
    final booking = BookingController(app, user)
      ..setPlace(0, a)
      ..setPlace(1, b);
    addTearDown(booking.dispose);
    booking.setCarClass(CarClass.BUSINESS);
    booking.womenOnly = true;
    await booking.refreshQuote();
    expect((booking.selected!.carClass, booking.selected!.driversNearby), (CarClass.BUSINESS, 0));

    final fresh = BookingController(app, user)..carClass = CarClass.BUSINESS;
    addTearDown(fresh.dispose);
    fresh
      ..setPlace(0, a)
      ..setPlace(1, b)
      ..setWomenOnly(true);
    await fresh.refreshQuote();
    expect(fresh.selected!.driversNearby, greaterThan(0));
  });

  /// Приложение на тестовом сервере внутри остановленного времени.
  void run(String phone, void Function(FakeAsync time, AppServices app, MockServer mock) body, {void Function(MockServer)? prepare}) {
    TestWidgetsFlutterBinding.ensureInitialized();
    fakeAsync((time) {
      withClock(time.getClock(DateTime.utc(2026, 12, 29, 6)), () {
        final mock = MockServer();
        late AppServices app;
        makeApp(server: mock).then((v) => app = v);
        time.flushMicrotasks();
        prepare?.call(mock);
        login(app, phone).then((u) => app.session.user = u);
        time.elapse(const Duration(seconds: 1));
        body(time, app, mock);
      });
    });
  }

  test('непроверенный водитель не подписан на офферы, после одобрения подписывается сам', () {
    late String id;
    run(
      '+996555987654',
      prepare: (mock) {
        id = mock.users.firstWhere((u) => u['phone'] == '+996555987654')['id'] as String;
        mock.setVerification(id, DriverVerification.PENDING_VERIFICATION);
      },
      (time, app, mock) {
        final stomp = app.userStomp(), trips = TripController(api: app.trips, stomp: stomp, isDriver: true);
        final driver = DriverController(app, stomp, trips);
        trips.start();
        driver.start();
        stomp.start();
        time.elapse(const Duration(seconds: 2));
        // На лишнюю подписку сервер ответил бы разрывом.
        expect((stomp.connected, stomp.reconnecting), (true, false));
        mock.setVerification(id, DriverVerification.VERIFIED);
        time.elapse(const Duration(seconds: 16));
        expect(driver.profile!.canGoOnline, isTrue);
        driver.setOnline(true);
        time.elapse(const Duration(seconds: 10));
        expect(driver.offers, isNotEmpty);
        // Оффер истёк на экране: водитель должен узнать почему.
        time.elapse(const Duration(seconds: 21));
        expect((driver.offers.length, driver.offerLost.value), (0, 'TIMEOUT'));
        driver.dispose();
        trips.dispose();
        stomp.dispose();
        time.elapse(const Duration(seconds: 1));
      },
    );
  });

  test('заказ, который сервер закрыл до подписки на события, не висит в поиске', () {
    run('+996700123456', (time, app, mock) {
      final stomp = app.userStomp(), trips = TripController(api: app.trips, stomp: stomp, isDriver: false);
      trips.start();
      stomp.start();
      time.elapse(const Duration(seconds: 1));
      app.pricing.quote(single()).then((q) => app.trips.create(quoteId: q.quotes.first.quoteId, paymentMethod: PaymentMethod.CASH)).then((t) {
        // Статус сменился, а событие об этом ушло до подписки.
        mock.trips.last['status'] = 'NO_DRIVER_FOUND';
        mock.announce();
        trips.adopt(t);
      });
      time.elapse(const Duration(milliseconds: 500));
      expect(trips.trip!.status, TripStatus.SEARCHING_DRIVER);
      time.elapse(const Duration(seconds: 2));
      expect(trips.trip!.status, TripStatus.NO_DRIVER_FOUND);
      trips.dispose();
      stomp.dispose();
      time.elapse(const Duration(seconds: 1));
    });
  });

  test('после сбоя GPS телеметрия возобновляется сама, а без разрешения телефон не переспрашивает', () {
    TestWidgetsFlutterBinding.ensureInitialized();
    fakeAsync((time) {
      withClock(time.getClock(DateTime.utc(2026, 12, 29, 6)), () {
        final mock = MockServer(), gps = _BrokenGps();
        SharedPreferences.setMockInitialValues({});
        late AppServices app;
        AppPrefs.open().then(
          (prefs) => app = AppServices(
            config: mockConfig,
            prefs: prefs,
            secureStore: MemorySecureStore(),
            httpClient: MockHttpClient(mock, latency: Duration.zero, renderTiles: false),
            stompTransport: MockStompTransport(mock),
            location: (_) => gps,
            pushTokens: const MockPushTokens(),
          ),
        );
        time.flushMicrotasks();
        login(app, '+996555987654');
        time.elapse(const Duration(seconds: 1));
        final stomp = app.userStomp(), trips = TripController(api: app.trips, stomp: stomp, isDriver: true);
        final driver = DriverController(app, stomp, trips);
        trips.start();
        driver.start();
        stomp.start();
        driver.setOnline(true);
        time.elapse(const Duration(seconds: 2));
        expect(gps.watches, 1);
        gps.fail(const FormatException('tunnel'));
        time.elapse(const Duration(seconds: 1));
        expect((driver.locationError as LocationException).problem, LocationProblem.failed);
        time.elapse(const Duration(seconds: 6));
        expect((gps.watches, driver.locationError), (2, null));
        gps.fail(const LocationException(LocationProblem.denied));
        time.elapse(const Duration(minutes: 5));
        expect(gps.watches, 2);
        driver.dispose();
        trips.dispose();
        stomp.dispose();
        time.elapse(const Duration(seconds: 1));
      });
    });
  });
}

class _BrokenGps implements LocationSource {
  int watches = 0;
  late StreamController<Fix> _out;
  void fail(Object e) => _out.addError(e);
  @override
  Future<Fix> current() async => Fix(GeoPoint.center, time: clock.now().toUtc());
  @override
  Stream<Fix> watch({required String title, required String text}) {
    watches++;
    _out = StreamController()..add(Fix(GeoPoint.center, time: clock.now().toUtc()));
    return _out.stream;
  }
}
