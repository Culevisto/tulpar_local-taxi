/**
 * Тестовый сервер: отвечает на те же адреса, что и настоящий, и по тем же правилам контракта.
 * Работает прямо в браузере, данные лежат в localStorage. Ход поездки зависит только от времени,
 * поэтому перезагрузка страницы и вторая вкладка видят одно и то же состояние.
 */
import {
  CAR_CLASSES, isTerminal, LIMITS, type CarClass, type ClassQuote, type ErrorCode, type FareBreakdown, type FieldError, type LatLng,
  type Locale, type OrderType, type PaymentMethod, type PaymentStatus, type QuoteStop, type StopStatus, type TrackDto,
  type TripDriver, type TripDto, type TripStatus, type TripStop, type TripSummaryDto, type TripTimestamps, type UserDto,
} from '../api/types';
import { distanceMeters, encodePolyline, inServiceArea, normalizePhone, pathLength, storage, uuid } from '../lib/util';
import { driverFor, ENTRY_POINTS, PLACES, PREFIXES, SEED_USERS } from './data';
import { nearestRoad, roadPath } from './routing';

type Outcome = 'NORMAL' | 'NO_DRIVER' | 'DRIVER_CANCELS';
interface MockTrip {
  id: string; userId: string; status: TripStatus; orderType: OrderType; carClass: CarClass; womenOnly: boolean;
  organization: UserDto['organization']; stops: TripStop[]; /** Сколько метров от начала до каждой остановки. */ marks: number[]; route: LatLng[]; approach: LatLng[]; planned: number; covered: number; eta: number | null;
  total: number; paymentMethod: PaymentMethod; paymentId: string; paymentStatus: PaymentStatus;
  timestamps: TripTimestamps; driver: TripDriver | null; loc: (LatLng & { heading: number }) | null; speedKmh: number;
  outcome: Outcome; elapsed: number; wall: number; qrExpiresAt: number;
  share: { token: string; url: string; expiresAt: string; active: boolean } | null; /** Отозванные ссылки: по ним сервер отвечает 410. */ oldTokens: string[]; rated: boolean;
}
interface StoredQuote { id: string; userId: string; expiresAt: number; carClass: CarClass; orderType: OrderType; womenOnly: boolean; stops: QuoteStop[]; route: LatLng[]; marks: number[]; planned: number; total: number }
interface Db {
  users: UserDto[]; otp: Record<string, { expiresAt: number; attempts: number; sent: number[] }>;
  access: Record<string, { userId: string; expiresAt: number }>;
  refresh: Record<string, { userId: string; family: string; used: boolean; expiresAt: number }>;
  quotes: Record<string, StoredQuote>; trips: MockTrip[]; idem: Record<string, { hash: string; status: number; body: unknown }>;
  settings: MockSettings;
}
export interface MockSettings {
  nextTrip: Outcome; speed: 1 | 4; quoteTtlSeconds: 300 | 15; nextError: ErrorCode | null; offline: boolean;
}

const KEY = 'tulpar.mock.v2';
const PAGE_DEFAULT = 20;
const iso = (ms: number) => new Date(ms).toISOString().replace(/\.\d{3}Z$/, 'Z');

let shareUrlFor = (token: string) => `https://tulpar.kg/track/${token}`;
export const setShareUrlBuilder = (f: (token: string) => string) => { shareUrlFor = f; };
let renderTile: (z: number, x: number, y: number) => Promise<Blob | null> = async () => null;
export const setTileRenderer = (f: typeof renderTile) => { renderTile = f; };

// ------------------------------------------------------------------ база
function seed(): Db {
  return {
    users: structuredClone(SEED_USERS), otp: {}, access: {}, refresh: {}, quotes: {}, idem: {},
    trips: SEED_USERS.filter((u) => u.role === 'COMMUTER').flatMap(seedTrips),
    settings: { nextTrip: 'NORMAL', speed: 1, quoteTtlSeconds: 300, nextError: null, offline: false },
  };
}
function load(): Db {
  const raw = storage.get(KEY);
  if (raw) { try { return JSON.parse(raw) as Db; } catch { /* испорченные данные: начинаем заново */ } }
  const db = seed(); save(db); return db;
}
const save = (db: Db) => storage.set(KEY, JSON.stringify(db));
export const getSettings = () => load().settings;
export function updateSettings(p: Partial<MockSettings>) { const db = load(); advance(db); Object.assign(db.settings, p); save(db); }
export function expireAccessTokens() { const db = load(); for (const a of Object.values(db.access)) a.expiresAt = 0; save(db); }
export const resetMock = () => storage.remove(KEY);

