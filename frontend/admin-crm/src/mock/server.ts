/**
 * Тестовый сервер: отвечает на адреса /api/v1/admin/** по правилам контракта. Работает прямо в браузере,
 * изменения лежат в localStorage. История поездок строится по дате, поэтому каждый день она своя, но постоянная.
 * Ответы совпадают со схемой contract/openapi-generated.json, это проверяет tests/contract.test.ts.
 */
import {
  AUDIT_ACTIONS, COMPLAINT_STATUSES, isTerminal, LIMITS, type AnalyticsSummary, type ComplaintView, type DriverAdminDetail, type DriverAdminSummary,
  type EntryPoint, type EntryPointBody, type ErrorCode, type FieldError, type Organization, type OrganizationMember, type PaymentMethod, type StaffSummary,
  type StaffView, type TimeseriesPoint, type TripAdminDetail, type TripEventView, type TripStatus, type TripSummaryView, type TripView,
} from '../api/types';
import { CRM_AUDIENCE } from '../config';
import { addDays, bishkekDate, distanceMeters, encodePolyline, inServiceArea, normalizePhone, storage, uuid } from '../lib/util';
import { PLACES, rng, seed, TRIP, uid, type Db, type StaffRow } from './data';

const KEY = 'tulpar.crm.mock.v3', ACCESS_TTL = 15 * 60_000, REFRESH_TTL = 30 * 86_400_000;
export const TEST_LOGIN = { users: ['admin@tulpar.kg', 'ops@tulpar.kg'], password: 'TulparDev123!' };
export const LOCK = { attempts: 5, seconds: 60 };
export interface MockSettings { offline: boolean; slow: boolean; empty: boolean; nextError: ErrorCode | null }
let settings: MockSettings = { offline: false, slow: false, empty: false, nextError: null };
export const getSettings = () => settings;
export const updateSettings = (p: Partial<MockSettings>) => { settings = { ...settings, ...p }; };

let db: Db = load();
function load(): Db {
  try { const s = storage.get(KEY); if (s) return JSON.parse(s) as Db; } catch { /* испорченные данные: начинаем заново */ }
  return seed(Date.now());
}
/** Пишем, только если что-то изменилось: иначе вторая вкладка могла бы затереть свежие данные старыми. */
const persist = () => { const s = JSON.stringify(db); if (s !== storage.get(KEY)) storage.set(KEY, s); };
/** Другая вкладка могла изменить данные. */
const sync = () => { const s = storage.get(KEY); if (s) db = JSON.parse(s) as Db; };
export const resetMock = () => { storage.remove(KEY); db = seed(Date.now()); settings = { offline: false, slow: false, empty: false, nextError: null }; };
export const expireAccessTokens = () => { sync(); db.accessEpoch++; persist(); };
export const revokeSessions = () => { sync(); db.refresh = {}; db.accessEpoch++; persist(); };
export const clearLocks = () => { sync(); db.fails = {}; persist(); };

// ---------------------------------------------------------------- ответы
class Fail extends Error { constructor(readonly status: number, readonly code: ErrorCode, readonly detail: string, readonly fields?: FieldError[], readonly retryAfter?: number) { super(detail); } }
const STATUS: Partial<Record<ErrorCode, number>> = { VALIDATION_ERROR: 400, INVALID_KG_PHONE: 400, OUTSIDE_SERVICE_AREA: 400, FORBIDDEN: 403, ACCOUNT_BLOCKED: 403, WOMEN_OPTION_NOT_ELIGIBLE: 403, DRIVER_NOT_VERIFIED: 403, B2B_ORG_MEMBERSHIP_REQUIRED: 403, RESOURCE_NOT_FOUND: 404, SHARE_LINK_REVOKED_OR_EXPIRED: 410, RATE_LIMIT_EXCEEDED: 429, INTERNAL_SERVER_ERROR: 500, ROUTING_SERVICE_UNAVAILABLE: 502, UNAUTHORIZED: 401, INVALID_CREDENTIALS: 401, OTP_INVALID: 401, OTP_EXPIRED: 401, REFRESH_TOKEN_INVALID: 401 };
const fail = (code: ErrorCode, detail = code as string, fields?: FieldError[], retryAfter?: number): never => { throw new Fail(STATUS[code] ?? 409, code, detail, fields, retryAfter); };
const invalid = (field: string, message: string, code = 'VALIDATION_ERROR') => fail(code === 'INVALID_KG_PHONE' ? code : 'VALIDATION_ERROR', message, [{ field, code, message }]);
const headers = (extra: Record<string, string> = {}) => ({ Date: new Date().toUTCString(), ...extra });
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: headers({ 'Content-Type': 'application/json' }) });
const none = () => new Response(null, { status: 204, headers: headers() });
const problem = (e: Fail, trace: string) => new Response(JSON.stringify({
  type: `https://tulpar.kg/errors/${e.code.toLowerCase().replace(/_/g, '-')}`, title: e.code, status: e.status, detail: e.detail, errorCode: e.code, traceId: trace, timestamp: new Date().toISOString(), ...(e.fields && { fieldErrors: e.fields }),
}), { status: e.status, headers: headers({ 'Content-Type': 'application/problem+json', ...(e.retryAfter ? { 'Retry-After': String(e.retryAfter) } : {}) }) });

