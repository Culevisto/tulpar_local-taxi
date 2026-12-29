import { beforeEach, describe, expect, it } from 'vitest';
import { api } from '../src/api/endpoints';
import { ApiError, session, setTransport } from '../src/api/http';
import type { QuoteRequest } from '../src/api/types';
import { uuid } from '../src/lib/util';
import { expireAccessTokens, handle, resetMock } from '../src/mock/server';

const log: { path: string; headers: Headers }[] = [];
const code = (p: Promise<unknown>) => p.then(() => 'OK', (e: ApiError) => e.code);
const quoteBody = (extra: Partial<QuoteRequest> = {}): QuoteRequest => ({
  orderType: 'SINGLE', organizationId: null, womenOnly: false, carClass: null,
  stops: [
    { sequence: 0, type: 'PICKUP', lat: 42.81842, lng: 74.62891, address: 'A', entryPointId: '55555555-5555-4555-8555-555555555501' },
    { sequence: 1, type: 'DROPOFF', lat: 42.87592, lng: 74.60371, address: 'B', entryPointId: null },
  ], ...extra,
});
async function login(phone = '0700123456') { await api.requestOtp(phone); return api.verifyOtp({ phone, otpCode: '123456', role: 'COMMUTER' }); }

beforeEach(() => {
  resetMock(); session.clear(); log.length = 0;
  setTransport(async (url, init) => {
    const path = String(url).split('/api/v1')[1]!, headers = new Headers(init?.headers);
    log.push({ path, headers });
    return handle(init?.method ?? 'GET', path, headers, (init?.body as string) ?? null);
  });
});

describe('вход и токены', () => {
  it('новому пользователю нужны имя и фамилия', async () => {
    const r = await api.requestOtp('0555 24 08 90');
    expect(r.isExistingUser).toBe(false);
    expect(await code(api.verifyOtp({ phone: r.normalizedPhone, otpCode: '123456', role: 'COMMUTER' }))).toBe('VALIDATION_ERROR');
    expect((await api.verifyOtp({ phone: r.normalizedPhone, otpCode: '123456', role: 'COMMUTER', firstName: 'A', lastName: 'B' })).gender).toBe('UNSPECIFIED');
  });
  it('повторный запрос кода раньше 60 секунд: 429 и Retry-After', async () => {
    await api.requestOtp('0700123456');
    const e = await api.requestOtp('0700123456').catch((x: ApiError) => x) as ApiError;
    expect(e.code).toBe('RATE_LIMIT_EXCEEDED'); expect(e.retryAfterSeconds).toBeGreaterThan(50);
  });
  it('истёкший accessToken: ровно одно обновление на несколько запросов', async () => {
    await login(); expireAccessTokens(); log.length = 0;
    await Promise.all([api.me(), api.trips({}), api.activeTrip()]);
    expect(log.filter((x) => x.path === '/auth/refresh')).toHaveLength(1);
  });
  it('повтор старого refreshToken отзывает вход', async () => {
    await login(); const old = session.refreshToken()!;
    expireAccessTokens(); await api.me();
    localStorage.setItem('tulpar.refreshToken', old); expireAccessTokens();
    let lost = ''; session.onLost((r) => { lost = r; });
    expect(await code(api.me())).toBe('REFRESH_TOKEN_INVALID');
    expect(lost).toBe('REFRESH_TOKEN_INVALID'); expect(session.hasRefreshToken()).toBe(false);
  });
  it('accessToken не попадает в хранилище; заголовки на месте', async () => {
    await login(); await api.me();
    const h = log[log.length - 1]!.headers, token = h.get('Authorization')!.slice(7);
    expect(Object.keys(localStorage).filter((k) => !k.startsWith('tulpar.mock')).some((k) => localStorage.getItem(k)!.includes(token))).toBe(false);
    expect(h.get('Accept-Language')).toBe('en'); expect(h.get('X-Request-Id')).toMatch(/^[0-9a-f-]{36}$/);
  });
});

describe('цена и заказ', () => {
  it('4 класса, сумма равна разбивке', async () => {
    await login(); const q = await api.quote(quoteBody());
    expect(q.quotes).toHaveLength(4);
    for (const x of q.quotes) { expect(Object.values(x.breakdown).reduce((a, b) => a + b)).toBe(x.totalAmountMinorUnits); expect(Number.isInteger(x.totalAmountMinorUnits)).toBe(true); }
  });
  it('правила: женщины-водители, организация, зона', async () => {
    await login();
    expect(await code(api.quote(quoteBody({ womenOnly: true })))).toBe('WOMEN_OPTION_NOT_ELIGIBLE');
    expect(await code(api.quote(quoteBody({ orderType: 'B2B_BATCH' })))).toBe('VALIDATION_ERROR');
    const far = quoteBody(); far.stops[1]!.lat = 43.06;
    expect(await code(api.quote(far))).toBe('OUTSIDE_SERVICE_AREA');
  });
  it('Idempotency-Key: повтор не создаёт вторую поездку', async () => {
    await login(); const q = await api.quote(quoteBody()), key = uuid(), body = { quoteId: q.quotes[0]!.quoteId, paymentMethod: 'CASH' as const };
    const a = await api.createTrip(body, key), b = await api.createTrip(body, key);
    expect(b.id).toBe(a.id);
    expect(await code(api.createTrip({ ...body, paymentMethod: 'MOCK_QR' }, key))).toBe('IDEMPOTENCY_CONFLICT');
    expect(await code(api.createTrip(body, uuid()))).toBe('ACTIVE_TRIP_ALREADY_EXISTS');
    expect(await code(api.createTrip(body, 'x'))).toBe('VALIDATION_ERROR');
  });
  it('история листается курсором без повторов', async () => {
    await login(); const a = await api.trips({ limit: 10 }), b = await api.trips({ limit: 10, cursor: a.pageInfo.nextCursor });
    expect(new Set([...a.items, ...b.items].map((x) => x.id)).size).toBe(14); expect(b.pageInfo.hasNext).toBe(false);
    expect(await api.activeTrip()).toBeNull();
  });
});