function seedTrips(user: UserDto): MockTrip[] {
  const at = (s: string) => Date.parse(s);
  const e = (i: number) => ENTRY_POINTS[i]!; const p = (i: number) => PLACES[i]!;
  type Row = [string, TripStatus, CarClass, (LatLng & { name: string; ep?: string })[], number, number];
  const E = (i: number) => ({ lat: e(i).lat, lng: e(i).lng, name: e(i).name.en, ep: e(i).id });
  const P = (i: number) => ({ lat: p(i).lat, lng: p(i).lng, name: p(i).title.en });
  const rows: Row[] = [
    ['2026-12-18T12:42:00Z', 'COMPLETED', 'COMFORT', [E(1), E(0)], 21000, 3000],
    ['2026-12-17T08:15:00Z', 'COMPLETED', 'MINIVAN', [E(2), E(3), P(12), E(0)], 58000, 6000],
    ['2026-12-15T03:20:00Z', 'CANCELLED', 'ECONOMY', [P(13), P(4)], 21000, 3000],
    ['2026-12-12T15:05:00Z', 'COMPLETED', 'BUSINESS', [P(8), E(0)], 49000, 5000],
    ['2026-12-10T05:30:00Z', 'NO_DRIVER_FOUND', 'ECONOMY', [P(6), P(5)], 26000, 2500],
  ];
  for (let i = 0; i < 9; i++) {
    rows.push([iso(at('2026-12-08T09:00:00Z') - i * 86400_000 * 2), i % 4 === 3 ? 'CANCELLED' : 'COMPLETED', CAR_CLASSES[i % 3]!, [P((i * 3) % 15), P((i * 5 + 4) % 15)], 17000 + i * 1550, 1500 + i * 250]);
  }
  return rows.map(([when, status, carClass, pts, base, traffic]) => {
    const b2b = pts.length > 2;
    const done = status === 'COMPLETED';
    const { route, marks, planned } = buildRoute(pts);
    return {
      id: uuid(), userId: user.id, status, orderType: b2b ? 'B2B_BATCH' : 'SINGLE', carClass, womenOnly: false, organization: b2b ? user.organization : null, marks,
      stops: pts.map((s, i) => tripStop({ sequence: i, type: i === 0 ? 'PICKUP' : i === pts.length - 1 ? 'DROPOFF' : 'WAYPOINT_DROPOFF', lat: s.lat, lng: s.lng, address: s.name, entryPointId: s.ep ?? null }, done ? 'COMPLETED' : 'PENDING')),
      route, approach: [], planned, covered: done ? planned : 0, eta: null, total: base + traffic,
      paymentMethod: b2b ? 'ORGANIZATION_INVOICE' : 'CASH', paymentId: uuid(), paymentStatus: done ? 'PAID' : 'PENDING',
      timestamps: {
        createdAt: when, assignedAt: status === 'NO_DRIVER_FOUND' ? null : iso(at(when) + 60_000), arrivedAt: done ? iso(at(when) + 5 * 60_000) : null, startedAt: done ? iso(at(when) + 6 * 60_000) : null,
        completedAt: done ? iso(at(when) + 24 * 60_000) : null, cancelledAt: status === 'CANCELLED' ? iso(at(when) + 3 * 60_000) : null,
      },
      driver: status === 'NO_DRIVER_FOUND' ? null : driverFor(carClass, false),
      loc: null, speedKmh: 0, outcome: 'NORMAL', elapsed: 0, wall: 0, qrExpiresAt: 0, share: null, oldTokens: [], rated: done && at(when) < at('2026-12-13T00:00:00Z'),
    } satisfies MockTrip;
  });
}

function tripStop(s: QuoteStop, status: StopStatus): TripStop {
  const e = ENTRY_POINTS.find((x) => x.id === s.entryPointId);
  return { id: uuid(), sequence: s.sequence, type: s.type, status, lat: s.lat, lng: s.lng, address: s.address, barrierCode: e?.barrierCode ?? null, driverInstructions: e?.instructions.en ?? null, contactNote: null };
}

// ------------------------------------------------------------------ маршрут и цена
function buildRoute(stops: LatLng[]) {
  const route: LatLng[] = [stops[0]!], marks = [0];
  for (let i = 1; i < stops.length; i++) {
    route.push(...roadPath(stops[i - 1]!, stops[i]!).slice(1));
    marks.push(pathLength(route));
  }
  return { route, marks, planned: Math.round(pathLength(route)) };
}
/** Машина едет к пассажиру примерно с двух километров. */
const approachTo = (p: LatLng) => roadPath({ lat: p.lat + 0.011, lng: p.lng - 0.016 }, p).slice(1);
function pointAt(path: LatLng[], fraction: number): LatLng & { heading: number } {
  let left = pathLength(path) * Math.min(1, Math.max(0, fraction));
  for (let i = 1; i < path.length; i++) {
    const a = path[i - 1]!, b = path[i]!, d = distanceMeters(a, b);
    if (left <= d || i === path.length - 1) {
      const k = d ? Math.min(1, left / d) : 0;
      const heading = (Math.atan2((b.lng - a.lng) * Math.cos((a.lat * Math.PI) / 180), b.lat - a.lat) * 180) / Math.PI;
      return { lat: a.lat + (b.lat - a.lat) * k, lng: a.lng + (b.lng - a.lng) * k, heading: Math.round((heading + 360) % 360) };
    }
    left -= d;
  }
  return { ...path[0]!, heading: 0 };
}
const TARIFF: Record<CarClass, [base: number, perKm: number, perMin: number, pickup: number, cars: number]> = {
  ECONOMY: [8000, 1500, 300, 180, 7], COMFORT: [11000, 2000, 400, 240, 5], BUSINESS: [20000, 3300, 600, 360, 2], MINIVAN: [17000, 2800, 500, 420, 3],
};

// ------------------------------------------------------------------ ход поездки
const PHASE = { search: 6, assigned: 5, enRoute: 20, arrived: 8, ride: 60 };

