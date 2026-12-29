import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import spec from '../docs/openapi-generated.json';
import { api } from '../src/api/endpoints';
import { ApiError, session, setTransport } from '../src/api/http';
import { COMPLAINT_CATEGORIES, LIMITS, type OrderType, type PaymentMethod, type TripStatus } from '../src/api/types';
import { uuid } from '../src/lib/util';
import { ENTRY_POINTS, PLACES } from '../src/mock/data';
import { handle, resetMock, snapshotTrack } from '../src/mock/server';

/**
 * Сверка со схемой бэкенда (docs/openapi-generated.json). Каждый запрос сайта и каждый ответ тестового сервера
 * проверяется целиком: адрес, поля, типы, перечисления, длины. Лишнее или пропущенное поле роняет тест.
 */
interface Schema {
  $ref?: string; type?: string; format?: string; enum?: string[]; pattern?: string; items?: Schema; properties?: Record<string, Schema>; required?: string[];
  maxLength?: number; minLength?: number; minimum?: number; maximum?: number; minItems?: number; maxItems?: number;
}
type Content = Record<string, { schema?: Schema }>;
interface Operation { requestBody?: { required?: boolean; content: Content }; responses: Record<string, { content?: Content }>; parameters?: { name: string; in: string }[] }
const paths = spec.paths as unknown as Record<string, Record<string, Operation>>;
const schemas = spec.components.schemas as unknown as Record<string, Schema>;

const FORMATS: Record<string, RegExp> = {
  uuid: /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i,
  'date-time': /^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(\.\d+)?Z$/,
};
/** strictKeys: в ответе должны быть все поля схемы, в запросе — только обязательные. */
function check(value: unknown, schema: Schema, at: string, strictKeys: boolean): string[] {
  if (schema.$ref) return check(value, schemas[schema.$ref.split('/').pop()!]!, at, strictKeys);
  if (value === null) return []; // схема не описывает, что может быть пустым
  const bad = (why: string) => [`${at}: ${why}, получено ${JSON.stringify(value)}`];
  switch (schema.type) {
    case 'object': {
      if (typeof value !== 'object' || Array.isArray(value)) return bad('нужен объект');
      const props = schema.properties ?? {}, own = value as Record<string, unknown>;
      return [
        ...Object.keys(own).filter((k) => !props[k]).map((k) => `${at}.${k}: такого поля в схеме нет`),
        ...(strictKeys ? Object.keys(props) : schema.required ?? []).filter((k) => own[k] === undefined).map((k) => `${at}.${k}: поле пропущено`),
        ...Object.entries(props).flatMap(([k, s]) => (own[k] === undefined ? [] : check(own[k], s, `${at}.${k}`, strictKeys))),
      ];
    }
    case 'array':
      if (!Array.isArray(value)) return bad('нужен список');
      if (value.length < (schema.minItems ?? 0) || value.length > (schema.maxItems ?? Infinity)) return bad('неверная длина списка');
      return value.flatMap((v, i) => check(v, schema.items!, `${at}[${i}]`, strictKeys));
    case 'string':
      if (typeof value !== 'string') return bad('нужна строка');
      if (schema.enum && !schema.enum.includes(value)) return bad(`нужно одно из ${schema.enum.join(', ')}`);
      if (schema.format && FORMATS[schema.format] && !FORMATS[schema.format]!.test(value)) return bad(`нужен ${schema.format}`);
      if (schema.pattern && !new RegExp(schema.pattern).test(value)) return bad(`не подходит под ${schema.pattern}`);
      return value.length < (schema.minLength ?? 0) || value.length > (schema.maxLength ?? Infinity) ? bad('неверная длина строки') : [];
    case 'integer':
      if (!Number.isInteger(value)) return bad('нужно целое число');
      return (value as number) < (schema.minimum ?? -Infinity) || (value as number) > (schema.maximum ?? Infinity) ? bad('число вне пределов') : [];
    case 'number': return typeof value === 'number' ? [] : bad('нужно число');
    case 'boolean': return typeof value === 'boolean' ? [] : bad('нужно true или false');
    default: return [`${at}: неизвестный тип ${schema.type}`];
  }
}
const schemaOf = (c?: Content) => Object.values(c ?? {})[0]?.schema;
/** Точный адрес важнее шаблона: /trips/active не должен попасть в /trips/{tripId}. */
function find(method: string, path: string): [string, Operation] | null {
  const hits = Object.keys(paths).filter((t) => paths[t]![method.toLowerCase()] && new RegExp(`^${t.replace(/[.]/g, '\\.').replace(/\{\w+\}/g, '[^/]+')}$`).test(`/api/v1${path}`));
  const best = hits.sort((a, b) => a.split('{').length - b.split('{').length)[0];
  return best ? [`${method} ${best}`, paths[best]![method.toLowerCase()]!] : null;
}

