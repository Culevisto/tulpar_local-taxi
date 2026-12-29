import type { CarClass, LatLng, TripDriver, UserDto } from '../api/types';

type L10n = { en: string; ky: string };
export interface MockEntryPoint extends LatLng { id: string; name: L10n; address: L10n; barrierCode: string; instructions: L10n }
export interface MockPlace extends LatLng { id: string; title: L10n; subtitle: L10n; keywords: string }

const ep = (n: number, en: string, ky: string, aEn: string, aKy: string, code: string, iEn: string, iKy: string, lat: number, lng: number): MockEntryPoint =>
  ({ id: `55555555-5555-4555-8555-5555555555${String(n).padStart(2, '0')}`, name: { en, ky }, address: { en: aEn, ky: aKy }, barrierCode: code, instructions: { en: iEn, ky: iKy }, lat, lng });

/** Названия и коды шлагбаумов — из макета, координаты Асанбая — из контракта, остальные сверены с OpenStreetMap. */
export const ENTRY_POINTS: MockEntryPoint[] = [
  ep(1, 'Asanbay Residence, Gate 2', 'Асанбай Резиденциясы, 2-дарбаза', 'Asanbay microdistrict', 'Асанбай кичи району', '#4521', 'Drive up to the second barrier.', 'Экинчи шлагбаумга чейин келиңиз.', 42.81842, 74.62891),
  ep(2, 'Bishkek Park Mall, West Entrance', 'Бишкек Парк, батыш кире бериш', '148 Kievskaya St', 'Киев көчөсү, 148', '#1104', 'Stop at the west entrance.', 'Батыш кире бериште токтоңуз.', 42.87460, 74.58960),
  ep(3, 'Ala-Too Square, North Drop', 'Ала-Тоо аянты, түндүк тарап', 'Chuy Ave', 'Чүй проспектиси', '#2090', 'Drop-off on the north side only.', 'Түндүк тараптан гана түшүрүңүз.', 42.87665, 74.60372),
  ep(4, 'VEFA Center, South Barrier', 'VEFA борбору, түштүк шлагбаум', 'Gorky St', 'Горький көчөсү', '#7732', 'Use the south barrier.', 'Түштүк шлагбаум аркылуу кириңиз.', 42.85720, 74.60985),
];

const pl = (n: number, en: string, ky: string, sEn: string, sKy: string, keywords: string, lat: number, lng: number): MockPlace =>
  ({ id: `place-${n}`, title: { en, ky }, subtitle: { en: sEn, ky: sKy }, keywords, lat, lng });
export const PLACES: MockPlace[] = [
  pl(1, 'Asanbay Residence', 'Асанбай Резиденциясы', 'Asanbay microdistrict, Bishkek', 'Асанбай кичи району, Бишкек', 'асанбай', 42.8186, 74.6286),
  pl(2, 'Bishkek Park Mall', 'Бишкек Парк', '148 Kievskaya St, Bishkek', 'Киев көчөсү, 148, Бишкек', 'бишкек парк', 42.87457, 74.59041),
  pl(3, 'Ala-Too Square', 'Ала-Тоо аянты', 'Chuy Ave, Bishkek', 'Чүй проспектиси, Бишкек', 'ала-тоо алатоо площадь', 42.8765, 74.6037),
  pl(4, 'VEFA Center', 'VEFA борбору', 'Gorky St, Bishkek', 'Горький көчөсү, Бишкек', 'вефа', 42.85752, 74.60992),
  pl(5, '148 Chuy Ave', 'Чүй проспектиси, 148', 'Bishkek', 'Бишкек', 'чуй чүй', 42.87592, 74.60371),
  pl(6, 'Osh Bazaar', 'Ош базары', 'Beyshenalieva St, Bishkek', 'Бейшеналиева көчөсү, Бишкек', 'ошский рынок ош', 42.87515, 74.56982),
  pl(7, 'Dordoi Bazaar', 'Дордой базары', 'North Bishkek', 'Бишкектин түндүгү', 'дордой рынок', 42.93856, 74.62049),
  pl(8, 'Bishkek Railway Station', 'Бишкек темир жол вокзалы', 'Erkindik Blvd, Bishkek', 'Эркиндик бульвары, Бишкек', 'вокзал жд темир', 42.86383, 74.60570),
  pl(9, 'Philharmonic Hall', 'Филармония', 'Chuy Ave, Bishkek', 'Чүй проспектиси, Бишкек', 'филармония', 42.87831, 74.58758),
  pl(10, 'Victory Square', 'Жеңиш аянты', 'Frunze St, Bishkek', 'Фрунзе көчөсү, Бишкек', 'площадь победы жеңиш', 42.87926, 74.61619),
  pl(11, 'TSUM Aichurek', 'ЦУМ Айчүрөк', 'Chuy Ave, Bishkek', 'Чүй проспектиси, Бишкек', 'цум', 42.87620, 74.61450),
  pl(12, 'Asia Mall', 'Asia Mall', 'Mira Ave, Bishkek', 'Мир проспектиси, Бишкек', 'азия молл', 42.85572, 74.58499),
  pl(13, 'Djal microdistrict', 'Жал кичи району', 'South-west Bishkek', 'Бишкектин түштүк-батышы', 'джал жал', 42.83914, 74.56589),
  pl(14, 'Orto-Sai Market', 'Орто-Сай базары', 'South Bishkek', 'Бишкектин түштүгү', 'орто-сай ортосай рынок', 42.83623, 74.61691),
  pl(15, 'AUCA', 'АУЦА', 'Aaly Tokombaev St, Bishkek', 'Аалы Токомбаев көчөсү, Бишкек', 'ауца аука университет', 42.81169, 74.62709),
  pl(16, 'Manas International Airport', 'Манас эл аралык аэропорту', 'Outside the Bishkek service area', 'Бишкек тейлөө аймагынан тышкары', 'манас аэропорт', 43.0613, 74.4776),
];