/** Двигает активные поездки вперёд на прошедшее время. Результат зависит только от сохранённых данных и часов. */
function advance(db: Db, now = Date.now()) {
  for (const t of db.trips) {
    if (!isTerminal(t.status)) move(t, now, db.settings.speed);
    // Наличные подтверждает водитель через несколько секунд после поездки.
    if (t.status === 'COMPLETED' && t.paymentMethod === 'CASH' && t.paymentStatus === 'PENDING' && now - Date.parse(t.timestamps.completedAt!) > 5000) t.paymentStatus = 'PAID';
  }
}
/** Одна незавершённая поездка: переводит её в тот статус, в котором она должна быть к моменту now. */
function move(t: MockTrip, now: number, speed: number) {
  const ts = t.timestamps;
  t.elapsed += ((now - t.wall) / 1000) * speed;
  t.wall = now;
  let e = t.elapsed;
  /** Когда началась текущая часть поездки: e — сколько секунд назад. */
  const began = () => iso(now - (e / speed) * 1000);
  if (e < PHASE.search) return;
  e -= PHASE.search;
  if (t.outcome === 'NO_DRIVER') { t.status = 'NO_DRIVER_FOUND'; closeShare(t); return; }
  t.driver ??= driverFor(t.carClass, t.womenOnly);
  ts.assignedAt ??= began();
  if (e < PHASE.assigned) { t.status = 'DRIVER_ASSIGNED'; t.loc = pointAt(t.approach, 0); t.eta = rideEta(t); return; }
  e -= PHASE.assigned;
  if (e < PHASE.enRoute) {
    if (t.outcome === 'DRIVER_CANCELS' && e > PHASE.enRoute / 2) { cancel(t, now); return; }
    t.status = 'DRIVER_EN_ROUTE'; t.loc = pointAt(t.approach, e / PHASE.enRoute); t.speedKmh = 34;
    t.eta = rideEta(t); return;
  }
  e -= PHASE.enRoute;
  ts.arrivedAt ??= began();
  if (e < PHASE.arrived) { t.status = 'DRIVER_ARRIVED'; t.loc = pointAt(t.approach, 1); t.speedKmh = 0; t.eta = rideEta(t); return; }
  e -= PHASE.arrived;
  ts.startedAt ??= began();
  const f = Math.min(1, e / PHASE.ride);
  t.covered = Math.round(t.planned * f);
  t.stops.forEach((s, i) => { s.status = i === 0 || t.covered >= t.marks[i]! - 5 ? 'COMPLETED' : 'PENDING'; });
  if (f < 1) { t.status = 'IN_PROGRESS'; t.loc = pointAt(t.route, f); t.speedKmh = 41; t.eta = rideEta(t, f); return; }
  e -= PHASE.ride;
  t.status = 'COMPLETED'; t.covered = t.planned; ts.completedAt = began(); t.loc = null; t.eta = null;
}
/** Как на бэкенде: до начала поездки это длительность всей поездки, а не время подачи. */
function rideEta(t: MockTrip, done = 0) { return Math.max(30, Math.round((t.planned / 1000) * 105 * (1 - done))); }
function cancel(t: MockTrip, now: number) { t.status = 'CANCELLED'; t.loc = null; t.eta = null; t.timestamps.cancelledAt = iso(now); closeShare(t); }
/** После COMPLETED ссылка ещё показывает итог, после отмены закрывается. */
function closeShare(t: MockTrip) { if (t.share) t.share.active = false; }
const canCancel = (t: MockTrip) => !isTerminal(t.status) && !(t.status === 'IN_PROGRESS' && t.covered * 2 >= t.planned);
const progress = (t: MockTrip) => (t.planned ? Math.round((t.covered / t.planned) * 1000) / 10 : 0);

function tripDto(db: Db, t: MockTrip): TripDto {
  const u = db.users.find((x) => x.id === t.userId)!;
  const phones = ['DRIVER_ASSIGNED', 'DRIVER_EN_ROUTE', 'DRIVER_ARRIVED', 'IN_PROGRESS'].includes(t.status);
  return {
    id: t.id, status: t.status, orderType: t.orderType, carClass: t.carClass, womenOnly: t.womenOnly,
    paymentMethod: t.paymentMethod, paymentStatus: t.paymentStatus, currency: 'KGS', lockedFareMinorUnits: t.total,
    plannedDistanceMeters: t.planned, coveredDistanceMeters: t.covered, progressPercent: progress(t), cancellationAllowed: canCancel(t),
    trafficSource: 'TOMTOM_LIVE', routePolyline: encodePolyline(t.route), stops: t.stops,
    commuter: { id: u.id, firstName: u.firstName, ratingAverage: u.ratingAverage, phone: phones ? u.phone : null },
    driver: t.driver && {
      ...t.driver, phone: phones ? t.driver.phone : null,
      currentLocation: phones && t.loc ? { ...t.loc, speedKmh: t.speedKmh, updatedAt: iso(t.wall) } : null,
    },
    organization: t.organization, myRatingSubmitted: t.rated, timestamps: t.timestamps,
    shareTrip: t.share?.active && !isTerminal(t.status) ? { active: true, shareUrl: t.share.url, expiresAt: t.share.expiresAt } : null,
  };
}
const summaryDto = (t: MockTrip): TripSummaryDto => ({
  id: t.id, status: t.status, orderType: t.orderType, carClass: t.carClass, lockedFareMinorUnits: t.total, currency: 'KGS',
  pickupAddress: t.stops[0]!.address, finalDropoffAddress: t.stops[t.stops.length - 1]!.address,
  createdAt: t.timestamps.createdAt, completedAt: t.timestamps.completedAt, myRatingSubmitted: t.rated,
});
/** Публичный ответ: без телефонов, фамилии, цены и кодов шлагбаумов (раздел 8). */
function trackDto(t: MockTrip): TrackDto {
  const done = isTerminal(t.status);
  const { make, model, color, plateNumber } = t.driver?.vehicle ?? {};
  return {
    status: t.status, driverFirstName: t.driver?.firstName ?? null, vehicle: make && model && color && plateNumber ? { make, model, color, plateNumber } : null,
    pickupAddress: t.stops[0]!.address, dropoffAddress: t.stops[t.stops.length - 1]!.address,
    progressPercent: t.status === 'COMPLETED' ? 100 : progress(t), etaSeconds: done ? null : t.eta, routePolyline: done ? null : encodePolyline(t.route),
    driverLocation: done || !t.loc ? null : { ...t.loc, updatedAt: iso(t.wall) }, completedAt: t.timestamps.completedAt,
  };
}

