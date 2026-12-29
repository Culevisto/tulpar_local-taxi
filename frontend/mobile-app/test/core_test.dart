import 'dart:convert';

import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:tulpar_mobile/mocks/mock_routes.dart';
import 'package:tulpar_mobile/features/geo/map_style.dart';
import 'package:tulpar_mobile/core/l10n/strings.dart';
import 'package:tulpar_mobile/core/models/enums.dart';
import 'package:tulpar_mobile/core/models/json.dart';
import 'package:tulpar_mobile/core/network/api_exception.dart';
import 'package:tulpar_mobile/core/util/format.dart';
import 'package:tulpar_mobile/core/util/geo.dart';
import 'package:tulpar_mobile/core/util/server_clock.dart';
import 'package:tulpar_mobile/features/share/share_api.dart';

/// Блок раздела 1.6 контракта, буква в букву.
const contractEnums = '''
UserRole:             COMMUTER | DRIVER | MANAGER | ADMIN
AccountStatus:        ACTIVE | SUSPENDED | BLOCKED
Gender:               FEMALE | MALE | UNSPECIFIED
DriverVerification:   UNSUBMITTED | PENDING_VERIFICATION | VERIFIED | REJECTED | SUSPENDED
CarClass:             ECONOMY | COMFORT | BUSINESS | MINIVAN
OrderType:            SINGLE | B2B_BATCH
PaymentMethod:        CASH | MOCK_QR | ORGANIZATION_INVOICE
PaymentStatus:        PENDING | PAID | FAILED | REFUNDED
TrafficSource:        TOMTOM_LIVE | HISTORICAL_PROFILE | SYNTHETIC_FALLBACK
CongestionLevel:      FREE_FLOW | MODERATE | HEAVY | SEVERE
TripStatus:           CREATED | SEARCHING_DRIVER | DRIVER_ASSIGNED | DRIVER_EN_ROUTE | DRIVER_ARRIVED | IN_PROGRESS | COMPLETED | CANCELLED | NO_DRIVER_FOUND
StopType:             PICKUP | WAYPOINT_PICKUP | WAYPOINT_DROPOFF | DROPOFF
StopStatus:           PENDING | REACHED | COMPLETED
LedgerEntryType:      CASH_COMMISSION_DEBIT | QR_TRIP_CREDIT | B2B_TRIP_CREDIT | MANUAL_ADJUSTMENT
ComplaintStatus:      OPEN | IN_REVIEW | RESOLVED | DISMISSED
Platform:             ANDROID | IOS | WEB
''';

