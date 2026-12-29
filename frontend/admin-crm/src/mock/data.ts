/**
 * Данные тестового режима. Сотрудники, два пассажира и два водителя — из раздела 11 контракта.
 * Часть имён, машин, организаций и точек взята из макета. Остальное выдумано и ни на что не ссылается.
 */
import {
  DEFAULT_PREFIXES, type AccountStatus, type AuditLog, type CarClass, type ComplaintView, type DriverAdminDetail, type DriverVerification,
  type EntryPoint, type LedgerEntry, type Organization, type Settings, type StaffSummary, type TripStatus,
} from '../api/types';

export interface User { id: string; firstName: string; lastName: string; phone: string; status: AccountStatus; role: 'COMMUTER' | 'DRIVER' }
export type StaffRow = StaffSummary & { password: string };
export interface TripPatch { status: TripStatus; at: string; reason: string; staffId: string; staffRole: string }
export interface Db {
  seededAt: number;
  users: User[]; drivers: DriverAdminDetail[]; orgs: Organization[]; members: Record<string, string[]>; memberSince: Record<string, number>; entryPoints: EntryPoint[];
  complaints: ComplaintView[]; audit: AuditLog[]; settings: Settings; staff: StaffRow[]; tripPatches: Record<string, TripPatch>;
  refresh: Record<string, { staffId: string; family: string; used: boolean; exp: number }>; revoked: string[];
  fails: Record<string, { n: number; until: number }>; accessEpoch: number;
}

export function rng(seed: number) { // mulberry32: одинаковый seed даёт одинаковые данные
  let a = seed >>> 0;
  return () => { a = (a + 0x6d2b79f5) >>> 0; let t = a; t = Math.imul(t ^ (t >>> 15), t | 1); t ^= t + Math.imul(t ^ (t >>> 7), t | 61); return ((t ^ (t >>> 14)) >>> 0) / 4294967296; };
}
export const uid = (group: number, n: number) => { const g = String(group).repeat(8).slice(0, 8), h = g.slice(0, 4); return `${g}-${h}-4${h.slice(1)}-8${h.slice(1)}-${g}${String(n).padStart(4, '0')}`; };

export const TRIP = { active: uid(7, 9482), b2b: uid(7, 9479), searching: uid(7, 9490), arrived: uid(7, 9488), done: uid(7, 9471), cancelled: uid(7, 9464), women: uid(7, 9420) };

const PASSENGERS: [string, string, string][] = [
  ['Aibek', 'Turgunov', '+996700123456'], ['Aigul', 'Asanova', '+996700654321'], // контракт, раздел 11
  ['Bermet', 'Kydyrova', '+996700998441'], ['Erlan', 'Duishenov', '+996555102394'], ['Aizada', 'Sultanova', '+996555240890'],
  ['Timur', 'Ibraimov', '+996700112233'], ['Nurgul', 'Omurova', '+996772900111'], ['Meerim', 'Toktosunova', '+996990445210'], ['Daniyar', 'Abdyldaev', '+996550318902'], ['Kanat', 'Zhumabekov', '+996708119004'],
];
type D = [string, string, string, DriverVerification, string, string, number, string, string, CarClass, boolean, number, number, number];
const DRIVERS: D[] = [
  ['Azamat', 'Osmonov', '+996555987654', 'VERIFIED', 'Toyota', 'Camry', 2019, 'Silver', '01KG 317 KBA', 'COMFORT', false, 4.9, 312, 142000],  // контракт
  ['Bermet', 'Kadyrova', '+996555876543', 'VERIFIED', 'Hyundai', 'Sonata', 2020, 'White', '01KG 640 KLM', 'COMFORT', true, 4.9, 208, 64000], // контракт
  ['Azamat', 'Toktomushev', '+996555214890', 'PENDING_VERIFICATION', 'Honda', 'Fit', 2018, 'White', '01KG 482 ABC', 'COMFORT', false, 0, 0, 0],
  ['Dinara', 'Akmatova', '+996700882311', 'VERIFIED', 'Toyota', 'Prius', 2019, 'Silver', '01KG 719 BDA', 'COMFORT', true, 4.98, 540, 64000],
  ['Aibek', 'Sydykov', '+996772340112', 'VERIFIED', 'Mercedes-Benz', 'E-Class', 2020, 'Black', '01KG 009 VIP', 'BUSINESS', false, 4.87, 418, 285050],
  ['Cholpon', 'Kasymova', '+996990123456', 'PENDING_VERIFICATION', 'Kia', 'Morning', 2017, 'Pearl', '01KG 514 KGS', 'ECONOMY', false, 0, 0, 0],
  ['Nursultan', 'Bekov', '+996550778201', 'REJECTED', 'Hyundai', 'Sonata', 2012, 'Gray', '01KG 883 EFN', 'ECONOMY', false, 4.2, 24, 0],
  ['Ruslan', 'Alimov', '+996708661904', 'SUSPENDED', 'Toyota', 'Estima', 2016, 'White', '01KG 290 MNV', 'MINIVAN', false, 4.1, 205, 410000],
];
const FIRST = ['Bakyt', 'Eldar', 'Maksat', 'Gulnara', 'Ulan', 'Jyldyz', 'Almaz', 'Talant', 'Nargiza', 'Emil', 'Kubanych', 'Asel', 'Marat', 'Samat', 'Venera', 'Chyngyz', 'Ainura', 'Stalbek'];
const LAST = ['Isakov', 'Mamytov', 'Jumaliev', 'Orozova', 'Kerimov', 'Baatyrova', 'Sadykov', 'Usenov', 'Moldoeva', 'Akunov', 'Tashiev', 'Beishenova', 'Rysbekov', 'Kalykov', 'Niyazova', 'Dootaliev', 'Kulova', 'Mambetov'];
const CARS: [string, string, CarClass][] = [['Honda', 'Fit', 'ECONOMY'], ['Toyota', 'Camry', 'COMFORT'], ['Lexus', 'ES 300h', 'BUSINESS'], ['Honda', 'Stepwgn', 'MINIVAN'], ['Hyundai', 'Accent', 'ECONOMY']];