/** Снимок для тестового WebSocket. */
export function snapshotTrip(tripId: string) {
  const db = load(); advance(db);
  const t = db.trips.find((x) => x.id === tripId);
  return t ? { trip: tripDto(db, t), eta: t.eta, paymentId: t.paymentId } : null;
}
export function snapshotTrack(token: string) {
  const db = load(); advance(db);
  const t = db.trips.find((x) => x.share?.token === token || x.oldTokens.includes(token));
  return t ? { track: trackDto(t), revoked: t.share?.token !== token || !t.share.active } : null;
}
export const checkAccess = (token: string) => { const a = load().access[token]; return !!a && a.expiresAt > Date.now(); };

// ------------------------------------------------------------------ ответы
class Fail extends Error {
  constructor(readonly status: number, readonly code: ErrorCode, detail: string, readonly fields?: FieldError[], readonly retryAfter?: number) { super(detail); }
}
const STATUS: Record<ErrorCode, number> = {
  VALIDATION_ERROR: 400, INVALID_KG_PHONE: 400, OUTSIDE_SERVICE_AREA: 400, UNAUTHORIZED: 401, INVALID_CREDENTIALS: 401, OTP_INVALID: 401,
  OTP_EXPIRED: 401, REFRESH_TOKEN_INVALID: 401, FORBIDDEN: 403, ACCOUNT_BLOCKED: 403, WOMEN_OPTION_NOT_ELIGIBLE: 403, DRIVER_NOT_VERIFIED: 403,
  B2B_ORG_MEMBERSHIP_REQUIRED: 403, RESOURCE_NOT_FOUND: 404, ACTIVE_TRIP_ALREADY_EXISTS: 409, QUOTE_EXPIRED: 409, OFFER_EXPIRED_OR_TAKEN: 409,
  INVALID_TRIP_TRANSITION: 409, TRIP_CANCELLATION_THRESHOLD_EXCEEDED: 409, RATING_ALREADY_SUBMITTED: 409, IDEMPOTENCY_CONFLICT: 409,
  SHARE_LINK_REVOKED_OR_EXPIRED: 410, RATE_LIMIT_EXCEEDED: 429, ROUTING_SERVICE_UNAVAILABLE: 502, INTERNAL_SERVER_ERROR: 500,
};
const fail = (code: ErrorCode, detail: string, fields?: FieldError[], retryAfter?: number): never => { throw new Fail(STATUS[code], code, detail, fields, retryAfter); };
const invalid = (field: string, message: string) => fail('VALIDATION_ERROR', message, [{ field, code: 'INVALID', message }]);
const maxLength = (body: Record<string, any>, field: string, max: number) => { if (String(body[field] ?? '').length > max) invalid(field, `${field} must be at most ${max} characters.`); };
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;

function issueTokens(db: Db, userId: string, family = uuid()) {
  const now = Date.now(), accessToken = `mock.${uuid()}`, refreshToken = `rt_mock_${uuid()}`;
  db.access[accessToken] = { userId, expiresAt: now + 15 * 60_000 };
  db.refresh[refreshToken] = { userId, family, used: false, expiresAt: now + 30 * 86400_000 };
  return { accessToken, accessTokenExpiresAt: iso(now + 15 * 60_000), refreshToken, refreshTokenExpiresAt: iso(now + 30 * 86400_000) };
}

interface Ctx { db: Db; method: string; path: string; query: URLSearchParams; body: Record<string, any>; headers: Headers; lang: Locale; user: () => UserDto }
interface Result { status: number; body?: unknown; blob?: Blob; headers?: Record<string, string> }
const ok = (body: unknown, status = 200): Result => ({ status, body });

function phoneOrFail(raw: unknown): string {
  const p = normalizePhone(String(raw ?? ''));
  if (!p || !PREFIXES.includes(p.slice(4, 7))) {
    const message = 'Phone number must be a valid Kyrgyz mobile number.';
    fail('INVALID_KG_PHONE', message, [{ field: 'phone', code: 'INVALID_KG_PHONE', message }]);
  }
  return p!;
}

function idempotent(c: Ctx, userId: string, run: () => Result): Result {
  const key = c.headers.get('Idempotency-Key');
  if (!key || !UUID.test(key)) invalid('Idempotency-Key', 'Idempotency-Key header must be a UUID v4.');
  const slot = `${userId}:${key}`, hash = `${c.method} ${c.path} ${JSON.stringify(c.body)}`, hit = c.db.idem[slot];
  if (hit) {
    if (hit.hash !== hash) fail('IDEMPOTENCY_CONFLICT', 'Idempotency-Key was reused with a different payload.');
    return ok(hit.body, hit.status);
  }
  const r = run();
  c.db.idem[slot] = { hash, status: r.status, body: r.body };
  return r;
}