void main() {
  test('все 16 enum совпадают с контрактом', () {
    final ours = <String, List<Enum>>{
      'UserRole': UserRole.values,
      'AccountStatus': AccountStatus.values,
      'Gender': Gender.values,
      'DriverVerification': DriverVerification.values,
      'CarClass': CarClass.values,
      'OrderType': OrderType.values,
      'PaymentMethod': PaymentMethod.values,
      'PaymentStatus': PaymentStatus.values,
      'TrafficSource': TrafficSource.values,
      'CongestionLevel': CongestionLevel.values,
      'TripStatus': TripStatus.values,
      'StopType': StopType.values,
      'StopStatus': StopStatus.values,
      'LedgerEntryType': LedgerEntryType.values,
      'ComplaintStatus': ComplaintStatus.values,
      'Platform': Platform.values,
    };
    final lines = contractEnums.trim().split('\n');
    expect(lines, hasLength(16));
    for (final line in lines) {
      final [name, values] = line.split(':');
      expect(ours[name]!.map((e) => e.name), values.split('|').map((v) => v.trim()), reason: name);
    }
  });

  test('25 кодов ошибок, и у каждого есть текст на двух языках', () {
    expect(ErrorCode.values, hasLength(25));
    for (final c in ErrorCode.values) {
      expect(kStrings['err.${c.name}'], isNotNull, reason: c.name);
    }
    for (final e in kStrings.entries) {
      expect(e.value.$1.trim(), isNotEmpty, reason: e.key);
      expect(e.value.$2.trim(), isNotEmpty, reason: e.key);
    }
  });

  test('каждый текст, который просит экран, существует', () {
    final used = <String>{};
    for (final f in Directory('lib').listSync(recursive: true).whereType<File>().where((f) => f.path.endsWith('.dart') && !f.path.contains('strings.dart'))) {
      for (final m in RegExp(
        r"'((?:err|status|pay|method|c|auth|gender|nav|b|traffic|cong|g|a|x|q|s|t|r|h|p|d|e|ledger|m)\.[A-Za-z0-9_.]+)'",
      ).allMatches(f.readAsStringSync())) {
        used.add(m[1]!);
      }
    }
    expect(used.length, greaterThan(150));
    expect(used.where((k) => !kStrings.containsKey(k)), isEmpty);
    for (final (prefix, values) in <(String, List<Enum>)>[
      ('status', TripStatus.values),
      ('pay', PaymentStatus.values),
      ('method', PaymentMethod.values),
      ('gender', Gender.values),
      ('traffic', TrafficSource.values),
      ('cong', CongestionLevel.values),
      ('ledger', LedgerEntryType.values),
    ]) {
      for (final v in values) {
        expect(kStrings['$prefix.${v.name}'], isNotNull, reason: '$prefix.${v.name}');
      }
    }
  });

  test('телефоны нормализуются по разделу 1.3', () {
    for (final ok in ['+996700123456', '996700123456', '0700123456', '0700 12-34-56', '+996 (700) 12-34-56']) {
      expect(normalizeKgPhone(ok), '+996700123456', reason: ok);
    }
    for (final bad in ['', '700123456', '+79161234567', '+99670012345', '07001234567', '0700abc456', '++996700123456']) {
      expect(normalizeKgPhone(bad), isNull, reason: bad);
    }
  });

  test('деньги: только целые тыйыны', () {
    expect(formatMoney(24500), '245 KGS');
    expect(formatMoney(24550), '245.50 KGS');
    expect(formatMoney(5), '0.05 KGS');
    expect(formatMoney(-720), '−7.20 KGS');
    expect(formatMoney(123456700, sign: true), '+1\u00A0234\u00A0567 KGS');
    expect(() => <String, dynamic>{'x': 245.5}.integer('x'), throwsFormatException);
  });

  test('границы Бишкека включительно', () {
    expect(const GeoPoint(42.75, 74.40).inServiceArea, isTrue);
    expect(const GeoPoint(42.98, 74.75).inServiceArea, isTrue);
    expect(const GeoPoint(42.7499, 74.5).inServiceArea, isFalse);
    expect(const GeoPoint(43.0613, 74.4776).inServiceArea, isFalse);
    expect(const GeoPoint(42.87, 74.751).inServiceArea, isFalse);
  });

  test('маршрут кодируется и раскодируется, мусор не роняет карту', () {
    const pts = [GeoPoint(42.81842, 74.62891), GeoPoint(42.87592, 74.60371), GeoPoint(42.80001, 74.65)];
    final back = decodePolyline(encodePolyline(pts))!;
    for (final (i, p) in back.indexed) {
      expect(p.lat, closeTo(pts[i].lat, 1e-5));
      expect(p.lng, closeTo(pts[i].lng, 1e-5));
    }
    // Образец из документации формата: закодировано верно, но это не Бишкек.
    expect(encodePolyline(const [GeoPoint(38.5, -120.2), GeoPoint(40.7, -120.95), GeoPoint(43.252, -126.453)]), r'_p~iF~ps|U_ulLnnqC_mqNvxq`@');
    for (final bad in ['', 'abc', 'LINESTRING(1 2)', '~~~~~~~~~~~~~~~~', '{"a":1}']) {
      expect(decodePolyline(bad), isNull, reason: bad);
    }
  });

  test('часы сервера: неверные часы телефона не портят отсчёт', () {
    expect(parseHttpDate('Fri, 18 Dec 2026 14:30:00 GMT'), DateTime.utc(2026, 12, 18, 14, 30));
    expect(parseHttpDate('чепуха'), isNull);
    final c = ServerClock(), now = DateTime.now().toUtc();
    c.sync('Fri, 18 Dec 2020 14:30:00 GMT', now, now);
    expect(c.now().difference(DateTime.utc(2020, 12, 18, 14, 30)).inSeconds.abs(), lessThan(2));
  });

  test('токен из ссылки', () {
    expect(shareTokenFrom('https://tulpar.kg/track/tlp-89x4'), 'tlp-89x4');
    expect(shareTokenFrom('  Смотри: https://tulpar.kg/track/abc_1?x=1 '), 'abc_1');
    expect(shareTokenFrom('tlp-89x4'), 'tlp-89x4');
    expect(shareTokenFrom('https://example.com/'), isNull);
  });

  test('стиль карты: уникальные слои одного источника, подписи по языку, лицензия', () {
    final style = jsonDecode(jsonEncode(tulparMapStyle(source: 'https://map', lang: 'en'))) as Map;
    final layers = (style['layers'] as List).cast<Map<dynamic, dynamic>>();
    expect(layers.map((l) => l['id']).toSet().length, layers.length);
    expect(layers.skip(1).every((l) => l['source'] == 'map' && l['source-layer'] != null), isTrue);
    expect((style['sources'] as Map)['map'], {'type': 'vector', 'url': 'https://map/planet'});
    expect('$style', contains('name:en'));
    expect('${tulparMapStyle(source: 'https://map', lang: 'ky')}', isNot(contains('name:en')));
    for (final owner in ['OpenFreeMap', 'OpenMapTiles', 'OpenStreetMap']) {
      expect(kMapAttribution, contains(owner));
    }
  });

  test('тестовый маршрут идёт по улицам без прыжков через город', () {
    const osh = GeoPoint(42.87445, 74.57060), asanbay = GeoPoint(42.81842, 74.62891), dordoi = GeoPoint(42.9385, 74.6205);
    for (final (a, b) in const [(osh, asanbay), (asanbay, osh), (osh, dordoi), (asanbay, dordoi)]) {
      final leg = mockLeg(a, b);
      expect((leg.first, leg.last), (a, b));
      expect(pathLength(leg), lessThan(a.distanceTo(b) * 2));
      for (var i = 2; i < leg.length - 1; i++) {
        expect(leg[i].distanceTo(leg[i - 1]), lessThan(130));
      }
    }
  });
}
