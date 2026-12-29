import '../core/models/json.dart';
import '../core/util/geo.dart';

typedef L10nText = ({String en, String ky});

extension PickLang on L10nText {
  String of(String lang) => lang == 'ky' ? ky : en;
}

class MockEntryPoint {
  const MockEntryPoint(this.id, this.name, this.address, this.code, this.hint, this.point);
  final String id, code;
  final L10nText name, address, hint;
  final GeoPoint point;
}

class MockPlace {
  const MockPlace(this.id, this.title, this.subtitle, this.keywords, this.point);
  final String id, keywords;
  final L10nText title, subtitle;
  final GeoPoint point;
}

/// Названия и коды шлагбаумов из макета, координаты Асанбая из контракта, остальные координаты примерные.
const kEntryPoints = [
  MockEntryPoint(
    '55555555-5555-4555-8555-555555555501',
    (en: 'Asanbay Residence, Gate 2', ky: 'Асанбай Резиденциясы, 2-дарбаза'),
    (en: 'Asanbay microdistrict', ky: 'Асанбай кичи району'),
    '#4521',
    (en: 'Drive up to the second barrier.', ky: 'Экинчи шлагбаумга чейин келиңиз.'),
    GeoPoint(42.81842, 74.62891),
  ),
  MockEntryPoint(
    '55555555-5555-4555-8555-555555555502',
    (en: 'Osh Bazaar, East', ky: 'Ош базары, чыгыш тарап'),
    (en: 'Beyshenalieva St', ky: 'Бейшеналиева көчөсү'),
    '#1104',
    (en: 'Stop at the east entrance.', ky: 'Чыгыш кире бериште токтоңуз.'),
    GeoPoint(42.87445, 74.57060),
  ),
  MockEntryPoint(
    '55555555-5555-4555-8555-555555555503',
    (en: 'Ala-Too Square, North', ky: 'Ала-Тоо аянты, түндүк тарап'),
    (en: 'Chuy Ave', ky: 'Чүй проспектиси'),
    '#2090',
    (en: 'Drop-off on the north side only.', ky: 'Түндүк тараптан гана түшүрүңүз.'),
    GeoPoint(42.87690, 74.60370),
  ),
  MockEntryPoint(
    '55555555-5555-4555-8555-555555555504',
    (en: 'VEFA Center, South Barrier', ky: 'VEFA борбору, түштүк шлагбаум'),
    (en: 'Gorky St', ky: 'Горький көчөсү'),
    '#7732',
    (en: 'Use the south barrier.', ky: 'Түштүк шлагбаум аркылуу кириңиз.'),
    GeoPoint(42.85705, 74.60960),
  ),
];

const _city = (en: 'Bishkek', ky: 'Бишкек');
const kPlaces = [
  MockPlace(
    'place-1',
    (en: 'Asanbay Residence', ky: 'Асанбай Резиденциясы'),
    (en: 'Asanbay microdistrict, Bishkek', ky: 'Асанбай кичи району, Бишкек'),
    'асанбай',
    GeoPoint(42.8186, 74.6286),
  ),
  MockPlace(
    'place-2',
    (en: 'Bishkek Park Mall', ky: 'Бишкек Парк'),
    (en: '148 Kievskaya St, Bishkek', ky: 'Киев көчөсү, 148, Бишкек'),
    'бишкек парк',
    GeoPoint(42.8751, 74.5907),
  ),
  MockPlace(
    'place-3',
    (en: 'Ala-Too Square', ky: 'Ала-Тоо аянты'),
    (en: 'Chuy Ave, Bishkek', ky: 'Чүй проспектиси, Бишкек'),
    'ала-тоо алатоо площадь',
    GeoPoint(42.8765, 74.6037),
  ),
  MockPlace('place-4', (en: 'VEFA Center', ky: 'VEFA борбору'), (en: 'Gorky St, Bishkek', ky: 'Горький көчөсү, Бишкек'), 'вефа', GeoPoint(42.8573, 74.6098)),
  MockPlace('place-5', (en: '148 Chuy Ave', ky: 'Чүй проспектиси, 148'), _city, 'чуй чүй', GeoPoint(42.87592, 74.60371)),
  MockPlace(
    'place-6',
    (en: 'Osh Bazaar', ky: 'Ош базары'),
    (en: 'Beyshenalieva St, Bishkek', ky: 'Бейшеналиева көчөсү, Бишкек'),
    'ошский рынок ош',
    GeoPoint(42.8744, 74.5698),
  ),
  MockPlace('place-7', (en: 'Dordoi Bazaar', ky: 'Дордой базары'), (en: 'North Bishkek', ky: 'Бишкектин түндүгү'), 'дордой рынок', GeoPoint(42.9385, 74.6205)),
  MockPlace(
    'place-8',
    (en: 'Bishkek Railway Station', ky: 'Бишкек темир жол вокзалы'),
    (en: 'Erkindik Blvd, Bishkek', ky: 'Эркиндик бульвары, Бишкек'),
    'вокзал жд темир',
    GeoPoint(42.8642, 74.6058),
  ),
  MockPlace(
    'place-9',
    (en: 'Philharmonic Hall', ky: 'Филармония'),
    (en: 'Chuy Ave, Bishkek', ky: 'Чүй проспектиси, Бишкек'),
    'филармония',
    GeoPoint(42.8778, 74.5868),
  ),
  MockPlace(
    'place-10',
    (en: 'Victory Square', ky: 'Жеңиш аянты'),
    (en: 'Frunze St, Bishkek', ky: 'Фрунзе көчөсү, Бишкек'),
    'площадь победы жеңиш',
    GeoPoint(42.8788, 74.6170),
  ),
  MockPlace('place-11', (en: 'TSUM Aichurek', ky: 'ЦУМ Айчүрөк'), (en: 'Chuy Ave, Bishkek', ky: 'Чүй проспектиси, Бишкек'), 'цум', GeoPoint(42.8757, 74.6135)),
  MockPlace('place-12', (en: 'Asia Mall', ky: 'Asia Mall'), (en: 'Mira Ave, Bishkek', ky: 'Мир проспектиси, Бишкек'), 'азия молл', GeoPoint(42.8556, 74.5862)),
  MockPlace(
    'place-13',
    (en: 'Djal microdistrict', ky: 'Жал кичи району'),
    (en: 'South-west Bishkek', ky: 'Бишкектин түштүк-батышы'),
    'джал жал',
    GeoPoint(42.8255, 74.5690),
  ),
  MockPlace(
    'place-14',
    (en: 'Orto-Sai Market', ky: 'Орто-Сай базары'),
    (en: 'South Bishkek', ky: 'Бишкектин түштүгү'),
    'орто-сай ортосай рынок',
    GeoPoint(42.8362, 74.6150),
  ),
  MockPlace(
    'place-15',
    (en: 'AUCA', ky: 'АУЦА'),
    (en: 'Aaly Tokombaev St, Bishkek', ky: 'Аалы Токомбаев көчөсү, Бишкек'),
    'ауца аука университет',
    GeoPoint(42.8108, 74.6272),
  ),
  MockPlace(
    'place-16',
    (en: 'Manas International Airport', ky: 'Манас эл аралык аэропорту'),
    (en: 'Outside the Bishkek service area', ky: 'Бишкек тейлөө аймагынан тышкары'),
    'манас аэропорт',
    GeoPoint(43.0613, 74.4776),
  ),
];

