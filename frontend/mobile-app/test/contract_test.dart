import 'dart:convert';

import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:tulpar_mobile/core/models/enums.dart';
import 'package:tulpar_mobile/core/util/geo.dart';
import 'package:tulpar_mobile/features/driver/driver_models.dart';
import 'package:tulpar_mobile/features/pricing/pricing_models.dart';
import 'package:tulpar_mobile/mocks/mock_server.dart';

import 'mock_server_test.dart' show Time, a, b, c;
import 'support/contract_client.dart';
import 'support/harness.dart';

/// Проходит все операции мобильного приложения. Сами поля сверяет ContractClient, здесь важно ничего не пропустить.
void main() {
  test('каждая операция из схемы бэкенда вызвана и совпала с ней', () {
    final time = Time();
    return time.run(() async {
      final mock = MockServer()..settings.nextOffer = 'B2B';
      final app = await makeApp(server: mock);
      await login(app, '+996700123456');
      final phone = await app.auth.updateMe(firstName: 'Aibek', lastName: 'Turgunov', preferredLocale: 'ky');
      await app.auth.registerPushToken(deviceId: app.prefs.deviceId, platform: Platform.ANDROID, pushToken: 'token', appVersion: '1.0.0+1');
      expect((await app.auth.me()).phone, phone.phone);
      expect(await app.geo.search('osh', near: GeoPoint.center, limit: 5), isNotEmpty);
      await app.geo.reverse(a.point);
      expect(await app.geo.nearby(a.point), isNotEmpty);
      await app.geo.trafficTile(12, 2896, 1504);

      Future<String> order(OrderType type, PaymentMethod pay) async {
        final b2b = type == OrderType.B2B_BATCH;
        final q = await app.pricing.quote(
          QuoteRequest(
            orderType: type,
            organizationId: b2b ? app.session.user?.organization?.id ?? phone.organization!.id : null,
            stops: [
              const QuoteStop(0, StopType.PICKUP, a),
              if (b2b) const QuoteStop(1, StopType.WAYPOINT_DROPOFF, c),
              QuoteStop(b2b ? 2 : 1, StopType.DROPOFF, b),
            ],
          ),
        );
        return (await app.trips.create(quoteId: q.quotes.first.quoteId, paymentMethod: pay, comment: 'Gate')).id;
      }

      final batch = await order(OrderType.B2B_BATCH, PaymentMethod.ORGANIZATION_INVOICE);
      expect((await app.trips.cancel(batch, 'Plans changed')).cancelledAt, isNotNull);

      time.pass(1);
      final id = await order(OrderType.SINGLE, PaymentMethod.MOCK_QR);
      time.pass(20);
      expect((await app.trips.active())!.driver!.currentLocation, isNotNull);
      final link = await app.share.create(id);
      final track = await app.share.track(link.token);
      expect((track.driverName, track.vehicle?.plate, track.pickupAddress), ('Azamat', '01KG 482 ABC', 'Asanbay'));
      await app.share.revoke(id);
      time.pass(100);
      final intent = await app.payments.qrIntent(id);
      await app.payments.mockConfirm(intent.paymentId, success: true);
      await app.trips.rate(id, 5, 'Good');
      await app.trips.complain(id, 'ROUTE', 'Long way');
      final done = await app.trips.byId(id);
      expect((done.paymentStatus, done.rated, done.completedAt != null), (PaymentStatus.PAID, true, true));
      expect((await app.trips.history()).items.first.id, id);
      final before = app.tokens.refreshToken;
      mock.expireAccessTokens();
      await app.auth.me();
      expect(app.tokens.refreshToken, isNot(before));
      await app.auth.logout(refreshToken: app.tokens.refreshToken!, deviceId: app.prefs.deviceId);

      final d = await makeApp(server: mock);
      final me = await login(d, '+996555987654');
      Future<DispatchOffer> offer() async {
        DispatchOffer? got;
        final off = mock.addSubscriber(me.id, '/user/queue/driver/offers', (e) {
          if (e['eventType'] == 'DISPATCH_OFFER') got = DispatchOffer.fromJson(e);
        });
        mock.sendOfferNow(me.id);
        off();
        return got!;
      }

      var o = await offer();
      await d.trips.declineOffer(o.tripId, o.offerId);
      for (final kind in ['B2B', 'CASH']) {
        mock.settings.nextOffer = kind;
        o = await offer();
        var t = await d.trips.acceptOffer(o.tripId, o.offerId);
        while (!t.status.isTerminal) {
          for (final s in t.status == TripStatus.IN_PROGRESS ? t.openWaypoints : const <Never>[]) {
            t = await d.trips.completeStop(t.id, s.id!);
          }
          t = await d.trips.setStatus(t.id, t.status.nextForDriver!, at: GeoPoint.center);
        }
        if (kind == 'CASH') expect(await d.payments.confirmCash(t.id), greaterThan(0));
      }
      final (_, ledger) = await d.driver.ledger(limit: 2, from: time.now.subtract(const Duration(days: 1)), to: time.now);
      expect(ledger.items.map((e) => (e.type, e.amountMinor.isNegative)), [
        (LedgerEntryType.CASH_COMMISSION_DEBIT, true),
        (LedgerEntryType.B2B_TRIP_CREDIT, false),
      ]);
      await d.driver.setOnline(false);
      final p = await d.driver.submitProfile(
        licenseNumber: 'KG-2',
        vehicle: const VehicleForm(make: 'Honda', model: 'Fit', year: 2015, color: 'White', plateNumber: '01KG 1', carClass: CarClass.ECONOMY),
      );
      expect(p.verification, DriverVerification.PENDING_VERIFICATION);
      await d.driver.me();

      final seen = {...contractOf(app).covered, ...contractOf(d).covered};
      expect(ContractClient.operations.difference(seen), isEmpty);
      expect(ContractClient.operations.length, 33);
    });
  });

  test('сама сверка замечает лишнее, пропавшее и неверное', () async {
    Future<List<String>> errors(String reply, {required String body}) async {
      final c = ContractClient(MockClient((_) async => http.Response.bytes(utf8.encode(reply), 200)));
      await c.post(Uri.parse('http://x/api/v1/trips/1/cancel'), body: body);
      return c.errors;
    }

    final found = (await errors('{"id":"не uuid","status":"LOST","extra":1}', body: '{"why":"x"}')).join('; ');
    for (final what in ['лишнее поле extra', 'ожидали uuid', 'ожидали одно из', 'нет поля lockedFareMinorUnits', 'лишнее поле why', 'нет поля reason']) {
      expect(found, contains(what));
    }
  });
}