const covered = new Set<string>();
let problems: string[] = [];
const code = (p: Promise<unknown>) => p.then(() => 'OK', (e: ApiError) => e.code);

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] });
  resetMock(); session.clear(); problems = [];
  setTransport(async (url, init) => {
    const full = String(url).split('/api/v1')[1]!, [path, query = ''] = full.split('?') as [string, string?];
    const method = init?.method ?? 'GET', body = (init?.body as string | undefined) ?? null;
    const found = find(method, path);
    if (!found) { problems.push(`${method} ${path}: такого адреса в схеме нет`); return new Response(null, { status: 404 }); }
    const [name, op] = found;
    const known = (op.parameters ?? []).filter((p) => p.in === 'query').map((p) => p.name);
    for (const k of new URLSearchParams(query).keys()) if (!known.includes(k)) problems.push(`${name}: лишний параметр ${k}`);
    const res = await handle(method, full, new Headers(init?.headers), body);
    if (res.ok) {
      covered.add(name);
      const wanted = schemaOf(op.requestBody?.content);
      if (body && !wanted) problems.push(`${name}: тело не ожидается`);
      if (wanted && (body || op.requestBody!.required)) problems.push(...check(JSON.parse(body ?? 'null') ?? {}, wanted, `${name} запрос`, false));
      if (res.status !== 204) {
        const answer = op.responses[res.status], shape = schemaOf(answer?.content);
        if (!answer) problems.push(`${name}: ответа ${res.status} в схеме нет`);
        else if (shape && !shape.format) problems.push(...check(await res.clone().json(), shape, `${name} ответ`, true));
      }
    }
    return res;
  });
});
afterEach(() => { vi.useRealTimers(); });

const pass = (seconds: number) => vi.setSystemTime(Date.now() + seconds * 1000);
async function login(phone = '0700123456') { await api.requestOtp(phone); return api.verifyOtp({ phone, otpCode: '123456', role: 'COMMUTER' }); }
async function order(orderType: OrderType, paymentMethod: PaymentMethod, organizationId: string | null = null) {
  const [a, b] = [ENTRY_POINTS[0]!, PLACES[4]!], mid = PLACES[7]!;
  const at = (p: { lat: number; lng: number }, address: string, entryPointId: string | null = null) => ({ lat: p.lat, lng: p.lng, address, entryPointId });
  const quote = await api.quote({
    orderType, organizationId, womenOnly: false, carClass: null,
    stops: [
      { sequence: 0, type: 'PICKUP', ...at(a, 'A', a.id) },
      ...(orderType === 'B2B_BATCH' ? [{ sequence: 1, type: 'WAYPOINT_DROPOFF' as const, ...at(mid, 'M') }] : []),
      { sequence: orderType === 'B2B_BATCH' ? 2 : 1, type: 'DROPOFF', ...at(b, 'B') },
    ],
  });
  return api.createTrip({ quoteId: quote.quotes[0]!.quoteId, paymentMethod, comment: 'x' }, uuid());
}