// ---------------------------------------------------------------- токены
const b64 = (o: object) => { let s = ''; for (const b of new TextEncoder().encode(JSON.stringify(o))) s += String.fromCharCode(b); return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, ''); };
const unb64 = (s: string) => JSON.parse(new TextDecoder().decode(Uint8Array.from(atob(s.replace(/-/g, '+').replace(/_/g, '/')), (c) => c.charCodeAt(0)))) as { sub: string; aud: string; exp: number; epoch: number; family: string };
function issue(st: StaffRow, family: string) {
  const now = Date.now(), exp = now + ACCESS_TTL, refreshToken = `rt_test_${uuid()}`;
  db.refresh[refreshToken] = { staffId: st.id, family, used: false, exp: now + REFRESH_TTL };
  return {
    accessToken: `${b64({ alg: 'none', typ: 'JWT' })}.${b64({ sub: st.id, role: st.role, aud: CRM_AUDIENCE, jti: uuid(), iat: Math.floor(now / 1000), exp: Math.floor(exp / 1000), epoch: db.accessEpoch, family })}.test`,
    accessTokenExpiresAt: new Date(exp).toISOString(), refreshToken, refreshTokenExpiresAt: new Date(now + REFRESH_TTL).toISOString(),
  };
}
const killFamily = (family: string) => { db.revoked.push(family); for (const [k, v] of Object.entries(db.refresh)) if (v.family === family) delete db.refresh[k]; };
const publicStaff = ({ password: _, ...s }: StaffRow): StaffSummary => s;
const staffView = ({ id, email, fullName, role }: StaffRow): StaffView => ({ id, email, fullName, role });
function authorize(h: Headers): StaffRow {
  const token = /^Bearer (.+)$/.exec(h.get('Authorization') ?? '')?.[1];
  let c: ReturnType<typeof unb64>;
  try { c = unb64(token!.split('.')[1]!); } catch { return fail('UNAUTHORIZED'); }
  if (c.aud !== CRM_AUDIENCE) fail('FORBIDDEN', 'Wrong JWT audience');
  if (c.exp * 1000 <= Date.now() || c.epoch !== db.accessEpoch || db.revoked.includes(c.family)) fail('UNAUTHORIZED');
  const st = db.staff.find((s) => s.id === c.sub) ?? fail('UNAUTHORIZED');
  if (st.status !== 'ACTIVE') fail('ACCOUNT_BLOCKED');
  return st;
}