const kDemoOrganization = {'id': '33333333-3333-4333-8333-333333333301', 'name': 'KyrgyzTech LLC'};

/// Аккаунты из раздела 11 контракта.
List<Json> seedUsers() {
  Json user(String id, String phone, String role, String first, String last, String gender, double rating, int count) => {
    'id': id,
    'phone': phone,
    'role': role,
    'firstName': first,
    'lastName': last,
    'gender': gender,
    'womenOptionEligible': role == 'COMMUTER' && gender == 'FEMALE',
    'status': 'ACTIVE',
    'ratingAverage': rating,
    'ratingCount': count,
    'organization': role == 'COMMUTER' ? kDemoOrganization : null,
  };
  return [
    user('11111111-1111-4111-8111-111111111101', '+996700123456', 'COMMUTER', 'Aibek', 'Turgunov', 'MALE', 4.8, 26),
    user('11111111-1111-4111-8111-111111111102', '+996700654321', 'COMMUTER', 'Aigul', 'Asanova', 'FEMALE', 4.9, 41),
    user('22222222-2222-4222-8222-222222222201', '+996555987654', 'DRIVER', 'Azamat', 'Osmonov', 'MALE', 4.9, 312),
    user('22222222-2222-4222-8222-222222222202', '+996555876543', 'DRIVER', 'Bermet', 'Kadyrova', 'FEMALE', 4.9, 208),
  ];
}

Json seedDriver(String userId, {required bool women}) => {
  'driverId': userId,
  'verificationStatus': 'VERIFIED',
  'rejectionReason': null,
  'online': true,
  'womenVerified': women,
  'licenseNumber': women ? 'KG-0517730' : 'KG-0492811',
  'commissionBalanceMinorUnits': 0,
  'vehicle': {
    'id': women ? '44444444-4444-4444-8444-444444444402' : '44444444-4444-4444-8444-444444444401',
    'make': women ? 'Toyota' : 'Honda',
    'model': women ? 'Camry' : 'Fit',
    'year': women ? 2019 : 2015,
    'color': women ? 'Silver' : 'White',
    'plateNumber': women ? '01KG 317 KBA' : '01KG 482 ABC',
    'carClass': 'COMFORT',
    'approved': true,
  },
  'location': {'lat': 42.8746, 'lng': 74.5980},
};

const _cars = {
  'ECONOMY': ('Honda', 'Fit', 'White', '01KG 482 ABC'),
  'COMFORT': ('Toyota', 'Camry', 'Silver', '01KG 317 KBA'),
  'BUSINESS': ('Lexus', 'ES 300h', 'Black', '01KG 009 VIP'),
  'MINIVAN': ('Honda', 'Stepwgn', 'White', '01KG 719 KGT'),
};

Json simulatedDriver(String carClass, bool women) {
  final (make, model, color, plate) = _cars[carClass]!;
  return {
    'id': women ? '22222222-2222-4222-8222-222222222202' : '22222222-2222-4222-8222-222222222201',
    'womenVerified': women,
    'firstName': women ? 'Bermet' : 'Azamat',
    'ratingAverage': 4.9,
    'phone': women ? '+996555876543' : '+996555987654',
    'vehicle': {'make': make, 'model': model, 'color': color, 'plateNumber': plate, 'carClass': carClass},
  };
}

Json simulatedCommuter(bool women) => {
  'id': women ? '11111111-1111-4111-8111-111111111102' : '11111111-1111-4111-8111-111111111101',
  'firstName': women ? 'Aigul' : 'Aibek',
  'ratingAverage': women ? 4.9 : 4.8,
  'phone': women ? '+996700654321' : '+996700123456',
};

/// Коды из раздела 9.8 (53 кода, подтверждено командой бэкенда).
final kPhonePrefixes =
    ('220 221 222 223 224 225 226 227 500 501 502 503 504 505 507 508 509 550 551 552 553 554 555 556 557 558 559 '
            '700 701 702 703 704 705 706 707 708 709 755 770 771 772 773 774 775 776 777 778 779 990 995 997 998 999')
        .split(' ');