const point = (q: URLSearchParams): LatLng => {
  const p = { lat: Number(q.get('lat')), lng: Number(q.get('lng')) };
  if (!q.get('lat') || !q.get('lng') || Number.isNaN(p.lat) || Number.isNaN(p.lng)) invalid('lat', 'lat and lng are required.');
  return p;
};

function route(c: Ctx): Result | Promise<Result> {
  const { db, body, lang, query } = c;
  const at = `${c.method} ${c.path}`;
  const now = Date.now();
  let m: RegExpExecArray | null;

  if (at === 'POST /auth/otp/request') {
    const phone = phoneOrFail(body.phone);
    const rec = (db.otp[phone] ??= { expiresAt: 0, attempts: 0, sent: [] });
    rec.sent = rec.sent.filter((t) => now - t < 3600_000);
    const last = rec.sent[rec.sent.length - 1];
    if (last && now - last < 60_000) fail('RATE_LIMIT_EXCEEDED', 'OTP cooldown is active.', undefined, Math.ceil((60_000 - (now - last)) / 1000));
    if (rec.sent.length >= 5) fail('RATE_LIMIT_EXCEEDED', 'Hourly OTP limit reached.', undefined, Math.ceil((3600_000 - (now - rec.sent[0]!)) / 1000));
    rec.sent.push(now); rec.attempts = 0; rec.expiresAt = now + 300_000;
    return ok({ normalizedPhone: phone, expiresInSeconds: 300, resendCooldownSeconds: 60, isExistingUser: db.users.some((u) => u.phone === phone) });
  }
  if (at === 'POST /auth/otp/verify') {
    const phone = phoneOrFail(body.phone);
    const rec = db.otp[phone];
    if (!/^\d{6}$/.test(String(body.otpCode))) invalid('otpCode', 'otpCode must be 6 digits.');
    if (!rec || rec.expiresAt === 0 || rec.attempts >= 5) fail('OTP_INVALID', 'OTP code is missing or exhausted.');
    if (rec!.expiresAt < now) fail('OTP_EXPIRED', 'OTP code has expired.');
    if (body.otpCode !== '123456') { rec!.attempts++; save(db); fail('OTP_INVALID', 'OTP code is wrong.'); }
    let user = db.users.find((u) => u.phone === phone);
    if (!user) {
      const missing = ['role', 'firstName', 'lastName'].filter((f) => !String(body[f] ?? '').trim());
      if (missing.length) fail('VALIDATION_ERROR', 'New users must send role, firstName and lastName.', missing.map((field) => ({ field, code: 'REQUIRED', message: `${field} is required.` })));
      for (const f of ['firstName', 'lastName']) maxLength(body, f, LIMITS.name);
      const gender = body.gender ?? 'UNSPECIFIED';
      user = { id: uuid(), phone, role: body.role, firstName: body.firstName, lastName: body.lastName, gender, womenOptionEligible: gender === 'FEMALE', status: 'ACTIVE', ratingAverage: 0, ratingCount: 0, organization: null };
      db.users.push(user);
    }
    rec!.expiresAt = 0;
    return ok({ ...issueTokens(db, user.id), user });
  }
  if (at === 'POST /auth/refresh') {
    const r = db.refresh[body.refreshToken];
    if (!r || r.expiresAt < now) return fail('REFRESH_TOKEN_INVALID', 'Refresh token is invalid.');
    if (r.used) {
      for (const k of Object.keys(db.refresh)) if (db.refresh[k]!.family === r.family) delete db.refresh[k];
      save(db); fail('REFRESH_TOKEN_INVALID', 'Refresh token was reused; the token family is revoked.');
    }
    r.used = true;
    return ok(issueTokens(db, r.userId, r.family));
  }
  if ((m = /^GET \/trips\/track\/([^/]+)$/.exec(at))) {
    const token = decodeURIComponent(m[1]!);
    if (db.trips.some((x) => x.oldTokens.includes(token))) fail('SHARE_LINK_REVOKED_OR_EXPIRED', 'Share link was revoked.');
    const t = db.trips.find((x) => x.share?.token === token);
    if (!t) return fail('RESOURCE_NOT_FOUND', 'Share token does not exist.');
    if (!t.share!.active || Date.parse(t.share!.expiresAt) < now) fail('SHARE_LINK_REVOKED_OR_EXPIRED', 'Share link was revoked or expired.');
    return ok(trackDto(t));
  }

  // --- дальше всё требует входа
  const user = c.user();
  if (at === 'POST /auth/logout') {
    if (body.refreshToken) delete db.refresh[body.refreshToken];
    return { status: 204 };
  }
  if (at === 'GET /users/me') return ok(user);
  if (at === 'PATCH /users/me') {
    for (const f of ['firstName', 'lastName'] as const) if (body[f] !== undefined) {
      if (!String(body[f]).trim()) invalid(f, `${f} must not be blank.`);
      maxLength(body, f, LIMITS.name);
      user[f] = body[f];
    }
    return ok(user);
  }

  if (at === 'GET /geo/search') {
    const q = (query.get('q') ?? '').trim().toLowerCase();
    if (q.length < 2) invalid('q', 'q must have at least 2 characters.');
    const limit = Number(query.get('limit') ?? 6);
    const items = PLACES.filter((p) => `${p.title.en} ${p.title.ky} ${p.subtitle.en} ${p.subtitle.ky} ${p.keywords}`.toLowerCase().includes(q)).slice(0, limit)
      .map((p) => ({ placeId: p.id, title: p.title[lang], subtitle: p.subtitle[lang], lat: p.lat, lng: p.lng,
        matchedEntryPoints: ENTRY_POINTS.filter((e) => distanceMeters(e, p) < 150).map((e) => ({ id: e.id, name: e.name[lang], barrierCode: e.barrierCode, lat: e.lat, lng: e.lng })) }));
    return ok({ items });
  }
  const near = (p: LatLng) => ENTRY_POINTS.map((e) => ({ e, d: Math.round(distanceMeters(e, p)) })).sort((a, b) => a.d - b.d);
  if (at === 'GET /geo/reverse') {
    const p = point(query);
    if (!inServiceArea(p)) fail('OUTSIDE_SERVICE_AREA', 'Point is outside the Bishkek service area.');
    const n = near(p)[0]!;
    const place = PLACES.map((x) => ({ x, d: distanceMeters(x, p) })).sort((a, b) => a.d - b.d)[0]!;
    const street = nearestRoad(p, (r) => !!r.name).road.name!;
    const cross = nearestRoad(p, (r) => !!r.name && r.name.ky !== street.ky).road.name!;
    return ok({ formattedAddress: place.d < 120 ? place.x.title[lang] : `${street[lang]} / ${cross[lang]}`, ...p,
      nearestEntryPoint: n.d <= 500 ? { id: n.e.id, name: n.e.name[lang], barrierCode: n.e.barrierCode, distanceMeters: n.d, lat: n.e.lat, lng: n.e.lng } : null });
  }
  if (at === 'GET /entry-points/nearby') {
    const p = point(query), r = Number(query.get('radiusMeters') ?? 500);
    if (r > 2000) invalid('radiusMeters', 'radiusMeters must be at most 2000.');
    return ok({ items: near(p).filter((x) => x.d <= r).map(({ e, d }) => ({ id: e.id, name: e.name[lang], address: e.address[lang], lat: e.lat, lng: e.lng, barrierCode: e.barrierCode, driverInstructions: e.instructions[lang], distanceMeters: d })) });
  }
  if ((m = /^GET \/traffic\/tiles\/(\d+)\/(\d+)\/(\d+)\.png$/.exec(at))) {
    return renderTile(+m[1]!, +m[2]!, +m[3]!).then((blob) => ({ status: 200, blob: blob ?? new Blob([], { type: 'image/png' }), headers: { 'Content-Type': 'image/png', 'Cache-Control': 'max-age=60, public', 'X-Traffic-Source': 'TOMTOM_LIVE' } }));
  }

  if (at === 'POST /pricing/quote') {
    if (user.role !== 'COMMUTER') fail('FORBIDDEN', 'Only commuters can request quotes.');
    const stops = (body.stops ?? []) as QuoteStop[];
    const b2b = body.orderType === 'B2B_BATCH';
    if (b2b ? stops.length < 3 || stops.length > 4 : stops.length !== 2) invalid('stops', b2b ? 'B2B_BATCH requires 3 or 4 stops.' : 'SINGLE requires exactly 2 stops.');
    const okTypes = stops.every((s, i) => s.sequence === i && (i === 0 ? s.type === 'PICKUP' : i === stops.length - 1 ? s.type === 'DROPOFF' : s.type.startsWith('WAYPOINT_')));
    if (!okTypes) invalid('stops', 'Stop types or sequence are invalid.');
    const extra = stops.flatMap((s) => Object.keys(s)).find((k) => !['sequence', 'type', 'lat', 'lng', 'address', 'entryPointId'].includes(k));
    if (extra) invalid(`stops.${extra}`, 'Unknown stop field.');
    stops.forEach((s) => maxLength(s, 'address', LIMITS.address));
    if (!stops.every(inServiceArea)) fail('OUTSIDE_SERVICE_AREA', 'A stop is outside the Bishkek service area.');
    if (body.womenOnly && !user.womenOptionEligible) fail('WOMEN_OPTION_NOT_ELIGIBLE', 'Commuter is not eligible for womenOnly.');
    if (b2b && (!user.organization || user.organization.id !== body.organizationId)) fail('B2B_ORG_MEMBERSHIP_REQUIRED', 'Active organization membership is required.');
    const { route: r, marks, planned } = buildRoute(stops);
    if (planned < 50) invalid('stops', 'Stops are too close to each other.');
    const free = Math.round(planned / 10), ratio = 1.28, expiresAt = now + db.settings.quoteTtlSeconds * 1000;
    const quotes: ClassQuote[] = CAR_CLASSES.filter((k) => !body.carClass || k === body.carClass).map((carClass) => {
      const [base, km, min, pickup, cars] = TARIFF[carClass];
      const breakdown: FareBreakdown = {
        baseFareMinorUnits: base, distanceFareMinorUnits: Math.round((planned * km) / 100000) * 100, timeFareMinorUnits: Math.round((free * min) / 6000) * 100,
        trafficAdjustmentMinorUnits: Math.round((free * (ratio - 1) * min * 2) / 6000) * 100, multiStopFeeMinorUnits: (stops.length - 2) * 5000,
      };
      const total = Object.values(breakdown).reduce((a, b) => a + b, 0), quoteId = uuid();
      db.quotes[quoteId] = { id: quoteId, userId: user.id, expiresAt, carClass, orderType: body.orderType, womenOnly: !!body.womenOnly, stops, route: r, marks, planned, total };
      return { quoteId, carClass, availableDriversNearby: body.womenOnly ? (carClass === 'COMFORT' || carClass === 'ECONOMY' ? 1 : 0) : cars, estimatedPickupSeconds: body.womenOnly ? pickup + 120 : pickup, currency: 'KGS', totalAmountMinorUnits: total, breakdown };
    });
    for (const [k, q] of Object.entries(db.quotes)) if (q.expiresAt < now - 600_000) delete db.quotes[k];
    return ok({ pricingVersion: 'mock-1', distanceMeters: planned, freeFlowDurationSeconds: free, trafficAdjustedDurationSeconds: Math.round(free * ratio), congestionRatio: ratio, congestionLevel: 'MODERATE', trafficSource: 'TOMTOM_LIVE', routePolyline: encodePolyline(r), expiresAt: iso(expiresAt), quotes });
  }

  const mine = db.trips.filter((t) => t.userId === user.id);
  if (at === 'POST /trips') {
    if (user.role !== 'COMMUTER') fail('FORBIDDEN', 'Only commuters can create trips.');
    return idempotent(c, user.id, () => {
      if (mine.some((t) => !isTerminal(t.status))) fail('ACTIVE_TRIP_ALREADY_EXISTS', 'Commuter already has an active trip.');
      const q = db.quotes[body.quoteId];
      if (!q || q.userId !== user.id) return fail('RESOURCE_NOT_FOUND', 'Quote does not exist.');
      if (q.expiresAt < now) fail('QUOTE_EXPIRED', 'Quote has expired.');
      const valid = q.orderType === 'B2B_BATCH' ? ['ORGANIZATION_INVOICE'] : ['CASH', 'MOCK_QR'];
      if (!valid.includes(body.paymentMethod)) invalid('paymentMethod', 'Payment method is not allowed for this order type.');
      maxLength(body, 'comment', LIMITS.comment);
      const start = q.stops[0]!;
      const t: MockTrip = {
        id: uuid(), userId: user.id, status: 'SEARCHING_DRIVER', orderType: q.orderType, carClass: q.carClass, womenOnly: q.womenOnly,
        organization: q.orderType === 'B2B_BATCH' ? user.organization : null, marks: q.marks,
        stops: q.stops.map((s) => tripStop(s, 'PENDING')),
        route: q.route, approach: approachTo(start), planned: q.planned, covered: 0, eta: null,
        total: q.total, paymentMethod: body.paymentMethod, paymentId: uuid(), paymentStatus: 'PENDING',
        timestamps: { createdAt: iso(now), assignedAt: null, arrivedAt: null, startedAt: null, completedAt: null, cancelledAt: null }, driver: null, loc: null, speedKmh: 0, outcome: db.settings.nextTrip, elapsed: 0, wall: now, qrExpiresAt: 0, share: null, oldTokens: [], rated: false,
      };
      db.settings.nextTrip = 'NORMAL';
      db.trips.push(t);
      return ok(tripDto(db, t), 201);
    });
  }
  if (at === 'GET /trips/active') { const t = mine.find((x) => !isTerminal(x.status)); return t ? ok(tripDto(db, t)) : { status: 204 }; }
  if (at === 'GET /trips') {
    const status = query.get('status'), limit = Number(query.get('limit') ?? PAGE_DEFAULT), cursor = query.get('cursor');
    const list = mine.filter((t) => !status || t.status === status).sort((a, b) => b.timestamps.createdAt.localeCompare(a.timestamps.createdAt) || b.id.localeCompare(a.id));
    const from = cursor ? list.findIndex((t) => t.id === atob(cursor)) + 1 : 0;
    const items = list.slice(from, from + limit), hasNext = from + limit < list.length;
    return ok({ items: items.map(summaryDto), pageInfo: { nextCursor: hasNext ? btoa(items[items.length - 1]!.id) : null, hasNext, limit } });
  }
  if ((m = /^(GET|POST|DELETE) \/trips\/([^/]+)(\/.+)?$/.exec(at))) {
    const t = db.trips.find((x) => x.id === m![2]);
    if (!t) return fail('RESOURCE_NOT_FOUND', 'Trip does not exist.');
    if (t.userId !== user.id) fail('FORBIDDEN', 'Trip belongs to another user.');
    const action = `${m[1]} ${m[3] ?? ''}`;
    if (action === 'GET ') return ok(tripDto(db, t));
    if (action === 'POST /cancel') {
      if (!String(body.reason ?? '').trim()) invalid('reason', 'reason must not be blank.');
      maxLength(body, 'reason', LIMITS.cancelReason);
      if (isTerminal(t.status)) fail('INVALID_TRIP_TRANSITION', 'Trip is already finished.');
      if (!canCancel(t)) fail('TRIP_CANCELLATION_THRESHOLD_EXCEEDED', 'Cancellation is disabled once 50% or more of the planned route is covered.');
      cancel(t, now);
      return ok(tripDto(db, t));
    }
    if (action === 'POST /payment/qr-intent') return idempotent(c, user.id, () => {
      if (t.paymentMethod !== 'MOCK_QR') invalid('paymentMethod', 'Trip is not paid by QR.');
      if (t.status !== 'IN_PROGRESS' && t.status !== 'COMPLETED') fail('INVALID_TRIP_TRANSITION', 'QR payment opens when the trip is in progress.');
      if (t.paymentStatus === 'PAID') fail('INVALID_TRIP_TRANSITION', 'Trip is already paid.');
      t.paymentStatus = 'PENDING'; t.qrExpiresAt = now + 300_000;
      return ok({ paymentId: t.paymentId, provider: 'MOCK_QR', status: 'PENDING', amountMinorUnits: t.total, currency: 'KGS', qrPayload: `tulpar-mock-qr:${t.paymentId}:${t.total}`, expiresAt: iso(t.qrExpiresAt) });
    });
    if (action === 'POST /ratings') {
      if (t.status !== 'COMPLETED') fail('INVALID_TRIP_TRANSITION', 'Only completed trips can be rated.');
      if (t.rated) fail('RATING_ALREADY_SUBMITTED', 'You already rated this trip.');
      if (!Number.isInteger(body.score) || body.score < 1 || body.score > 5) invalid('score', 'score must be 1..5.');
      maxLength(body, 'comment', LIMITS.ratingComment);
      t.rated = true;
      return ok({ id: uuid(), tripId: t.id, score: body.score, comment: body.comment ?? null, createdAt: iso(now) }, 201);
    }
    if (action === 'POST /share') {
      if (isTerminal(t.status)) fail('INVALID_TRIP_TRANSITION', 'Trip is already finished.');
      const token = uuid().replace(/-/g, '');
      if (t.share) t.oldTokens.push(t.share.token);
      t.share = { token, url: shareUrlFor(token), expiresAt: iso(now + 86400_000), active: true };
      return ok({ token, shareUrl: t.share.url, expiresAt: t.share.expiresAt }, 201);
    }
    if (action === 'DELETE /share') { if (t.share) t.share.active = false; return { status: 204 }; }
  }
  if ((m = /^POST \/payments\/([^/]+)\/mock-confirm$/.exec(at))) {
    const t = mine.find((x) => x.paymentId === m![1]);
    if (!t) return fail('RESOURCE_NOT_FOUND', 'Payment does not exist.');
    return idempotent(c, user.id, () => {
      if (!['SUCCESS', 'FAILED'].includes(body.outcome)) invalid('outcome', 'outcome must be SUCCESS or FAILED.');
      if (t.paymentStatus === 'PAID') fail('INVALID_TRIP_TRANSITION', 'Payment is already completed.');
      t.paymentStatus = body.outcome === 'SUCCESS' ? 'PAID' : 'FAILED';
      return ok({ paymentId: t.paymentId, status: t.paymentStatus, paidAt: t.paymentStatus === 'PAID' ? iso(now) : null });
    });
  }
  if (at === 'POST /complaints') {
    const d = String(body.description ?? '');
    if (d.length < LIMITS.complaintMin || d.length > LIMITS.complaintMax) invalid('description', 'description must be 5..2000 characters.');
    if (!String(body.category ?? '').trim()) invalid('category', 'category is required.');
    maxLength(body, 'category', 32);
    if (!mine.some((t) => t.id === body.tripId)) fail('RESOURCE_NOT_FOUND', 'Trip does not exist.');
    return ok({ id: uuid(), status: 'OPEN', createdAt: iso(now) }, 201);
  }
  return fail('RESOURCE_NOT_FOUND', `No mock for ${at}`);
}