// ---------------------------------------------------------------- поездки
interface T { id: string; at: number; end: number; status: TripStatus; passenger: string; driver: string | null; org: string | null; stops: number[]; amount: number; pay: PaymentMethod; progress: number; eta: number; women?: boolean; score?: number }
const HOURS = [2, 1, 1, 1, 1, 2, 4, 8, 11, 8, 6, 6, 8, 7, 6, 6, 8, 11, 12, 10, 8, 7, 5, 3], HSUM = HOURS.reduce((a, b) => a + b);
export const HISTORY_DAYS = 62;
const dayCache = new Map<string, T[]>();
const VERIFIED = seed(0).drivers.filter((d) => d.verificationStatus === 'VERIFIED').map((d) => d.driverId);
function tripsOfDay(date: string): T[] {
  const hit = dayCache.get(date); if (hit) return hit;
  const n = Number(date.replace(/-/g, '')), r = rng(n), base = Date.parse(`${date}T00:00:00+06:00`), week = new Date(`${date}T00:00:00Z`).getUTCDay();
  const list = Array.from({ length: 34 + Math.floor(r() * 14) + (week === 5 || week === 6 ? 12 : 0) }, (_, i): T => {
    let k = r() * HSUM, h = 0; while ((k -= HOURS[h]!) > 0) h++;
    const at = base + (h * 60 + r() * 59) * 60_000, b2b = r() < 0.12, a = Math.floor(r() * PLACES.length); let b = Math.floor(r() * (PLACES.length - 1)); if (b >= a) b++;
    const mid = b2b ? PLACES.findIndex((_, j) => j !== a && j !== b) : -1, stops = mid >= 0 ? [a, mid, b] : [a, b], x = r();
    const status: TripStatus = x < 0.045 + (n % 5) * 0.006 ? 'CANCELLED' : x > 0.97 ? 'NO_DRIVER_FOUND' : 'COMPLETED';
    const km = distanceMeters(PLACES[a]!, PLACES[b]!) / 1000, org = b2b ? 1 + Math.floor(r() * 3) : 0;
    const member = org === 1 ? [0, 1, 4, 5, 6][Math.floor(r() * 5)]! : org === 2 ? 7 + Math.floor(r() * 2) : org === 3 ? 9 : Math.floor(r() * 7);
    return { id: `${date.slice(2).replace(/-/g, '')}00-0000-4000-8000-0000${date.slice(5).replace('-', '')}${String(i + 1).padStart(4, '0')}`, at, end: at + (status === 'COMPLETED' ? 8 + km * 3.2 + r() * 6 : 3) * 60_000, status, passenger: uid(1, 101 + member), driver: status === 'NO_DRIVER_FOUND' ? null : VERIFIED[Math.floor(r() * VERIFIED.length)]!, org: org ? uid(3, 300 + org) : null, stops, amount: Math.round(90 + km * 24 + (b2b ? 120 : 0)) * 100, pay: org ? 'ORGANIZATION_INVOICE' : r() < 0.6 ? 'CASH' : 'MOCK_QR', progress: status === 'COMPLETED' ? 100 : 0, eta: 45 + Math.floor(r() * 50), score: status === 'COMPLETED' && r() < 0.5 ? 4 + Math.floor(r() * 2) : undefined };
  });
  dayCache.set(date, list); return list;
}
const boot = Date.now();
/** Постоянные поездки: у них есть жалобы и на них удобно проверять отмену. Поездки «сейчас» держатся в одном статусе. */
function fixedTrips(): T[] {
  const m = (min: number) => boot - min * 60_000, s = (min: number) => db.seededAt - min * 60_000, p = (n: number) => uid(1, 101 + n), d = (n: number) => uid(2, 201 + n);
  return [
    { id: TRIP.searching, at: m(1), end: 0, status: 'SEARCHING_DRIVER', passenger: p(8), driver: null, org: null, stops: [7, 9], amount: 14500, pay: 'CASH', progress: 0, eta: 60 },
    { id: TRIP.arrived, at: m(9), end: 0, status: 'DRIVER_ARRIVED', passenger: p(1), driver: d(1), org: null, stops: [5, 0], amount: 24550, pay: 'MOCK_QR', progress: 0, eta: 60, women: true },
    { id: TRIP.active, at: m(16), end: 0, status: 'IN_PROGRESS', passenger: p(2), driver: d(0), org: null, stops: [3, 0], amount: 24000, pay: 'MOCK_QR', progress: 68, eta: 60 },
    { id: TRIP.b2b, at: m(28), end: 0, status: 'IN_PROGRESS', passenger: p(4), driver: d(4), org: uid(3, 301), stops: [4, 2, 1, 0], amount: 64000, pay: 'ORGANIZATION_INVOICE', progress: 54, eta: 70 },
    { id: TRIP.done, at: s(2700), end: s(2681), status: 'COMPLETED', passenger: p(2), driver: d(3), org: null, stops: [7, 1], amount: 32000, pay: 'CASH', progress: 100, eta: 66, women: true, score: 4 },
    { id: TRIP.cancelled, at: s(190), end: s(187), status: 'CANCELLED', passenger: p(3), driver: d(6), org: null, stops: [5, 2], amount: 18000, pay: 'CASH', progress: 0, eta: 66 },
    { id: TRIP.women, at: s(1960), end: s(1935), status: 'COMPLETED', passenger: p(2), driver: d(7), org: null, stops: [6, 8], amount: 21000, pay: 'MOCK_QR', progress: 100, eta: 80, score: 2 },
  ];
}
const patched = (t: T): T => { const p = db.tripPatches[t.id]; const end = p ? Date.parse(p.at) : 0; return p ? { ...t, status: p.status, at: Math.min(t.at, end - 16 * 60_000), end } : t; };
function allTrips(fromMs: number, toMs: number): T[] {
  const now = Date.now(), first = addDays(bishkekDate(now), -HISTORY_DAYS), out: T[] = [];
  let d = bishkekDate(Math.max(fromMs, Date.parse(`${first}T00:00:00+06:00`)));
  for (const last = bishkekDate(Math.min(toMs, now)); d <= last; d = addDays(d, 1)) for (const t of tripsOfDay(d)) if (t.end < now) out.push(t);
  return [...out, ...fixedTrips().map(patched)].filter((t) => t.at >= fromMs && t.at <= toMs).sort((a, b) => b.at - a.at);
}
const everything = () => allTrips(0, Date.now());
const userOf = (id: string) => db.users.find((x) => x.id === id)!;
const driverOf = (id: string | null) => db.drivers.find((x) => x.driverId === id);
const iso = (ms: number) => new Date(ms).toISOString();
function tripSummary(t: T): TripSummaryView {
  return {
    id: t.id, status: t.status, orderType: t.org ? 'B2B_BATCH' : 'SINGLE', carClass: driverOf(t.driver)?.vehicle?.carClass ?? 'ECONOMY', lockedFareMinorUnits: t.amount, currency: 'KGS',
    pickupAddress: PLACES[t.stops[0]!]!.address, finalDropoffAddress: PLACES[t.stops.at(-1)!]!.address, createdAt: iso(t.at), completedAt: t.status === 'COMPLETED' ? iso(t.end) : null, myRatingSubmitted: false,
  };
}
function tripView(t: T): TripView {
  const d = driverOf(t.driver), u = userOf(t.passenger), pts = t.stops.map((i) => PLACES[i]!), live = !isTerminal(t.status) && t.status !== 'SEARCHING_DRIVER';
  const k = Math.min(pts.length - 2, Math.floor((t.progress / 100) * (pts.length - 1))), f = (t.progress / 100) * (pts.length - 1) - k, a = pts[k]!, b = pts[k + 1]!;
  const planned = Math.round(pts.slice(1).reduce((s, p, i) => s + distanceMeters(pts[i]!, p), 0)), when = (s: TripStatus) => { const e = tripEvents(t).find((x) => x.toStatus === s); return e?.createdAt ?? null; };
  // Раздел 6: телефоны видны только в активных статусах, положение водителя — пока поездка не закончена.
  const { pickupAddress: _p, finalDropoffAddress: _f, createdAt: _c, completedAt: _e, ...common } = tripSummary(t);
  return {
    ...common, womenOnly: !!t.women, paymentMethod: t.pay, paymentStatus: t.status === 'COMPLETED' ? 'PAID' : 'PENDING',
    plannedDistanceMeters: planned, coveredDistanceMeters: Math.round((planned * t.progress) / 100), progressPercent: t.progress, cancellationAllowed: !isTerminal(t.status) && t.progress < 50,
    trafficSource: 'HISTORICAL_PROFILE', routePolyline: encodePolyline(pts),
    stops: pts.map((p, i) => ({
      id: uid(5, Number(t.id.slice(-3)) * 10 + i), sequence: i, type: i === 0 ? 'PICKUP' : i === pts.length - 1 ? 'DROPOFF' : 'WAYPOINT_DROPOFF', address: p.address, lat: p.lat, lng: p.lng,
      status: t.status === 'COMPLETED' || (t.status === 'IN_PROGRESS' && t.progress / 100 >= i / (pts.length - 1)) ? 'COMPLETED' : 'PENDING', barrierCode: p.barrierCode,
      driverInstructions: db.entryPoints.find((e) => e.nameEn === p.address)?.driverInstructionsEn ?? null, contactNote: t.org && i ? 'Hand over to the front desk' : null,
    })),
    commuter: { id: u.id, firstName: u.firstName, ratingAverage: 4.8, phone: live ? u.phone : null },
    driver: d ? {
      id: d.driverId, firstName: d.firstName, ratingAverage: d.ratingAverage, womenVerified: d.womenVerified, phone: live ? d.phone : null,
      vehicle: d.vehicle && { make: d.vehicle.make, model: d.vehicle.model, color: d.vehicle.color, plateNumber: d.vehicle.plateNumber, carClass: d.vehicle.carClass },
      currentLocation: live ? { lat: a.lat + (b.lat - a.lat) * f, lng: a.lng + (b.lng - a.lng) * f, heading: 90, speedKmh: t.status === 'IN_PROGRESS' ? 34 : 0, updatedAt: new Date().toISOString() } : null,
    } : null,
    organization: t.org ? { id: t.org, name: db.orgs.find((o) => o.id === t.org)?.name ?? '' } : null, shareTrip: null,
    timestamps: { createdAt: iso(t.at), assignedAt: when('DRIVER_ASSIGNED'), arrivedAt: when('DRIVER_ARRIVED'), startedAt: when('IN_PROGRESS'), completedAt: when('COMPLETED'), cancelledAt: when('CANCELLED') },
  };
}
const FLOW: TripStatus[] = ['SEARCHING_DRIVER', 'DRIVER_ASSIGNED', 'DRIVER_EN_ROUTE', 'DRIVER_ARRIVED', 'IN_PROGRESS', 'COMPLETED'], OFFSET = [0, 9, 17, 213, 258];
function tripEvents(t: T): TripEventView[] {
  const events: TripEventView[] = [], p = db.tripPatches[t.id], source = p ? fixedTrips().find((x) => x.id === t.id)!.status : t.status;
  const add = (toStatus: TripStatus, ms: number, actorId: string | null, actorRole: string | null, eventType = `STATUS_${toStatus}`, fromStatus = events.at(-1)?.toStatus ?? 'CREATED') => events.push({
    id: uid(6, Number(t.id.slice(-3)) * 10 + events.length), eventType, fromStatus, toStatus, actorId, actorRole, metadataJson: null, createdAt: iso(ms),
  });
  const step = (s: TripStatus, ms: number) => {
    if (s === 'SEARCHING_DRIVER') { add(s, ms, t.passenger, 'COMMUTER', 'TRIP_CREATED'); if (t.driver) add(s, ms + 1000, t.driver, 'SYSTEM', 'OFFER_ISSUED'); }
    else add(s, ms, t.driver, 'DRIVER', s === 'DRIVER_ASSIGNED' ? s : undefined);
  };
  if (source === 'COMPLETED' || !isTerminal(source)) FLOW.slice(0, FLOW.indexOf(source) + 1).forEach((s, i) => step(s, s === 'COMPLETED' ? t.end : t.at + OFFSET[i]! * 1000));
  else {
    step('SEARCHING_DRIVER', t.at); if (t.driver) step('DRIVER_ASSIGNED', t.at + 12_000);
    if (source === 'CANCELLED') add(source, t.end, t.passenger, 'COMMUTER', 'TRIP_CANCELLED'); else add(source, t.end, null, 'SYSTEM', 'NO_DRIVER_FOUND');
  }
  if (p) add(p.status, Date.parse(p.at), p.staffId, p.staffRole, 'FORCE_CANCELLED');
  return events;
}
function tripDetail(t: T): TripAdminDetail {
  const paid = t.status === 'COMPLETED';
  return {
    trip: tripView(t), events: tripEvents(t),
    complaints: db.complaints.filter((c) => c.tripId === t.id).map(({ tripId: _t, resolvedByStaffId: _r, updatedAt: _u, ...c }) => c),
    payment: paid ? { paymentId: uid(4, Number(t.id.slice(-4))), method: t.pay, status: paid ? 'PAID' : 'PENDING', amountMinorUnits: t.amount, currency: 'KGS', providerRef: t.pay === 'MOCK_QR' ? `mock-qr-${t.id.slice(-6)}` : null, paidAt: paid ? iso(t.end) : null } : null,
    ratings: t.score && t.driver ? [{ id: uid(8, Number(t.id.slice(-4))), raterId: t.passenger, rateeId: t.driver, direction: 'COMMUTER_TO_DRIVER', score: t.score, comment: t.score > 4 ? 'Thank you!' : null, createdAt: iso(t.end) }] : [],
  };
}
/** В списке водителей нет прав, баланса и причины отказа: они приходят только в карточке. */
const driverSummary = ({ rejectionReason: _r, licenseNumber: _l, commissionBalanceMinorUnits: _b, currency: _c, recentLedgerEntries: _e, ...d }: DriverAdminDetail): DriverAdminSummary => d;
const member = (id: string): OrganizationMember => { const u = userOf(id); return { userId: u.id, phone: u.phone, firstName: u.firstName, lastName: u.lastName, addedAt: iso(db.memberSince[id] ?? db.seededAt - 40 * 86_400_000) }; };