const EP: [number, string, string, string, number, number, string, string, string][] = [
  [1, 'Asanbay Residence, Gate 2', 'Асанбай Резиденция, 2-дарбаза', 'Asanbay Microdistrict, Bishkek', 42.81842, 74.62891, '#4521', 'Security barrier opens after code #4521.', '#4521 кодунан кийин шлагбаум ачылат.'],
  [2, 'Djal Microdistrict, Gate 4', 'Жал кичи району, 4-дарбаза', 'Akhunbaev St / Tynalieva, Bishkek', 42.8375, 74.5672, '#3308', 'Enter from South gate near pharmacy.', 'Дарыкананын жанындагы түштүк дарбазадан кириңиз.'],
  [3, 'Vefa Center, South Barrier', 'Vefa Борбору, Түштүк шлагбаум', 'Gorky St 27/1, Bishkek', 42.8571, 74.6098, '#7732', 'Dedicated B2B courier pickup bay.', 'B2B курьерлери үчүн өзүнчө орун.'],
  [4, 'Bishkek Park Mall, West', 'Бишкек Парк, Батыш кире бериш', 'Kievskaya St 148, Bishkek', 42.8752, 74.5903, '#1104', 'Drop-off lane behind main entrance.', 'Түшүрүү тилкеси башкы кире бериштин артында.'],
  [5, 'Ala-Too Square, North Drop', 'Ала-Тоо аянты, Түндүк чекит', 'Chuy Ave, Bishkek', 42.8763, 74.6037, '#2090', 'No stopping on Chuy Ave bus lane.', 'Чүй проспектисинин автобус тилкесинде токтобоңуз.'],
];
export const PLACES = [...EP.map((e) => ({ address: e[1], lat: e[4], lng: e[5], barrierCode: e[6] as string | null })),
  { address: '148 Chuy Ave', lat: 42.87592, lng: 74.60371, barrierCode: null }, { address: 'Osh Bazaar', lat: 42.8749, lng: 74.5699, barrierCode: null },
  { address: 'Manas Ave 40', lat: 42.8651, lng: 74.5868, barrierCode: null }, { address: 'Orto-Sai Market', lat: 42.8362, lng: 74.6141, barrierCode: null }, { address: 'Philharmonic Hall', lat: 42.8767, lng: 74.5871, barrierCode: null }];

