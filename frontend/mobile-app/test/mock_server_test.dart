import 'package:clock/clock.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tulpar_mobile/app_services.dart';
import 'package:tulpar_mobile/core/models/enums.dart';
import 'package:tulpar_mobile/core/network/api_exception.dart';
import 'package:tulpar_mobile/core/util/geo.dart';
import 'package:tulpar_mobile/features/driver/driver_models.dart';
import 'package:tulpar_mobile/features/geo/geo_models.dart';
import 'package:tulpar_mobile/features/pricing/pricing_models.dart';
import 'package:tulpar_mobile/features/trips/trip_models.dart';

import 'package:tulpar_mobile/core/storage/secure_store.dart';
import 'package:tulpar_mobile/mocks/mock_server.dart';

import 'support/harness.dart';

const a = PickedAddress(address: 'Asanbay', point: GeoPoint(42.81842, 74.62891), entryPointId: '55555555-5555-4555-8555-555555555501');
const b = PickedAddress(address: 'Chuy 148', point: GeoPoint(42.87592, 74.60371));
const c = PickedAddress(address: 'VEFA', point: GeoPoint(42.85705, 74.60960));

Matcher fails(ErrorCode code) => throwsA(isA<ApiException>().having((e) => e.code, 'code', code));

/// Время, которым управляет тест.
class Time {
  DateTime now = DateTime.utc(2026, 12, 20, 6);
  void pass(int seconds) => now = now.add(Duration(seconds: seconds));
  Future<T> run<T>(Future<T> Function() f) => withClock(Clock(() => now), f);
}

QuoteRequest single({bool women = false}) =>
    QuoteRequest(orderType: OrderType.SINGLE, womenOnly: women, stops: const [QuoteStop(0, StopType.PICKUP, a), QuoteStop(1, StopType.DROPOFF, b)]);

