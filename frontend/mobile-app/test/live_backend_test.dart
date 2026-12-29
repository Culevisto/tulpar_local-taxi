@Timeout(Duration(minutes: 6))
library;

import 'dart:async';
import 'dart:convert';
import 'dart:math';

import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:shared_preferences/shared_preferences.dart';
import 'package:tulpar_mobile/app_services.dart';
import 'package:tulpar_mobile/core/config/app_config.dart';
import 'package:tulpar_mobile/core/location/location_source.dart';
import 'package:tulpar_mobile/core/models/enums.dart';
import 'package:tulpar_mobile/core/models/json.dart';
import 'package:tulpar_mobile/core/network/api_exception.dart';
import 'package:tulpar_mobile/core/stomp/stomp_service.dart';
import 'package:tulpar_mobile/core/stomp/websocket_transport.dart';
import 'package:tulpar_mobile/core/storage/app_prefs.dart';
import 'package:tulpar_mobile/core/storage/secure_store.dart';
import 'package:tulpar_mobile/core/util/geo.dart';
import 'package:tulpar_mobile/features/auth/push_tokens.dart';
import 'package:tulpar_mobile/features/driver/driver_controller.dart';
import 'package:tulpar_mobile/features/driver/driver_models.dart';
import 'package:tulpar_mobile/features/geo/geo_models.dart';
import 'package:tulpar_mobile/features/pricing/pricing_models.dart';
import 'package:tulpar_mobile/features/trips/trip_controller.dart';
import 'package:tulpar_mobile/features/trips/trip_models.dart';

import 'support/contract_client.dart';

/// Проверка на НАСТОЯЩЕМ бэкенде: код приложения (REST, STOMP, контроллеры) играет и пассажира, и водителя.
///
/// Обычный `flutter test` её пропускает. Нужен бэкенд с профилем dev на этом компьютере, поездки запишутся в его базу:
///   flutter test test/live_backend_test.dart --dart-define=TULPAR_LIVE=true
/// Проверку анкеты водителя добавляют логин и пароль сотрудника из dev-данных бэкенда:
///   --dart-define=TULPAR_STAFF_EMAIL=... --dart-define=TULPAR_STAFF_PASSWORD=...
/// Сервер разрешает 20 кодов входа в час, один запуск тратит 5.
const _live = bool.fromEnvironment('TULPAR_LIVE');
const _staffEmail = String.fromEnvironment('TULPAR_STAFF_EMAIL'), _staffPassword = String.fromEnvironment('TULPAR_STAFF_PASSWORD');
const _api = 'http://localhost:8080/api/v1', _ws = 'ws://localhost:8080/ws';

/// Координаты под управлением теста, раз в секунду.
class _Gps implements LocationSource {
  GeoPoint at = const GeoPoint(42.8190, 74.6290);
  double? accuracy = 5;
  @override
  Future<Fix> current() async => Fix(at, accuracyMeters: accuracy, time: DateTime.now().toUtc());
  @override
  Stream<Fix> watch({required String title, required String text}) => Stream.periodic(const Duration(seconds: 1)).asyncMap((_) => current());
}

class _Person {
  _Person(this.app, this.contract, this.gps, this.stomp, this.trips, this.driver);
  final AppServices app;
  final ContractClient contract;
  final _Gps gps;
  final StompService stomp;
  final TripController trips;
  final DriverController? driver;

  void dispose() {
    driver?.dispose();
    trips.dispose();
    stomp.dispose();
  }
}

Matcher _fails(ErrorCode code) => throwsA(isA<ApiException>().having((e) => e.code, 'code', code));

Future<void> _until(bool Function() ok, String what, {int seconds = 30}) async {
  final end = DateTime.now().add(Duration(seconds: seconds));
  while (!ok() && DateTime.now().isBefore(end)) {
    await Future<void>.delayed(const Duration(milliseconds: 100));
  }
  expect(ok(), isTrue, reason: 'не дождались: $what');
}

const _asanbay = PickedAddress(address: 'Asanbay Residence', point: GeoPoint(42.81842, 74.62891), entryPointId: '55555555-5555-4555-8555-555555555501');
const _vefa = PickedAddress(address: 'Vefa Center', point: GeoPoint(42.85760, 74.60980), entryPointId: '55555555-5555-4555-8555-555555555505');
const _alaToo = PickedAddress(address: 'Ala-Too Square', point: GeoPoint(42.87592, 74.60371), entryPointId: '55555555-5555-4555-8555-555555555502');