/** Последние движения баланса. Их сумма равна балансу: минус — водитель должен Tulpar комиссию за наличные поездки. */
function ledger(i: number, debt: number, ago: (min: number) => string): { commissionBalanceMinorUnits: number; recentLedgerEntries: LedgerEntry[] } {
  const list: LedgerEntry[] = [], add = (n: number, type: string, amountMinorUnits: number, fare: number | null) =>
    list.push({ id: uid(4, i * 100 + n), tripId: fare === null ? null : uid(7, i * 100 + n), type, amountMinorUnits, commissionRatePercent: fare === null ? null : 3, tripFareMinorUnits: fare, createdAt: ago(n * 700 + i * 11) });
  if (debt) {
    let rest = -debt;
    for (const [n, fare] of [26000, 18500, 31000].entries()) { const fee = -Math.round(fare * 0.03); add(n + 1, 'CASH_COMMISSION_DEBIT', fee, fare); rest -= fee; }
    if (i % 3 === 0) { const fare = 24000, credit = fare - fare * 0.03; add(4, 'QR_TRIP_CREDIT', credit, fare); rest -= credit; }
    if (rest) add(5, 'MANUAL_ADJUSTMENT', rest, null);
  }
  return { commissionBalanceMinorUnits: -debt || 0, recentLedgerEntries: list };
}