/** Точка входа: принимает запрос так же, как fetch. `path` — адрес после /api/v1. */
export async function handle(method: string, pathWithQuery: string, headers: Headers, bodyText: string | null): Promise<Response> {
  const [path = '', search = ''] = pathWithQuery.split('?');
  const db = load();
  const requestId = headers.get('X-Request-Id') ?? uuid();
  // Date не отдаём: сервер не открывает его для сайта с другого адреса.
  const base = { 'X-Request-Id': requestId };
  try {
    advance(db);
    const injected = db.settings.nextError;
    if (injected && !path.startsWith('/traffic') && path !== '/auth/refresh') {
      db.settings.nextError = null; save(db);
      fail(injected, 'Simulated error from the test panel.', undefined, injected === 'RATE_LIMIT_EXCEEDED' ? 30 : undefined);
    }
    const r = await route({
      db, method, path, query: new URLSearchParams(search), headers, body: bodyText ? JSON.parse(bodyText) : {},
      lang: headers.get('Accept-Language')?.startsWith('ky') ? 'ky' : 'en',
      user() {
        const a = db.access[(headers.get('Authorization') ?? '').replace(/^Bearer /, '')];
        const u = a && a.expiresAt > Date.now() ? db.users.find((x) => x.id === a.userId) : undefined;
        if (!u) return fail('UNAUTHORIZED', 'Access token is missing or expired.');
        if (u.status !== 'ACTIVE') fail('ACCOUNT_BLOCKED', 'Account is blocked.');
        return u;
      },
    });
    if (r.blob) return new Response(r.blob, { status: r.status, headers: { ...base, ...r.headers } });
    // Чтение не пишет в хранилище: ход поездки вычисляется из времени, а лишняя запись затёрла бы действие из другой вкладки.
    if (method !== 'GET') save(db);
    return new Response(r.status === 204 ? null : JSON.stringify(r.body), { status: r.status, headers: { ...base, 'Content-Type': 'application/json', ...r.headers } });
  } catch (e) {
    const f = e instanceof Fail ? e : new Fail(500, 'INTERNAL_SERVER_ERROR', String(e));
    if (!(e instanceof Fail)) console.error(e);
    return new Response(JSON.stringify({
      type: `https://tulpar.kg/errors/${f.code.toLowerCase().replace(/_/g, '-')}`, title: f.code, status: f.status, detail: f.message, errorCode: f.code,
      traceId: requestId, timestamp: iso(Date.now()), ...(f.fields ? { fieldErrors: f.fields } : {}),
    }), { status: f.status, headers: { ...base, 'Content-Type': 'application/problem+json', ...(f.retryAfter ? { 'Retry-After': String(f.retryAfter) } : {}) } });
  }
}