void main() {
  if (!_live) {
    test('настоящий бэкенд', () {}, skip: 'Запускается с --dart-define=TULPAR_LIVE=true');
    return;
  }

  final people = <_Person>[];
  late _Person rider, woman, azamat, bermet;

  Future<_Person> enter(String phone, {String role = 'COMMUTER', String? firstName}) async {
    SharedPreferences.setMockInitialValues({});
    final contract = ContractClient(http.Client()), gps = _Gps();
    final app = AppServices(
      config: const AppConfig(mode: AppMode.local, apiBaseUrl: _api, wsUrl: _ws),
      prefs: await AppPrefs.open(),
      secureStore: MemorySecureStore(),
      httpClient: contract,
      stompTransport: const WebSocketStompTransport(_ws),
      location: (_) => gps,
      pushTokens: const NoPushTokens(),
    );
    final otp = await app.auth.requestOtp(phone);
    expect(otp.isExistingUser, firstName == null, reason: phone);
    final (tokens, user) = await app.auth.verifyOtp(
      phone: phone,
      code: '123456',
      role: firstName == null ? null : UserRole.values.byName(role),
      firstName: firstName,
      lastName: firstName == null ? null : 'Test',
      gender: firstName == null ? null : Gender.UNSPECIFIED,
    );
    await app.session.signIn(tokens, user);
    final stomp = app.userStomp(), isDriver = user.role == UserRole.DRIVER;
    final trips = TripController(api: app.trips, stomp: stomp, isDriver: isDriver);
    final driver = isDriver ? DriverController(app, stomp, trips) : null;
    trips.start();
    driver?.start();
    stomp.start();
    final p = _Person(app, contract, gps, stomp, trips, driver);
    people.add(p);
    await _until(() => stomp.connected && trips.loaded && (driver == null || driver.profile != null), 'вход $phone');
    return p;
  }

  setUpAll(() async {
    rider = await enter('+996700123456');
    woman = await enter('+996700654321');
    azamat = await enter('+996555987654');
    bermet = await enter('+996555876543');
    // Прошлый запуск мог оборваться посреди поездки.
    for (final p in people) {
      final t = p.trips.trip;
      if (t == null || t.status.isTerminal) continue;
      if (t.cancellationAllowed) {
        await p.trips.cancel('Cleanup before the live test');
      } else if (p.driver != null) {
        // После половины пути отменить нельзя, поэтому довозим.
        for (final s in t.openWaypoints) {
          await p.trips.completeStop(s.id!);
        }
        await p.trips.advance(TripStatus.COMPLETED);
      }
    }
    for (final p in people) {
      p.trips.dismiss();
    }
    await bermet.driver!.setOnline(false);
  });
  tearDownAll(() async {
    // Оставляем обоих водителей на линии, как в начальных данных бэкенда.
    for (final d in [azamat, bermet]) {
      await d.driver!.setOnline(true);
    }
    for (final p in people) {
      p.dispose();
    }
  });
  tearDown(() {
    for (final p in people) {
      final errors = [...p.contract.errors];
      p.contract.errors.clear();
      expect(errors, isEmpty, reason: 'Расхождения со схемой');
      p.trips.dismiss();
    }
  });

  Future<QuoteResponse> quote(_Person p, List<PickedAddress> places, {bool women = false}) {
    final b2b = places.length > 2;
    return p.app.pricing.quote(
      QuoteRequest(
        orderType: b2b ? OrderType.B2B_BATCH : OrderType.SINGLE,
        organizationId: b2b ? p.app.session.user!.organization!.id : null,
        womenOnly: women,
        stops: [
          for (final (i, a) in places.indexed)
            QuoteStop(i, i == 0 ? StopType.PICKUP : (i == places.length - 1 ? StopType.DROPOFF : StopType.WAYPOINT_DROPOFF), a),
        ],
      ),
    );
  }

  Future<TripDto> order(_Person p, PaymentMethod pay, {List<PickedAddress> places = const [_asanbay, _alaToo], bool women = false}) async {
    final q = await quote(p, places, women: women);
    final comfort = q.quotes.firstWhere((c) => c.carClass == CarClass.COMFORT);
    p.trips.adopt(await p.app.trips.create(quoteId: comfort.quoteId, paymentMethod: pay, comment: 'Blue gate'));
    return p.trips.trip!;
  }

  Future<void> online(_Person d, GeoPoint at) async {
    d.gps.at = at;
    await d.driver!.setOnline(true);
    expect(d.driver!.profile!.online, isTrue);
  }

  Future<void> takeOffer(_Person d) async {
    await _until(() => d.driver!.offers.isNotEmpty, 'оффер');
    await d.driver!.accept(d.driver!.offers.first);
    expect(d.trips.trip!.status, TripStatus.DRIVER_ASSIGNED);
  }

  Future<void> go(_Person d, _Person p, TripStatus s) async {
    await d.trips.advance(s, at: d.gps.at);
    expect(d.trips.trip!.status, s);
    await _until(() => p.trips.trip?.status == s, 'пассажир видит $s');
  }

  /// Едет по прямой от [from] до [to], точка каждые ~3 секунды уходит настоящим путём, через GPS и STOMP.
  Future<void> drive(_Person d, GeoPoint from, GeoPoint to, {int steps = 4}) async {
    for (var i = 1; i <= steps; i++) {
      d.gps.at = GeoPoint(from.lat + (to.lat - from.lat) * i / steps, from.lng + (to.lng - from.lng) * i / steps);
      await Future<void>.delayed(const Duration(milliseconds: 3300));
    }
  }

  test('наличные: от заказа до журнала комиссии', () async {
    await online(azamat, const GeoPoint(42.8230, 74.6250));
    final q = await quote(rider, [_asanbay, _alaToo]);
    expect(q.quotes.firstWhere((c) => c.carClass == CarClass.COMFORT).driversNearby, greaterThan(0));
    final balance = azamat.driver!.profile!.balanceMinor;
    final trip = await order(rider, PaymentMethod.CASH);
    expect(trip.status, TripStatus.SEARCHING_DRIVER);
    await expectLater(order(rider, PaymentMethod.CASH), _fails(ErrorCode.ACTIVE_TRIP_ALREADY_EXISTS));
    await _until(() => azamat.driver!.offers.isNotEmpty, 'оффер');
    final o = azamat.driver!.offers.single;
    expect((o.tripId, o.stopsCount, o.pickupBarrierCode), (trip.id, 2, '#7890'));
    await takeOffer(azamat);
    await _until(() => rider.trips.trip?.driver?.phone != null, 'телефон водителя');
    expect(azamat.trips.trip!.commuter!.phone, '+996700123456');

    // Ссылка для близких.
    final link = await rider.app.share.create(trip.id);
    final viewer = rider.app.shareStomp(link.token), updates = <Json>[];
    viewer
      ..subscribe('/topic/track/${link.token}', updates.add)
      ..start();
    addTearDown(viewer.dispose);

    await go(azamat, rider, TripStatus.DRIVER_EN_ROUTE);
    await drive(azamat, azamat.gps.at, _asanbay.point, steps: 2);
    await _until(() => rider.trips.trip!.etaSeconds != null, 'время подачи');
    expect(rider.trips.trip!.etaSeconds, 60, reason: 'машина уже у точки, а сервер прислал бы время всей поездки');
    await go(azamat, rider, TripStatus.DRIVER_ARRIVED);
    await go(azamat, rider, TripStatus.IN_PROGRESS);
    await expectLater(azamat.trips.advance(TripStatus.DRIVER_ARRIVED), _fails(ErrorCode.INVALID_TRIP_TRANSITION));
    // Первая точка поездки только задаёт начало отсчёта, расстояние сервер считает со второй.
    await drive(azamat, _asanbay.point, _asanbay.point, steps: 1);
    await drive(azamat, _asanbay.point, _vefa.point);
    await drive(azamat, _vefa.point, _alaToo.point, steps: 2);
    await _until(() => (rider.trips.trip!.progress ?? 0) >= 50, 'половина пути');
    await _until(() => !rider.trips.trip!.cancellationAllowed && !azamat.trips.trip!.cancellationAllowed, 'запрет отмены у обоих');
    await expectLater(rider.app.trips.cancel(trip.id, 'Late'), _fails(ErrorCode.TRIP_CANCELLATION_THRESHOLD_EXCEEDED));
    await expectLater(azamat.app.trips.cancel(trip.id, 'Late'), _fails(ErrorCode.TRIP_CANCELLATION_THRESHOLD_EXCEEDED));
    expect(rider.trips.trip!.etaSeconds, greaterThan(0));
    expect((await rider.app.share.track(link.token)).status, TripStatus.IN_PROGRESS);
    expect(updates.where((e) => e['eventType'] == 'TRACK_UPDATE'), isNotEmpty);
    await go(azamat, rider, TripStatus.COMPLETED);
    await _until(() => updates.last['eventType'] == 'TRACK_TERMINATED', 'конец трекинга');
    expect(rider.trips.trip!.driver!.phone, isNull);

    final fee = await azamat.app.payments.confirmCash(trip.id);
    expect(fee, greaterThan(0));
    await expectLater(azamat.app.payments.confirmCash(trip.id), _fails(ErrorCode.INVALID_TRIP_TRANSITION));
    await _until(() => rider.trips.trip!.paymentStatus == PaymentStatus.PAID, 'оплата у пассажира');
    final (summary, page) = await azamat.app.driver.ledger(limit: 5);
    expect((page.items.first.type, page.items.first.amountMinor, page.items.first.tripId), (LedgerEntryType.CASH_COMMISSION_DEBIT, -fee, trip.id));
    expect(summary.balanceMinor, balance - fee);

    await rider.app.trips.rate(trip.id, 5, 'Great');
    await expectLater(rider.app.trips.rate(trip.id, 5, null), _fails(ErrorCode.RATING_ALREADY_SUBMITTED));
    await azamat.app.trips.rate(trip.id, 4, null);
    await rider.app.trips.complain(trip.id, 'ROUTE', 'Live test complaint');
    final history = await rider.app.trips.history(limit: 1);
    expect(history.items.single.id, trip.id);
    expect((await azamat.app.trips.history(status: TripStatus.COMPLETED, limit: 1)).items.single.id, trip.id);
  });

  test('QR: до поездки нельзя, отказ, повтор, успех', () async {
    await online(azamat, const GeoPoint(42.8230, 74.6250));
    final trip = await order(rider, PaymentMethod.MOCK_QR);
    await takeOffer(azamat);
    await expectLater(rider.app.payments.qrIntent(trip.id), _fails(ErrorCode.INVALID_TRIP_TRANSITION));
    for (final s in const [TripStatus.DRIVER_EN_ROUTE, TripStatus.DRIVER_ARRIVED, TripStatus.IN_PROGRESS]) {
      await go(azamat, rider, s);
    }
    final first = await rider.app.payments.qrIntent(trip.id);
    expect(first.amountMinor, trip.fareMinor);
    expect(await rider.app.payments.mockConfirm(first.paymentId, success: false), PaymentStatus.FAILED);
    await _until(() => rider.trips.trip!.paymentStatus == PaymentStatus.FAILED, 'отказ оплаты');
    expect(rider.trips.trip!.canPayByQr, isTrue);
    await go(azamat, rider, TripStatus.COMPLETED);
    final again = await rider.app.payments.qrIntent(trip.id);
    expect(await rider.app.payments.mockConfirm(again.paymentId, success: true), PaymentStatus.PAID);
    await _until(() => azamat.trips.trip!.paymentStatus == PaymentStatus.PAID, 'водитель видит оплату');
    final (_, page) = await azamat.app.driver.ledger(limit: 1);
    expect(page.items.single.type, LedgerEntryType.QR_TRIP_CREDIT);
    expect(page.items.single.amountMinor, inExclusiveRange(0, trip.fareMinor));
  });

  test('бизнес-поездка: завершить можно только после всех остановок', () async {
    await online(azamat, const GeoPoint(42.8230, 74.6250));
    final trip = await order(rider, PaymentMethod.ORGANIZATION_INVOICE, places: [_asanbay, _vefa, _alaToo]);
    await takeOffer(azamat);
    for (final s in const [TripStatus.DRIVER_EN_ROUTE, TripStatus.DRIVER_ARRIVED, TripStatus.IN_PROGRESS]) {
      await go(azamat, rider, s);
    }
    await expectLater(azamat.trips.advance(TripStatus.COMPLETED), _fails(ErrorCode.INVALID_TRIP_TRANSITION));
    expect(azamat.trips.trip!.openWaypoints, hasLength(1));
    await azamat.trips.completeStop(azamat.trips.trip!.openWaypoints.single.id!);
    expect(azamat.trips.trip!.openWaypoints, isEmpty);
    await go(azamat, rider, TripStatus.COMPLETED);
    final (_, page) = await azamat.app.driver.ledger(limit: 1);
    expect((page.items.single.type, page.items.single.tripId), (LedgerEntryType.B2B_TRIP_CREDIT, trip.id));
  });

  test('WOMEN: заказ получает только проверенная женщина, отмены с обеих сторон', () async {
    await expectLater(quote(rider, [_asanbay, _alaToo], women: true), _fails(ErrorCode.WOMEN_OPTION_NOT_ELIGIBLE));
    await online(azamat, const GeoPoint(42.8186, 74.6289));
    await online(bermet, const GeoPoint(42.8230, 74.6250));
    await order(woman, PaymentMethod.CASH, women: true);
    await _until(() => bermet.driver!.offers.isNotEmpty, 'оффер WOMEN');
    expect(bermet.driver!.offers.single.womenOnly, isTrue);
    expect(azamat.driver!.offers, isEmpty);
    await takeOffer(bermet);
    await woman.trips.cancel('Plans changed');
    await _until(() => bermet.trips.trip!.status == TripStatus.CANCELLED, 'водитель видит отмену');
    bermet.trips.dismiss();
    woman.trips.dismiss();

    await order(woman, PaymentMethod.CASH, women: true);
    await takeOffer(bermet);
    await bermet.trips.cancel('Problem with the car');
    await _until(() => woman.trips.trip!.status == TripStatus.CANCELLED, 'пассажир видит отмену');
    woman.trips.dismiss();
    bermet.trips.dismiss();

    // Пассажир отменяет, пока оффер ещё на экране водителя.
    await order(woman, PaymentMethod.CASH, women: true);
    await _until(() => bermet.driver!.offers.isNotEmpty, 'оффер');
    final stale = bermet.driver!.offers.single;
    await woman.trips.cancel('Plans changed');
    await _until(() => bermet.driver!.offers.isEmpty, 'оффер снят');
    expect(bermet.driver!.offerLost.value, 'COMMUTER_CANCELLED');
    await expectLater(bermet.driver!.accept(stale), _fails(ErrorCode.OFFER_EXPIRED_OR_TAKEN));
    await bermet.driver!.setOnline(false);
  });

  test('отказ и молчание: оффер уходит дальше, потом «водитель не найден»', () async {
    await online(azamat, const GeoPoint(42.8186, 74.6289));
    await online(bermet, const GeoPoint(42.8230, 74.6250));
    await order(rider, PaymentMethod.CASH);
    await _until(() => azamat.driver!.offers.isNotEmpty, 'оффер ближайшему');
    await azamat.driver!.decline(azamat.driver!.offers.single);
    await _until(() => bermet.driver!.offers.isNotEmpty, 'оффер следующему');
    await _until(() => bermet.driver!.offers.isEmpty && bermet.driver!.offerLost.value != null, 'время вышло', seconds: 40);
    // Приложение само убирает истёкший оффер, а событие сервера приходит следом.
    await _until(() => rider.trips.trip!.status == TripStatus.NO_DRIVER_FOUND, 'никого не нашлось', seconds: 40);
    await bermet.driver!.setOnline(false);
  });

  test('класс без машин: цена предупреждает, заказ сразу закрывается', () async {
    final minivan = (await quote(rider, [_asanbay, _alaToo])).quotes.firstWhere((c) => c.carClass == CarClass.MINIVAN);
    expect(minivan.driversNearby, 0);
    rider.trips.adopt(await rider.app.trips.create(quoteId: minivan.quoteId, paymentMethod: PaymentMethod.CASH));
    await _until(() => rider.trips.trip!.status == TripStatus.NO_DRIVER_FOUND, 'NO_DRIVER_FOUND');
  });

  test('адреса, плитки, профиль, токены', () async {
    final geo = rider.app.geo;
    final mall = (await geo.search('Asia Mall')).first;
    expect(mall.entryPoints.first.barrierCode, 'AM01');
    expect((await geo.nearby(_asanbay.point)).first.driverInstructions, isNotEmpty);
    expect((await geo.reverse(_asanbay.point)).nearestEntryPoint!.id, _asanbay.entryPointId);
    await expectLater(geo.reverse(const GeoPoint(43.0613, 74.4776)), _fails(ErrorCode.OUTSIDE_SERVICE_AREA));
    expect(await geo.trafficTile(13, 5793, 3022), isNotEmpty);

    await rider.app.session.rename('Aibek', 'Turgunov');
    final before = rider.app.tokens.accessToken;
    final fresh = await Future.wait([for (var i = 0; i < 3; i++) rider.app.tokens.refresh(rejected: before)]);
    expect(fresh.toSet(), hasLength(1), reason: 'одновременные обновления сливаются в одно, иначе сервер отозвал бы вход');
    expect((await rider.app.auth.me()).phone, '+996700123456');

    rider.stomp.stop();
    rider.stomp.start();
    await _until(() => rider.stomp.connected, 'переподключение');
  });

  test('новый водитель: анкета, ожидание, одобрение, первый выход на линию', () async {
    final phone = '+996555${100000 + Random().nextInt(899999)}';
    final d = await enter(phone, role: 'DRIVER', firstName: 'Newbie');
    expect(d.driver!.profile!.verification, DriverVerification.UNSUBMITTED);
    // Раньше приложение подписывалось на офферы сразу, и сервер по кругу рвал соединение.
    var drops = 0;
    void watch() => drops += d.stomp.connected ? 0 : 1;
    d.stomp.addListener(watch);
    await Future<void>.delayed(const Duration(seconds: 5));
    d.stomp.removeListener(watch);
    expect((d.stomp.connected, drops), (true, 0));

    await expectLater(d.driver!.setOnline(true), _fails(ErrorCode.DRIVER_NOT_VERIFIED));
    VehicleForm car(String plate) => VehicleForm(make: 'Kia', model: 'K5', year: 2022, color: 'Black', plateNumber: plate, carClass: CarClass.ECONOMY);
    await expectLater(
      d.app.driver.submitProfile(licenseNumber: 'KG-1', vehicle: car('01KG 482 ABC')),
      throwsA(isA<ApiException>().having((e) => e.fieldMessage('plateNumber'), 'ошибка под полем номера', isNotNull)),
    );
    d.driver!.adopt(await d.app.driver.submitProfile(licenseNumber: 'KG-${phone.substring(7)}', vehicle: car('L ${phone.substring(7)}')));
    expect(d.driver!.profile!.verification, DriverVerification.PENDING_VERIFICATION);

    if (_staffEmail.isEmpty) return markTestSkipped('Без логина сотрудника одобрение анкеты не проверено');
    final token = (await _staff('auth/login', {'email': _staffEmail, 'password': _staffPassword}))['accessToken'] as String;
    final id = d.driver!.profile!.driverId;
    await _staff('drivers/$id/reject', {'reason': 'Plate photo is blurry'}, token);
    await d.driver!.refresh();
    expect((d.driver!.profile!.verification, d.driver!.profile!.rejectionReason), (DriverVerification.REJECTED, 'Plate photo is blurry'));
    d.driver!.adopt(await d.app.driver.submitProfile(licenseNumber: 'KG-${phone.substring(7)}', vehicle: car('L ${phone.substring(7)}')));
    await _staff('drivers/$id/verify', {'approveVehicle': true, 'womenVerified': false}, token);
    // Приложение узнаёт об этом само.
    await _until(() => d.driver!.profile!.canGoOnline, 'одобрение', seconds: 20);
    await expectLater(d.app.driver.setOnline(true), _fails(ErrorCode.VALIDATION_ERROR), reason: 'в первый раз нужны координаты');
    await online(d, const GeoPoint(42.8186, 74.6289));

    final q = await quote(woman, [_asanbay, _alaToo]);
    final economy = q.quotes.firstWhere((c) => c.carClass == CarClass.ECONOMY);
    expect(economy.driversNearby, greaterThan(0));
    woman.trips.adopt(await woman.app.trips.create(quoteId: economy.quoteId, paymentMethod: PaymentMethod.CASH));
    await takeOffer(d);
    await woman.trips.cancel('Plans changed');
    await _until(() => d.trips.trip!.status == TripStatus.CANCELLED, 'отмена');

    // Блокировка посреди смены.
    await _staff('drivers/$id/suspend', {'reason': 'Live test'}, token);
    await d.driver!.refresh();
    expect(d.driver!.profile!.verification, DriverVerification.SUSPENDED);
    expect(d.driver!.profile!.online, isFalse);
    d.stomp.stop();
    d.stomp.start();
    await _until(() => d.stomp.connected, 'соединение после блокировки');
    await d.app.session.signOut();
    expect(d.app.tokens.hasSession, isFalse);
  });
}

Future<Json> _staff(String path, Json body, [String? token]) async {
  final r = await http.post(
    Uri.parse('$_api/admin/$path'),
    headers: {'content-type': 'application/json', 'authorization': ?(token == null ? null : 'Bearer $token')},
    body: jsonEncode(body),
  );
  expect(r.statusCode, lessThan(300), reason: 'staff $path: ${r.body}');
  return r.body.isEmpty ? {} : jsonDecode(r.body) as Json;
}