describe('сверка со схемой бэкенда', () => {
  it('весь путь пассажира: каждый запрос и ответ совпадает со схемой', async () => {
    await login();
    await api.updateMe({ firstName: 'Aibek', lastName: 'Turgunov', preferredLocale: 'ky' });
    await api.me();
    await api.geoSearch('asanbay', { lat: 42.87, lng: 74.6 });
    await api.geoReverse({ lat: 42.8185, lng: 74.6288 }); await api.geoReverse({ lat: 42.9, lng: 74.5 });
    await api.entryPointsNearby({ lat: 42.8185, lng: 74.6288 });
    const page = await api.trips({ limit: 10 });
    for (const t of page.items) await api.trip(t.id);

    const trip = await order('SINGLE', 'MOCK_QR');
    const seen: TripStatus[] = [];
    const share = await api.share(trip.id);
    for (const [status, seconds] of [['SEARCHING_DRIVER', 1], ['DRIVER_ASSIGNED', 6], ['DRIVER_EN_ROUTE', 10], ['DRIVER_ARRIVED', 16], ['IN_PROGRESS', 10]] as const) {
      pass(seconds);
      const t = (await api.activeTrip())!;
      expect(t.status).toBe(status); seen.push(t.status);
      await api.track(share.token);
      if (status !== 'IN_PROGRESS') expect(await code(api.qrIntent(trip.id, uuid()))).toBe('INVALID_TRIP_TRANSITION');
    }
    // Оплата открывается в пути; после FAILED нужен новый qr-intent с новым ключом.
    const first = await api.qrIntent(trip.id, uuid());
    expect((await api.mockConfirm(first.paymentId, 'FAILED', uuid())).status).toBe('FAILED');
    const second = await api.qrIntent(trip.id, uuid());
    await api.mockConfirm(second.paymentId, 'SUCCESS', uuid());
    pass(60);
    const done = await api.trip(trip.id);
    expect(done).toMatchObject({ status: 'COMPLETED', paymentStatus: 'PAID', progressPercent: 100, myRatingSubmitted: false, shareTrip: null });
    expect(done.driver).toMatchObject({ phone: null, currentLocation: null });
    const { createdAt, assignedAt, arrivedAt, startedAt, completedAt } = done.timestamps;
    expect([createdAt, assignedAt, arrivedAt, startedAt, completedAt]).toEqual([createdAt, assignedAt, arrivedAt, startedAt, completedAt].sort());
    await api.track(share.token);
    await api.rate(trip.id, 5, 'ok');
    expect((await api.trip(trip.id)).myRatingSubmitted).toBe(true);
    for (const c of COMPLAINT_CATEGORIES) await api.complain(trip.id, c, 'Long enough text');
    pass(20 * 60); await api.me(); // токен истёк: проверяем и /auth/refresh
    await api.logout();
    expect(problems).toEqual([]);
  });

  it('бизнес-поездка: организация, отмена, ссылка', async () => {
    const user = await login();
    const trip = await order('B2B_BATCH', 'ORGANIZATION_INVOICE', user.organization!.id);
    expect(trip.organization).toEqual(user.organization);
    const old = await api.share(trip.id), fresh = await api.share(trip.id);
    expect(await code(api.track(old.token))).toBe('SHARE_LINK_REVOKED_OR_EXPIRED');
    expect(snapshotTrack(old.token)!.revoked).toBe(true); expect(snapshotTrack(fresh.token)!.revoked).toBe(false);
    await api.revokeShare(trip.id);
    expect(await code(api.track(fresh.token))).toBe('SHARE_LINK_REVOKED_OR_EXPIRED');
    expect(await code(api.cancelTrip(trip.id, ' '))).toBe('VALIDATION_ERROR');
    expect(await code(api.cancelTrip(trip.id, 'x'.repeat(LIMITS.cancelReason + 1)))).toBe('VALIDATION_ERROR');
    expect((await api.cancelTrip(trip.id, 'Plans changed')).timestamps.cancelledAt).not.toBeNull();
    expect(problems).toEqual([]);
  });

  it('наличные: после поездки водитель подтверждает оплату', async () => {
    await login();
    const trip = await order('SINGLE', 'CASH');
    pass(100); expect((await api.trip(trip.id)).paymentStatus).toBe('PENDING');
    pass(10); expect(await api.trip(trip.id)).toMatchObject({ status: 'COMPLETED', paymentStatus: 'PAID' });
    expect(problems).toEqual([]);
  });

  it('счёт организации не подходит обычной поездке', async () => {
    await login();
    expect(await code(order('SINGLE', 'ORGANIZATION_INVOICE'))).toBe('VALIDATION_ERROR');
  });

  it('пределы длины в сайте те же, что в схеме', () => {
    const of = (s: string, p: string) => schemas[s]!.properties![p]!;
    expect(LIMITS).toEqual({
      name: of('OtpVerifyRequest', 'firstName').maxLength, address: of('QuoteStopRequest', 'address').maxLength, comment: of('CreateTripRequest', 'comment').maxLength,
      cancelReason: of('CancelTripRequest', 'reason').maxLength, ratingComment: of('SubmitRatingRequest', 'comment').maxLength,
      complaintMin: of('CreateComplaintRequest', 'description').minLength, complaintMax: of('CreateComplaintRequest', 'description').maxLength,
    });
    for (const c of COMPLAINT_CATEGORIES) expect(c.length).toBeLessThanOrEqual(of('CreateComplaintRequest', 'category').maxLength!);
  });

  it('проверены все адреса, которыми пользуется сайт', () => {
    // Плитки пробок возвращают картинку, их сверяет только адрес.
    expect(paths['/api/v1/traffic/tiles/{z}/{x}/{y}.png']?.get).toBeDefined();
    expect([...covered].sort()).toHaveLength(Object.keys(api).length); // вместо trafficTile здесь /auth/refresh
  });
});