export function seed(now: number): Db {
  const ago = (min: number) => new Date(now - min * 60_000).toISOString();
  const r = rng(20261218);
  const users: User[] = PASSENGERS.map(([firstName, lastName, phone], i) => ({ id: uid(1, 101 + i), firstName, lastName, phone, status: 'ACTIVE', role: 'COMMUTER' }));
  const rows: D[] = [...DRIVERS, ...FIRST.map((f, i): D => {
    const c = CARS[i % CARS.length]!, st: DriverVerification = i === 17 ? 'UNSUBMITTED' : i % 6 === 5 ? 'PENDING_VERIFICATION' : 'VERIFIED', old = st === 'VERIFIED';
    return [f, LAST[i]!, `+99670${String(3000000 + i * 137711).slice(0, 7)}`, st, c[0], c[1], 2013 + (i % 9), i % 2 ? 'White' : 'Black', `01KG ${120 + i * 41} ${'ABDEKMT'[i % 7]}${'KLMN'[i % 4]}A`, c[2], false, old ? +(4.3 + r() * 0.69).toFixed(2) : 0, old ? 40 + Math.floor(r() * 500) : 0, old ? Math.floor(r() * 3000) * 100 : 0];
  })];
  const drivers = rows.map(([firstName, lastName, phone, verificationStatus, make, model, year, color, plateNumber, carClass, womenVerified, ratingAverage, ratingCount, bal], i): DriverAdminDetail => {
    const id = uid(2, 201 + i), ok = verificationStatus === 'VERIFIED', none = verificationStatus === 'UNSUBMITTED';
    users.push({ id, firstName, lastName, phone, status: 'ACTIVE', role: 'DRIVER' });
    return {
      driverId: id, firstName, lastName, phone, verificationStatus, womenVerified, online: ok && (i < 2 || i % 3 !== 0), licenseNumber: none ? null : `KG${String(1048200 + i * 317)}`,
      ratingAverage: ratingCount ? ratingAverage : null, ratingCount, createdAt: ago((26 - i) * 9 * 1440 + 300),
      rejectionReason: verificationStatus === 'REJECTED' ? 'Vehicle photo does not match the plate number.' : verificationStatus === 'SUSPENDED' ? 'Repeated complaints from passengers.' : null,
      ...ledger(i, bal, ago), currency: 'KGS', vehicle: none ? null : { id: uid(5, 501 + i), make, model, year, color, plateNumber, carClass, approved: ok },
    };
  });
  const org = (n: number, name: string, taxId: string | null, billingEmail: string, contactPhone: string | null, days: number, active = true): Organization => ({ id: uid(3, 300 + n), name, taxId, billingEmail, contactPhone, active, createdAt: ago(days * 1440) });
  const orgs = [org(1, 'KyrgyzTech LLC', '01204202610011', 'billing@kyrgyztech.example', '+996312900100', 210), org(2, 'Asanbay Pharma Group', '02911202410245', 'accounts@asanbaypharma.example', null, 160), org(3, 'Ala-Too Logistics KG', null, 'finance@alatoo.example', '+996555700300', 95)];
  const u = (i: number) => users[i]!.id;
  const complaint = (n: number, tripId: string, from: string, against: string, category: string, status: ComplaintView['status'], min: number, description: string, note: string | null = null): ComplaintView =>
    ({ id: uid(8, 300 + n), tripId, reporterId: from, reportedUserId: against, category, description, status, resolutionNote: note, resolvedByStaffId: status === 'OPEN' ? null : uid(9, 2), createdAt: ago(min), updatedAt: ago(status === 'OPEN' ? min : min / 2) });
  const staff: StaffRow[] = [
    { id: uid(9, 1), email: 'admin@tulpar.kg', fullName: 'Aibek Nurlanov', role: 'ADMIN', status: 'ACTIVE', createdAt: ago(300000), password: 'TulparDev123!' },
    { id: uid(9, 2), email: 'ops@tulpar.kg', fullName: 'Dinara Asanova', role: 'MANAGER', status: 'ACTIVE', createdAt: ago(210000), password: 'TulparDev123!' },
    { id: uid(9, 3), email: 'nursultan@tulpar.kg', fullName: 'Nursultan Omorov', role: 'MANAGER', status: 'SUSPENDED', createdAt: ago(90000), password: 'TulparDev123!' },
  ];
  const audit: AuditLog[] = [];
  const log = (n: number, who: StaffRow, action: string, targetType: string, targetId: string | null, min: number, reason: string | null, metadata: object | null) =>
    audit.push({ id: uid(6, n), staffId: who.id, action, targetType, targetId, reason, metadata: metadata && JSON.stringify(metadata), requestId: uid(4, n), createdAt: ago(min) });
  log(8821, staff[0]!, 'FORCE_CANCEL_TRIP', 'TRIP', uid(7, 9410), 340, 'Passenger medical emergency reported via support hotline.', null);
  log(8819, staff[1]!, 'VERIFY_DRIVER', 'DRIVER', drivers[3]!.driverId, 434, 'Vehicle inspection passed. WOMEN flag verified.', null);
  log(8815, staff[0]!, 'UPDATE_SYSTEM_SETTINGS', 'SYSTEM_SETTING', null, 769, 'Updated system settings', null);
  for (let i = 0; i < 24; i++) { const d = drivers[8 + (i % 18)]!; log(8800 - i, staff[i % 2]!, i % 3 ? 'VERIFY_DRIVER' : 'SET_WOMEN_VERIFIED', 'DRIVER', d.driverId, 1500 + i * 610, i % 3 ? null : 'Documents checked at the office.', i % 3 ? null : { womenVerified: false }); }
  return {
    seededAt: now, users, drivers, orgs, members: { [orgs[0]!.id]: [u(0), u(1), u(4), u(5), u(6)], [orgs[1]!.id]: [u(7), u(8)], [orgs[2]!.id]: [u(9)] },
    memberSince: {}, entryPoints: EP.map(([n, nameEn, nameKy, address, lat, lng, barrierCode, driverInstructionsEn, driverInstructionsKy], i) => ({ id: `55555555-5555-4555-8555-55555555550${n}`, nameEn, nameKy, address, lat, lng, barrierCode, driverInstructionsEn, driverInstructionsKy, createdAt: ago((120 + i * 7) * 1440) })),
    complaints: [
      complaint(1, TRIP.cancelled, u(3), drivers[6]!.driverId, 'ROUTE', 'OPEN', 180, 'Driver drove past the Chuy Ave pickup pin and asked to walk 300 m.'),
      complaint(2, TRIP.women, u(2), drivers[7]!.driverId, 'SAFETY', 'IN_REVIEW', 1900, 'Driver was speeding and did not react to my requests to slow down.'),
      complaint(3, TRIP.done, u(2), drivers[3]!.driverId, 'VEHICLE', 'RESOLVED', 2600, 'Interior smelled of smoke.', 'Driver warned, vehicle cleaned.'),
      complaint(4, TRIP.b2b, drivers[4]!.driverId, u(4), 'BEHAVIOR', 'OPEN', 15, 'Passenger refuses to fasten the seat belt.'),
    ],
    audit, staff, settings: { commissionRatePercent: 3, dispatchOfferTimeoutSeconds: 20, quoteTtlSeconds: 300, allowedKgPhonePrefixes: DEFAULT_PREFIXES },
    tripPatches: {}, refresh: {}, revoked: [], fails: {}, accessEpoch: 0,
  };
}