const ORG = { id: '33333333-3333-4333-8333-333333333301', name: 'KyrgyzTech LLC' };
/** Пользователи из раздела 11 контракта. */
export const SEED_USERS: UserDto[] = [
  { id: '11111111-1111-4111-8111-111111111101', phone: '+996700123456', role: 'COMMUTER', firstName: 'Aibek', lastName: 'Turgunov', gender: 'MALE', womenOptionEligible: false, status: 'ACTIVE', ratingAverage: 4.8, ratingCount: 26, organization: ORG },
  { id: '11111111-1111-4111-8111-111111111102', phone: '+996700654321', role: 'COMMUTER', firstName: 'Aigul', lastName: 'Asanova', gender: 'FEMALE', womenOptionEligible: true, status: 'ACTIVE', ratingAverage: 4.9, ratingCount: 41, organization: ORG },
  { id: '22222222-2222-4222-8222-222222222201', phone: '+996555987654', role: 'DRIVER', firstName: 'Azamat', lastName: 'Osmonov', gender: 'MALE', womenOptionEligible: false, status: 'ACTIVE', ratingAverage: 4.9, ratingCount: 312, organization: null },
  { id: '22222222-2222-4222-8222-222222222202', phone: '+996555876543', role: 'DRIVER', firstName: 'Bermet', lastName: 'Kadyrova', gender: 'FEMALE', womenOptionEligible: true, status: 'ACTIVE', ratingAverage: 4.9, ratingCount: 208, organization: null },
];

const CARS: Record<CarClass, { make: string; model: string; color: string; plateNumber: string }> = {
  ECONOMY: { make: 'Honda', model: 'Fit', color: 'White', plateNumber: '01KG 482 ABC' },
  COMFORT: { make: 'Toyota', model: 'Camry', color: 'Silver', plateNumber: '01KG 317 KBA' },
  BUSINESS: { make: 'Lexus', model: 'ES 300h', color: 'Black', plateNumber: '01KG 009 VIP' },
  MINIVAN: { make: 'Honda', model: 'Stepwgn', color: 'White', plateNumber: '01KG 719 KGT' },
};
export function driverFor(carClass: CarClass, womenOnly: boolean): TripDriver {
  const d = SEED_USERS.find((u) => u.role === 'DRIVER' && (u.gender === 'FEMALE') === womenOnly)!;
  return { id: d.id, firstName: d.firstName, ratingAverage: d.ratingAverage, womenVerified: womenOnly, phone: d.phone, currentLocation: null, vehicle: { ...CARS[carClass], carClass } };
}

/** 53 кода из раздела 9.8. Бэкенд подтвердил: «52» в тексте контракта — опечатка. */
export const PREFIXES = ('220 221 222 223 224 225 226 227 500 501 502 503 504 505 507 508 509 550 551 552 553 554 555 556 557 558 559 '
  + '700 701 702 703 704 705 706 707 708 709 755 770 771 772 773 774 775 776 777 778 779 990 995 997 998 999').split(' ');