// ---------------------------------------------------------------- аналитика
const etaOf = (done: T[]) => (done.length ? Math.round(done.reduce((s, t) => s + t.eta, 0) / done.length) : null);
function summary(from: number, to: number): AnalyticsSummary {
  const l = allTrips(from, to), done = l.filter((t) => t.status === 'COMPLETED'), n = (s: TripStatus) => l.filter((t) => t.status === s).length, gmv = done.reduce((s, t) => s + t.amount, 0);
  return {
    totalTrips: l.length, completedTrips: done.length, cancelledTrips: n('CANCELLED'), noDriverFoundTrips: n('NO_DRIVER_FOUND'), completionRatePercent: l.length ? +((done.length / l.length) * 100).toFixed(2) : 0,
    grossMerchandiseValueMinorUnits: gmv, platformCommissionMinorUnits: Math.round(gmv * 0.03), averageEtaErrorSeconds: etaOf(done), activeDriversOnlineNow: db.drivers.filter((d) => d.online).length, currency: 'KGS',
  };
}
function timeseries(from: number, to: number, g: string): TimeseriesPoint[] {
  const step = g === 'HOUR' ? 3_600_000 : 86_400_000, tz = 6 * 3_600_000, first = Math.floor((from + tz) / step) * step - tz, l = allTrips(from, to), out: TimeseriesPoint[] = [];
  const by = new Map<number, T[]>();
  for (const t of l) { const k = Math.floor((t.at - first) / step); by.set(k, [...(by.get(k) ?? []), t]); }
  for (let ms = first, k = 0; ms <= to; ms += step, k++) {
    const b = by.get(k); if (!b) continue; // часы и дни без поездок сервер не присылает
    const done = b.filter((t) => t.status === 'COMPLETED');
    out.push({ bucketStart: iso(ms), tripsCompleted: done.length, tripsCancelled: b.filter((t) => t.status === 'CANCELLED').length, revenueMinorUnits: done.reduce((s, t) => s + t.amount, 0), avgCongestionRatio: 1.2, avgEtaErrorSeconds: etaOf(done) ?? 0 });
  }
  return out;
}
async function exportFile(dataset: string, format: string, from: number, to: number): Promise<Response> {
  const l = allTrips(from, to);
  const rows: Record<string, string | number>[] = dataset === 'TRIPS'
    ? l.map((t) => ({ tripId: t.id, status: t.status, orderType: t.org ? 'B2B_BATCH' : 'SINGLE', driverId: t.driver ?? '', paymentMethod: t.pay, lockedFareMinorUnits: t.amount, currency: 'KGS', createdAt: new Date(t.at).toISOString() }))
    : l.filter((t) => t.driver).slice(0, 2000).flatMap((t) => t.stops.map((i, k) => ({ tripId: t.id, driverId: t.driver!, lat: PLACES[i]!.lat, lng: PLACES[i]!.lng, recordedAt: new Date(t.at + k * 600_000).toISOString() })));
  const cols = dataset === 'TRIPS' ? ['tripId', 'status', 'orderType', 'driverId', 'paymentMethod', 'lockedFareMinorUnits', 'currency', 'createdAt'] : ['tripId', 'driverId', 'lat', 'lng', 'recordedAt'];
  const name = `tulpar_${dataset.toLowerCase()}_${iso(to).slice(0, 7)}.${format.toLowerCase()}`, head = { 'Content-Disposition': `attachment; filename="${name}"` };
  if (format === 'CSV') {
    const snake = (s: string) => s.replace(/[A-Z]/g, (c) => `_${c.toLowerCase()}`), cell = (v: unknown) => (/[",\n]/.test(String(v)) ? `"${String(v).replace(/"/g, '""')}"` : String(v));
    return new Response([cols.map(snake), ...rows.map((r) => cols.map((c) => cell(r[c])))].map((r) => r.join(',')).join('\n') + '\n', { headers: headers({ 'Content-Type': 'text/csv; charset=utf-8', ...head }) });
  }
  const { parquetWriteBuffer } = await import('hyparquet-writer');
  const type = (c: string) => (c === 'lockedFareMinorUnits' ? 'INT32' : c === 'lat' || c === 'lng' ? 'DOUBLE' : 'STRING');
  return new Response(parquetWriteBuffer({ columnData: cols.map((c) => ({ name: c, data: rows.map((r) => r[c]!), type: type(c) })) }), { headers: headers({ 'Content-Type': 'application/vnd.apache.parquet', ...head }) });
}

// ---------------------------------------------------------------- маршруты
type Body = Record<string, unknown>;
const str = (b: Body, k: string) => (typeof b[k] === 'string' ? (b[k] as string).trim() : '');
const need = (b: Body, k: string, max: number, min = 1) => { const v = str(b, k); if (v.length < min) invalid(k, min > 1 ? `Must be at least ${min} characters.` : 'Must not be blank.'); return limit(k, v, max); };
const limit = (k: string, v: string, max: number) => { if (v.length > max) invalid(k, `Must be at most ${max} characters.`); return v; };
/** Необязательное текстовое поле: пустое превращается в null. */
const opt = (b: Body, k: string, max = 1000) => limit(k, str(b, k), max) || null;
const needEmail = (b: Body, k: string) => { const v = need(b, k, LIMITS.email); if (!/^\S+@\S+\.\S+$/.test(v)) invalid(k, 'Must be a well-formed email address.'); return v; };
function page<T>(all: T[], q: URLSearchParams) {
  const limit = Math.min(100, Math.max(1, Number(q.get('limit') ?? 20) || 20)), cur = q.get('cursor');
  let at = 0; if (cur) { try { at = Number(atob(cur).replace(/^o:/, '')); } catch { at = NaN; } if (!Number.isInteger(at)) invalid('cursor', 'Bad cursor.'); }
  const l = settings.empty ? [] : all, next = at + limit;
  return json({ items: l.slice(at, next), pageInfo: { nextCursor: next < l.length ? btoa(`o:${next}`) : null, hasNext: next < l.length, limit } });
}
function range(q: URLSearchParams, required = false): [number, number] {
  const get = (k: string, d: number) => { const v = q.get(k); if (!v) { if (required) invalid(k, 'Required.'); return d; } const t = Date.parse(v); if (Number.isNaN(t)) invalid(k, 'Must be ISO-8601.'); return t; };
  const f = get('from', 0), t = get('to', Date.now() + 86_400_000); if (f > t) invalid('from', 'Must be before "to".');
  if (required && t - f > LIMITS.analyticsDays * 86_400_000) invalid('from', 'Period must not exceed 366 days.');
  return [f, t];
}
const enumParam = (q: URLSearchParams, k: string, allowed: readonly string[]) => { const v = q.get(k); if (v && !allowed.includes(v)) invalid(k, `Must be one of ${allowed.join(', ')}.`); return v; };
/** Как ILIKE на сервере: обычная подстрока без учёта регистра. */
const has = (q: string | null, ...v: (string | null | undefined)[]) => { const n = (q ?? '').trim().toLowerCase(); return !n || v.some((x) => x?.toLowerCase().includes(n)); };

let requestId = '';
/** Как на сервере: что именно сделано, написано в reason, а metadata есть только у смены WOMEN. */
function log(st: StaffRow, action: string, targetType: string, targetId: string | null, reason: string | null, metadata: object | null = null) {
  if (!AUDIT_ACTIONS[targetType]?.includes(action)) throw new Error(`Unknown audit action ${targetType}/${action}`);
  db.audit.unshift({ id: uuid(), staffId: st.id, action, targetType, targetId, reason, metadata: metadata && JSON.stringify(metadata), requestId, createdAt: new Date().toISOString() });
}
function patchObject<O extends object>(o: O, p: Partial<O>) {
  for (const k of Object.keys(p) as (keyof O)[]) if (p[k] !== undefined) o[k] = p[k] as O[keyof O];
}

async function route(method: string, path: string, q: URLSearchParams, h: Headers, b: Body): Promise<Response> {
  const r = `${method} ${path}`; let m: RegExpExecArray | null;
  const now = Date.now();
  // 9.1
  if (r === 'POST /auth/login') {
    const email = need(b, 'email', LIMITS.email).toLowerCase(), password = typeof b.password === 'string' ? b.password : '';
    if (!password) invalid('password', 'Must not be blank.');
    const f = db.fails[email];
    if (f && f.until > now) fail('RATE_LIMIT_EXCEEDED', 'Too many attempts', undefined, Math.ceil((f.until - now) / 1000));
    const st = db.staff.find((s) => s.email.toLowerCase() === email);
    if (!st || st.password !== password) {
      const n = (f && !f.until ? f.n : 0) + 1;
      db.fails[email] = { n, until: n >= LOCK.attempts ? now + LOCK.seconds * 1000 : 0 };
      return fail('INVALID_CREDENTIALS');
    }
    delete db.fails[email];
    if (st.status !== 'ACTIVE') fail('ACCOUNT_BLOCKED');
    return json({ ...issue(st, uuid()), staff: staffView(st) });
  }
  if (r === 'POST /auth/refresh') {
    const t = db.refresh[str(b, 'refreshToken')];
    if (!t || t.exp < now) return fail('REFRESH_TOKEN_INVALID');
    if (t.used) { killFamily(t.family); return fail('REFRESH_TOKEN_INVALID', 'Reuse detected, token family revoked'); }
    t.used = true;
    const st = db.staff.find((s) => s.id === t.staffId)!;
    if (st.status !== 'ACTIVE') fail('ACCOUNT_BLOCKED');
    return json(issue(st, t.family));
  }

  const me = authorize(h);
  if (r === 'POST /auth/logout') { const t = db.refresh[str(b, 'refreshToken')]; if (t) killFamily(t.family); log(me, 'STAFF_LOGOUT', 'STAFF', me.id, null); return none(); }
  if (/^\/(settings|staff)(\/|$)/.test(path) && me.role !== 'ADMIN') fail('FORBIDDEN');

  // 9.2
  if (r === 'GET /drivers') {
    const st = enumParam(q, 'status', ['UNSUBMITTED', 'PENDING_VERIFICATION', 'VERIFIED', 'REJECTED', 'SUSPENDED']), w = enumParam(q, 'womenVerified', ['true', 'false']);
    return page(db.drivers.filter((d) => (!st || d.verificationStatus === st) && (!w || String(d.womenVerified) === w) && has(q.get('search'), d.firstName, d.lastName, d.phone, d.vehicle?.plateNumber)).map(driverSummary), q);
  }
  if ((m = /^\/drivers\/([^/]+)(?:\/(.+))?$/.exec(path))) {
    const d = db.drivers.find((x) => x.driverId === m![1]) ?? fail('RESOURCE_NOT_FOUND'), op = `${method} ${m[2] ?? ''}`, id = d.driverId;
    if (op === 'GET ') return json(d);
    if (op === 'POST verify') {
      if (typeof b.approveVehicle !== 'boolean') invalid('approveVehicle', 'Required.');
      const note = opt(b, 'note', LIMITS.note);
      if (d.verificationStatus === 'UNSUBMITTED' || !d.vehicle) fail('VALIDATION_ERROR', 'Driver must submit license and vehicle profile before verification.');
      patchObject(d, { verificationStatus: 'VERIFIED', rejectionReason: null, ...(typeof b.womenVerified === 'boolean' && { womenVerified: b.womenVerified }) }); patchObject(d.vehicle!, { approved: b.approveVehicle as boolean });
      log(me, 'VERIFY_DRIVER', 'DRIVER', id, note); return json(d);
    }
    if (op === 'POST reject' || op === 'POST suspend') {
      const reason = need(b, 'reason', LIMITS.reason), rej = op === 'POST reject';
      patchObject(d, { verificationStatus: rej ? 'REJECTED' : 'SUSPENDED', rejectionReason: reason, online: false });
      if (d.vehicle) d.vehicle.approved = false;
      log(me, rej ? 'REJECT_DRIVER' : 'SUSPEND_DRIVER', 'DRIVER', id, reason); return json(d);
    }
    if (op === 'PATCH women-verified') { const reason = need(b, 'reason', LIMITS.reason); if (typeof b.womenVerified !== 'boolean') invalid('womenVerified', 'Required.'); d.womenVerified = b.womenVerified as boolean; log(me, 'SET_WOMEN_VERIFIED', 'DRIVER', id, reason, { womenVerified: d.womenVerified }); return json(d); }
  }
  // 9.3
  if (r === 'GET /trips') {
    const st = q.get('status'), ot = enumParam(q, 'orderType', ['SINGLE', 'B2B_BATCH']), [f, t] = range(q);
    const l = allTrips(f, t).filter((x) => (!st || x.status === st) && (!ot || (ot === 'B2B_BATCH') === !!x.org) && (!q.get('search') || has(q.get('search'), x.id, driverOf(x.driver)?.phone, userOf(x.passenger).phone, PLACES[x.stops[0]!]!.address)));
    return page(l.map(tripSummary), q);
  }
  if ((m = /^\/trips\/([^/]+)(\/force-cancel)?$/.exec(path))) {
    const t = everything().find((x) => x.id === m![1]) ?? fail('RESOURCE_NOT_FOUND');
    if (method === 'GET' && !m[2]) return json(tripDetail(t));
    if (method === 'POST' && m[2]) {
      const reason = need(b, 'reason', LIMITS.reason, LIMITS.cancelReasonMin); if (isTerminal(t.status)) fail('INVALID_TRIP_TRANSITION');
      db.tripPatches[t.id] = { status: 'CANCELLED', at: new Date().toISOString(), reason, staffId: me.id, staffRole: me.role };
      log(me, 'FORCE_CANCEL_TRIP', 'TRIP', t.id, reason); return json(tripView(patched(t)));
    }
  }
  // 9.4
  if (r === 'GET /organizations') return page(db.orgs.filter((o) => has(q.get('search'), o.name, o.taxId, o.billingEmail)), q);
  if (r === 'POST /organizations') {
    const o: Organization = { id: uuid(), name: need(b, 'name', LIMITS.orgName), taxId: opt(b, 'taxId', LIMITS.taxId), billingEmail: needEmail(b, 'billingEmail'), contactPhone: opt(b, 'contactPhone', LIMITS.contactPhone), active: true, createdAt: new Date().toISOString() };
    if (o.taxId && db.orgs.some((x) => x.taxId === o.taxId)) invalid('taxId', 'Organization with this tax ID already exists.', 'DUPLICATE_TAX_ID');
    db.orgs.unshift(o); db.members[o.id] = []; log(me, 'CREATE_ORGANIZATION', 'ORGANIZATION', o.id, `Created organization ${o.name}`); return json(o, 201);
  }
  if ((m = /^\/organizations\/([^/]+)(?:\/(members|invoices)(?:\/([^/]+))?)?$/.exec(path))) {
    const o = db.orgs.find((x) => x.id === m![1]) ?? fail('RESOURCE_NOT_FOUND'), id = o.id, list = (db.members[id] ??= []);
    if (method === 'PATCH' && !m[2]) {
      const p: Partial<Organization> = { ...(b.name !== undefined && { name: need(b, 'name', LIMITS.orgName) }), ...(b.billingEmail !== undefined && { billingEmail: needEmail(b, 'billingEmail') }), ...(str(b, 'contactPhone') && { contactPhone: need(b, 'contactPhone', LIMITS.contactPhone) }), ...(typeof b.active === 'boolean' && { active: b.active }) };
      patchObject(o, p); log(me, 'UPDATE_ORGANIZATION', 'ORGANIZATION', id, 'Updated organization details'); return json(o);
    }
    if (m[2] === 'members') {
      if (method === 'GET') return json(settings.empty ? [] : list.map(member));
      if (method === 'POST') {
        const phone = normalizePhone(str(b, 'phone'));
        if (!phone || !db.settings.allowedKgPhonePrefixes.includes(phone.slice(4, 7))) return invalid('phone', 'Phone number must be a valid Kyrgyz mobile number.', 'INVALID_KG_PHONE');
        const u = db.users.find((x) => x.phone === phone && x.role === 'COMMUTER') ?? fail('RESOURCE_NOT_FOUND', `User not found for phone ${phone}`);
        if (list.includes(u.id)) invalid('phone', 'User is already a member of this organization.', 'ALREADY_MEMBER');
        list.push(u.id); db.memberSince[u.id] = now; log(me, 'ADD_ORGANIZATION_MEMBER', 'ORGANIZATION', id, `Added member ${u.id}`);
        return json(member(u.id), 201);
      }
      if (method === 'DELETE' && m[3]) { if (!list.includes(m[3])) fail('RESOURCE_NOT_FOUND'); db.members[id] = list.filter((x) => x !== m![3]); log(me, 'REMOVE_ORGANIZATION_MEMBER', 'ORGANIZATION', id, `Removed member ${m[3]}`); return none(); }
    }
    if (m[2] === 'invoices' && method === 'GET') {
      // Сервер выставляет отдельный счёт за каждую поездку, период — один день.
      const l = everything().filter((t) => t.org === id && t.status === 'COMPLETED').sort((a, z) => z.end - a.end);
      return page(l.map((t, i) => { const day = bishkekDate(t.end); return { invoiceId: t.id.replace(/^.{8}/, '99999999'), periodStart: day, periodEnd: day, tripCount: 1, totalAmountMinorUnits: t.amount, status: i > 9 ? 'PAID' : 'UNPAID' }; }), q);
    }
  }
  // 9.5
  if (path === '/entry-points' || (m = /^\/entry-points\/([^/]+)$/.exec(path))) {
    if (method === 'GET' && !m) return page(db.entryPoints.filter((p) => has(q.get('search'), p.nameEn, p.nameKy, p.address)), q);
    const p = m && (db.entryPoints.find((x) => x.id === m![1]) ?? fail('RESOURCE_NOT_FOUND'));
    if (method === 'DELETE' && p) { db.entryPoints = db.entryPoints.filter((x) => x !== p); log(me, 'DELETE_ENTRY_POINT', 'ENTRY_POINT', p.id, 'Soft-deleted EntryPoint'); return none(); }
    if (method === 'POST' || method === 'PATCH') {
      // PATCH на сервере требует полное тело, как и POST.
      if (typeof b.lat !== 'number') invalid('lat', 'Must not be null.');
      if (typeof b.lng !== 'number') invalid('lng', 'Must not be null.');
      const v: EntryPointBody = { nameEn: need(b, 'nameEn', LIMITS.entryPointName), nameKy: need(b, 'nameKy', LIMITS.entryPointName), address: need(b, 'address', LIMITS.address), lat: b.lat as number, lng: b.lng as number, barrierCode: opt(b, 'barrierCode', LIMITS.barrierCode), driverInstructionsEn: opt(b, 'driverInstructionsEn'), driverInstructionsKy: opt(b, 'driverInstructionsKy') };
      if (!inServiceArea(v)) fail('OUTSIDE_SERVICE_AREA');
      if (p) { patchObject(p, v); log(me, 'UPDATE_ENTRY_POINT', 'ENTRY_POINT', p.id, `Updated EntryPoint ${p.nameEn}`); return json(p); }
      const n: EntryPoint = { ...v, id: uuid(), createdAt: new Date().toISOString() }; db.entryPoints.unshift(n); log(me, 'CREATE_ENTRY_POINT', 'ENTRY_POINT', n.id, `Created EntryPoint ${n.nameEn}`); return json(n, 201);
    }
  }
  // 9.6
  if (r === 'GET /complaints') { const st = enumParam(q, 'status', COMPLAINT_STATUSES); return page(db.complaints.filter((c) => !st || c.status === st).sort((a, z) => z.createdAt.localeCompare(a.createdAt)), q); }
  if (method === 'PATCH' && (m = /^\/complaints\/([^/]+)$/.exec(path))) {
    const c = db.complaints.find((x) => x.id === m![1]) ?? fail('RESOURCE_NOT_FOUND');
    if (!COMPLAINT_STATUSES.includes(b.status as never)) invalid('status', 'Unknown status.');
    patchObject(c, { status: b.status as ComplaintView['status'], resolutionNote: need(b, 'resolutionNote', LIMITS.resolutionNote) });
    Object.assign(c, { resolvedByStaffId: me.id, updatedAt: new Date().toISOString() });
    log(me, 'RESOLVE_COMPLAINT', 'COMPLAINT', c.id, c.resolutionNote); return json(c);
  }
  if (method === 'POST' && (m = /^\/users\/([^/]+)\/(block|unblock)$/.exec(path))) {
    const u = db.users.find((x) => x.id === m![1]) ?? fail('RESOURCE_NOT_FOUND'), reason = need(b, 'reason', LIMITS.reason), block = m[2] === 'block';
    patchObject(u, { status: block ? 'BLOCKED' : 'ACTIVE' }); const d = db.drivers.find((x) => x.driverId === u.id); if (block && d) d.online = false;
    log(me, block ? 'BLOCK_USER' : 'UNBLOCK_USER', 'USER', u.id, reason); return none();
  }
  if (r === 'GET /audit-logs') {
    const [f, t] = range(q), a = q.get('actorId'), ac = q.get('action')?.toUpperCase(), tt = q.get('targetType')?.toUpperCase();
    return page(db.audit.filter((x) => { const at = Date.parse(x.createdAt); return at >= f && at <= t && (!a || x.staffId === a) && (!ac || x.action === ac) && (!tt || x.targetType === tt); }), q);
  }
  // 9.7
  if (method === 'GET' && path.startsWith('/analytics/')) {
    const [f, t] = range(q, true);
    if (path === '/analytics/summary') return json(summary(f, t));
    if (path === '/analytics/timeseries') { const g = enumParam(q, 'granularity', ['HOUR', 'DAY']); return json(settings.empty ? [] : timeseries(f, t, g ?? 'DAY')); }
    if (path === '/analytics/export') { const ds = enumParam(q, 'dataset', ['TRIPS', 'TELEMETRY']) ?? invalid('dataset', 'Required.'), fm = enumParam(q, 'format', ['CSV', 'PARQUET']) ?? 'CSV'; return exportFile(ds, fm, f, t); }
  }
  // 9.8
  if (r === 'GET /settings') return json(db.settings);
  if (r === 'PATCH /settings') {
    const rate = b.commissionRatePercent, pre = b.allowedKgPhonePrefixes;
    if (rate !== undefined && !(typeof rate === 'number' && rate >= LIMITS.commission[0] && rate <= LIMITS.commission[1])) fail('VALIDATION_ERROR', 'commissionRatePercent must be in [0, 50].');
    for (const [k, [min, max]] of [['dispatchOfferTimeoutSeconds', LIMITS.dispatch], ['quoteTtlSeconds', LIMITS.quoteTtl]] as const) if (b[k] !== undefined && !(Number.isInteger(b[k]) && (b[k] as number) >= min && (b[k] as number) <= max)) fail('VALIDATION_ERROR', `${k} must be in [${min}, ${max}].`);
    if (pre !== undefined && !(Array.isArray(pre) && pre.length && pre.every((x) => /^\d{3}$/.test(String(x))))) invalid('allowedKgPhonePrefixes', 'Must be 3-digit codes.');
    patchObject(db.settings, b); log(me, 'UPDATE_SYSTEM_SETTINGS', 'SYSTEM_SETTING', null, 'Updated system settings'); return json(db.settings);
  }
  if (r === 'GET /staff') return json(settings.empty ? [] : db.staff.map(publicStaff));
  if (r === 'POST /staff') {
    const email = needEmail(b, 'email').toLowerCase(), fullName = need(b, 'fullName', LIMITS.staffName), password = typeof b.temporaryPassword === 'string' ? b.temporaryPassword : '';
    if (b.role !== 'ADMIN' && b.role !== 'MANAGER') invalid('role', 'Must be MANAGER or ADMIN.');
    if (password.length < LIMITS.passwordMin || password.length > LIMITS.passwordMax) invalid('temporaryPassword', 'Length must be between 8 and 128.');
    if (db.staff.some((s) => s.email.toLowerCase() === email)) fail('VALIDATION_ERROR', 'Staff account with this email already exists.');
    const s: StaffRow = { id: uuid(), email, fullName, role: b.role as StaffRow['role'], status: 'ACTIVE', createdAt: new Date().toISOString(), password }; db.staff.push(s);
    log(me, 'CREATE_STAFF', 'STAFF', s.id, `Created staff account ${s.role}`); return json(publicStaff(s), 201);
  }
  if (method === 'PATCH' && (m = /^\/staff\/([^/]+)\/status$/.exec(path))) {
    const s = db.staff.find((x) => x.id === m![1]) ?? fail('RESOURCE_NOT_FOUND');
    if (b.status !== 'ACTIVE' && b.status !== 'SUSPENDED') invalid('status', 'Must be ACTIVE or SUSPENDED.');
    if (s.id === me.id && b.status === 'SUSPENDED') fail('FORBIDDEN', 'Cannot suspend own account');
    patchObject(s, { status: b.status as StaffRow['status'] }); log(me, 'UPDATE_STAFF_STATUS', 'STAFF', s.id, `Set staff status to ${s.status}`);
    if (s.status === 'SUSPENDED') for (const t of Object.values(db.refresh)) if (t.staffId === s.id) killFamily(t.family);
    return json(publicStaff(s));
  }
  return fail('RESOURCE_NOT_FOUND', `No route ${r}`);
}

export async function handle(method: string, url: string, h: Headers, body: string | null): Promise<Response> {
  const trace = requestId = h.get('X-Request-Id') ?? uuid();
  sync();
  try {
    const forced = settings.nextError;
    if (forced) { settings = { ...settings, nextError: null }; fail(forced, 'Forced by test mode', undefined, forced === 'RATE_LIMIT_EXCEEDED' ? 20 : undefined); }
    const u = new URL(url, 'http://mock');
    return await route(method, u.pathname, u.searchParams, h, body ? (JSON.parse(body) as Body) : {});
  } catch (e) {
    if (e instanceof Fail) return problem(e, trace);
    console.error(e);
    return problem(new Fail(500, 'INTERNAL_SERVER_ERROR', String(e)), trace);
  } finally { persist(); }
}