void main() {
  late Time time;
  setUp(() => time = Time());

  Future<TripDto> order(AppServices app, {PaymentMethod pay = PaymentMethod.CASH}) async {
    final q = await app.pricing.quote(single());
    return app.trips.create(quoteId: q.quotes[1].quoteId, paymentMethod: pay, comment: 'Blue gate');
  }

  test('остановка в запросе цены содержит ровно шесть полей контракта', () {
    expect(single().toJson()['stops'][0].keys, ['sequence', 'type', 'lat', 'lng', 'address', 'entryPointId']);
    expect(single().toJson().keys, ['orderType', 'organizationId', 'womenOnly', 'carClass', 'stops']);
  });

  test('правила числа остановок', () {
    QuoteRequest b2b(int n, {String? org = 'org'}) => QuoteRequest(
      orderType: OrderType.B2B_BATCH,
      organizationId: org,
      stops: [
        for (var i = 0; i < n; i++) QuoteStop(i, i == 0 ? StopType.PICKUP : (i == n - 1 ? StopType.DROPOFF : StopType.WAYPOINT_PICKUP), i.isEven ? a : b),
      ],
    );
    expect([2, 3, 4, 5].map((n) => b2b(n).isValid), [false, true, true, false]);
    expect(b2b(3, org: null).isValid, isFalse);
    expect(single().isValid, isTrue);
    const far = PickedAddress(address: 'Airport', point: GeoPoint(43.0613, 74.4776));
    expect(const QuoteRequest(orderType: OrderType.SINGLE, stops: [QuoteStop(0, StopType.PICKUP, a), QuoteStop(1, StopType.DROPOFF, far)]).isValid, isFalse);
  });

  test(
    'поездка пассажира: статусы, приватность, 204, оплата, оценка',
    () => time.run(() async {
      final app = await makeApp();
      await login(app, '+996700123456');
      expect(await app.trips.active(), isNull);
      var t = await order(app, pay: PaymentMethod.MOCK_QR);
      expect((t.status, t.driver, t.commuter?.phone), (TripStatus.SEARCHING_DRIVER, null, null));
      await expectLater(order(app), fails(ErrorCode.ACTIVE_TRIP_ALREADY_EXISTS));
      expect(t.canPayByQr, isFalse);
      await expectLater(app.payments.qrIntent(t.id), fails(ErrorCode.INVALID_TRIP_TRANSITION));

      final seen = <TripStatus>{t.status};
      for (var i = 0; i < 100 && !t.status.isTerminal; i++) {
        time.pass(1);
        t = await app.trips.byId(t.id);
        seen.add(t.status);
        expect((t.raw['driver'] as Map?)?['phone'] != null, t.status.phonesVisible, reason: t.status.name);
      }
      expect(seen, {
        TripStatus.SEARCHING_DRIVER,
        TripStatus.DRIVER_ASSIGNED,
        TripStatus.DRIVER_EN_ROUTE,
        TripStatus.DRIVER_ARRIVED,
        TripStatus.IN_PROGRESS,
        TripStatus.COMPLETED,
      });
      expect((t.raw['driver'] as Map)['currentLocation'], isNull);
      expect(await app.trips.active(), isNull);

      final i = await app.payments.qrIntent(t.id);
      expect(i.amountMinor, t.fareMinor);
      expect(await app.payments.mockConfirm(i.paymentId, success: false), PaymentStatus.FAILED);
      final again = await app.payments.qrIntent(t.id);
      expect(await app.payments.mockConfirm(again.paymentId, success: true), PaymentStatus.PAID);
      expect(t.canRate, isTrue);
      await app.trips.rate(t.id, 5, null);
      expect((await app.trips.byId(t.id)).canRate, isFalse);
      await expectLater(app.trips.rate(t.id, 4, null), fails(ErrorCode.RATING_ALREADY_SUBMITTED));
      await app.trips.complain(t.id, 'SAFETY', 'Too fast');
      await expectLater(app.trips.complain(t.id, 'SAFETY', 'abc'), fails(ErrorCode.VALIDATION_ERROR));
    }),
  );

  test(
    'отмена закрывается на 50 % пути',
    () => time.run(() async {
      final app = await makeApp();
      await login(app, '+996700123456');
      var t = await order(app);
      for (var i = 0; i < 100; i++) {
        time.pass(1);
        t = await app.trips.byId(t.id);
        if (t.status == TripStatus.IN_PROGRESS && !t.cancellationAllowed) break;
      }
      expect(t.progress, inInclusiveRange(50, 53));
      await expectLater(app.trips.cancel(t.id, 'x'), fails(ErrorCode.TRIP_CANCELLATION_THRESHOLD_EXCEEDED));
    }),
  );

  test('без флага сервера правило 50 % считается по расстоянию', () {
    TripDto t(int covered) => TripDto.fromJson({'id': 'x', 'status': 'IN_PROGRESS', 'coveredDistanceMeters': covered, 'plannedDistanceMeters': 1001});
    expect((t(500).cancellationAllowed, t(501).cancellationAllowed), (true, false));
    expect(TripDto.fromJson({'id': 'x', 'status': 'IN_PROGRESS'}).cancellationAllowed, isTrue);
  });

  test('экран не покажет телефон и место, даже если сервер прислал их не вовремя', () {
    final person = {
      'firstName': 'A',
      'phone': '+996700123456',
      'currentLocation': {'lat': 42.8, 'lng': 74.6},
    };
    for (final s in TripStatus.values) {
      final d = TripDto.fromJson({'id': 'x', 'status': s.name, 'driver': person}).driver!;
      expect(d.phone != null, s.phonesVisible, reason: s.name);
      expect(d.currentLocation != null, !s.isTerminal, reason: s.name);
    }
  });

  test(
    'цена истекает, WOMEN и организация проверяются',
    () => time.run(() async {
      final app = await makeApp();
      await login(app, '+996700123456');
      final q = await app.pricing.quote(single());
      expect(q.quotes.map((x) => x.carClass), CarClass.values);
      for (final x in q.quotes) {
        final f = x.breakdown;
        expect(x.totalMinor, f.base + f.distance + f.time + f.traffic + f.multiStop);
      }
      time.pass(301);
      await expectLater(app.trips.create(quoteId: q.quotes.first.quoteId, paymentMethod: PaymentMethod.CASH), fails(ErrorCode.QUOTE_EXPIRED));
      await expectLater(app.pricing.quote(single(women: true)), fails(ErrorCode.WOMEN_OPTION_NOT_ELIGIBLE));
    }),
  );

  test(
    'OTP: пауза 60 секунд с Retry-After, срок 5 минут, новый пользователь',
    () => time.run(() async {
      final app = await makeApp();
      final r = await app.auth.requestOtp('0555 11 22 33');
      expect((r.normalizedPhone, r.isExistingUser), ('+996555112233', false));
      await expectLater(
        app.auth.requestOtp('0555112233'),
        throwsA(isA<ApiException>().having((e) => e.code, 'code', ErrorCode.RATE_LIMIT_EXCEEDED).having((e) => e.retryAfterSeconds, 'wait', 60)),
      );
      await expectLater(app.auth.verifyOtp(phone: r.normalizedPhone, code: '000000'), fails(ErrorCode.OTP_INVALID));
      await expectLater(app.auth.verifyOtp(phone: r.normalizedPhone, code: '123456'), fails(ErrorCode.VALIDATION_ERROR));
      time.pass(301);
      await expectLater(app.auth.verifyOtp(phone: r.normalizedPhone, code: '123456'), fails(ErrorCode.OTP_EXPIRED));
      await expectLater(app.auth.requestOtp('+996123456789'), fails(ErrorCode.INVALID_KG_PHONE));
    }),
  );

  test(
    'новый водитель: анкета, проверка, первый выход онлайн требует координаты',
    () => time.run(() async {
      final app = await makeApp();
      await app.auth.requestOtp('0555112233');
      final (tokens, user) = await app.auth.verifyOtp(phone: '+996555112233', code: '123456', role: UserRole.DRIVER, firstName: 'Bek', lastName: 'A');
      await app.tokens.save(tokens);
      var p = await app.driver.me();
      expect((p.verification, p.vehicle, p.canGoOnline), (DriverVerification.UNSUBMITTED, null, false));
      const car = VehicleForm(make: 'Honda', model: 'Fit', year: 2015, color: 'White', plateNumber: '01KG 1', carClass: CarClass.ECONOMY);
      await app.driver.submitProfile(licenseNumber: 'KG-1', vehicle: car);
      p = await app.driver.me();
      expect((p.verification, p.vehicle!.approved), (DriverVerification.PENDING_VERIFICATION, false));
      await expectLater(app.driver.setOnline(true, at: GeoPoint.center), fails(ErrorCode.DRIVER_NOT_VERIFIED));
      app.mock!.setVerification(user.id, DriverVerification.VERIFIED);
      await expectLater(app.driver.setOnline(true), fails(ErrorCode.VALIDATION_ERROR));
      await expectLater(app.driver.setOnline(true, at: const GeoPoint(43.1, 74.5)), fails(ErrorCode.OUTSIDE_SERVICE_AREA));
      expect(await app.driver.setOnline(true, at: GeoPoint.center), isTrue);
      // Повторная анкета сбрасывает проверку и онлайн.
      await app.driver.submitProfile(licenseNumber: 'KG-1', vehicle: car);
      p = await app.driver.me();
      expect((p.verification, p.online), (DriverVerification.PENDING_VERIFICATION, false));
    }),
  );

  test(
    'история и журнал листаются курсором без пропусков и повторов',
    () => time.run(() async {
      final app = await makeApp();
      await login(app, '+996555987654');
      final ids = <String>[];
      String? cursor;
      do {
        final page = await app.trips.history(cursor: cursor, limit: 7);
        ids.addAll(page.items.map((t) => t.id));
        cursor = page.hasNext ? page.nextCursor : null;
      } while (cursor != null);
      expect(ids.length, 24);
      expect(ids.toSet().length, 24);
      final (s, all) = await app.driver.ledger(limit: 100);
      expect(s.balanceMinor, all.items.fold(0, (sum, e) => sum + e.amountMinor));
      final (_, week) = await app.driver.ledger(limit: 100, from: time.now.subtract(const Duration(days: 7)));
      expect(week.items.length, inInclusiveRange(1, all.items.length - 1));
    }),
  );

  test(
    'ссылка: без входа, без личных данных, после отзыва 410',
    () => time.run(() async {
      final app = await makeApp();
      await login(app, '+996700123456');
      final t = await order(app);
      final link = await app.share.create(t.id);
      time.pass(15);
      final viewer = await makeApp(server: app.mock);
      final track = await viewer.share.track(link.token);
      expect(track.status, TripStatus.DRIVER_EN_ROUTE);
      expect(track.raw.toString(), isNot(contains('+996')));
      expect(track.raw.toString(), isNot(contains('Turgunov')));
      expect((await app.trips.byId(t.id)).share?.shareUrl, link.shareUrl);
      await app.share.revoke(t.id);
      await expectLater(viewer.share.track(link.token), fails(ErrorCode.SHARE_LINK_REVOKED_OR_EXPIRED));
      await expectLater(viewer.share.track('unknown'), fails(ErrorCode.RESOURCE_NOT_FOUND));
    }),
  );

  test(
    'перезапуск приложения сохраняет поездку и сессию',
    () => time.run(() async {
      String? disk;
      final store = MemorySecureStore();
      final app = await makeApp(
        server: MockServer(persist: (j) => disk = j),
        store: store,
      );
      await login(app, '+996700123456');
      final t = await order(app);
      time.pass(20);
      final again = await makeApp(
        server: MockServer(saved: disk),
        store: store,
      );
      await again.session.restore();
      expect(again.session.user?.firstName, 'Aibek');
      final back = await again.trips.active();
      expect((back?.id, back?.status), (t.id, TripStatus.DRIVER_EN_ROUTE));
    }),
  );
}
