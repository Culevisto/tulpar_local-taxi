import { beforeEach, describe, expect, it } from 'vitest';
import { api } from '../src/api/endpoints';
import { ApiError, jwtClaims, login, logout, parseRetryAfter, session, setTransport } from '../src/api/http';
import { DEFAULT_PREFIXES } from '../src/api/types';
import { TRIP } from '../src/mock/data';
import { expireAccessTokens, handle, LOCK, resetMock } from '../src/mock/server';

const log: { path: string; method: string; headers: Headers; body: string | null; init?: RequestInit }[] = [];
const code = (p: Promise<unknown>) => p.then(() => 'OK', (e: ApiError) => e.code);
const PASS = 'TulparDev123!', admin = () => login('admin@tulpar.kg', PASS), manager = () => login('ops@tulpar.kg', PASS);
const base = 'http://localhost:8080/api/v1/admin';
const range = () => [new Date(Date.now() - 10 * 86_400_000).toISOString(), new Date().toISOString()] as const;

beforeEach(() => {
  resetMock(); session.clear(); session.onLost(() => {}); log.length = 0;
  setTransport(async (url, init) => {
    expect(String(url).startsWith(base)).toBe(true);
    const path = String(url).slice(base.length), headers = new Headers(init?.headers), body = (init?.body as string) ?? null;
    log.push({ path, method: init?.method ?? 'GET', headers, body, init });
    return handle(init?.method ?? 'GET', path, headers, body);
  });
});

describe('вход и токены (1.4, 9.1)', () => {
  it('роли, audience, токены только в теле', async () => {
    expect((await admin()).role).toBe('ADMIN');
    expect(jwtClaims(session.accessToken()!)!.aud).toBe('tulpar-crm');
    expect(JSON.parse(log[0]!.body!)).toEqual({ email: 'admin@tulpar.kg', password: PASS });
    expect(log[0]!.init!.credentials).toBe('omit');
    const stored = [...Object.values({ ...localStorage }), ...Object.values({ ...sessionStorage })].join();
    expect(stored).not.toContain(session.accessToken()!);
    const rt = session.refreshToken(); await logout();
    expect(log.at(-1)).toMatchObject({ path: '/auth/logout', body: JSON.stringify({ refreshToken: rt }) });
    expect(session.me()).toBeNull();
  });
  it('выход с истёкшим токеном: сначала обновление, потом выход с Bearer', async () => {
    await admin(); const real = Date.now; Date.now = () => real() + 16 * 60_000;
    try { log.length = 0; await logout(); } finally { Date.now = real; }
    expect(log.map((x) => x.path)).toEqual(['/auth/refresh', '/auth/logout']); expect(log[1]!.headers.get('Authorization')).toMatch(/^Bearer /);
    await admin(); expect((await api.auditLogs({ action: 'STAFF_LOGOUT' })).items).toHaveLength(1);
  });
  it('чужой audience не принимается', async () => {
    const fake = `x.${btoa(JSON.stringify({ aud: 'tulpar-client' }))}.x`;
    setTransport(async () => Response.json({ accessToken: fake, refreshToken: 'r', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshTokenExpiresAt: '2099-01-01T00:00:00Z' }));
    expect(await code(admin())).toBe('FORBIDDEN'); expect(session.me()).toBeNull();
  });
  it('истёкший токен: одно обновление на несколько запросов, старый refresh отзывает вход', async () => {
    await admin(); const old = session.refreshToken()!; expireAccessTokens(); log.length = 0;
    await Promise.all([api.drivers({}), api.staff(), api.settings()]);
    expect(log.filter((x) => x.path === '/auth/refresh')).toHaveLength(1);
    expect(session.refreshToken()).not.toBe(old);
    await handle('POST', '/auth/refresh', new Headers(), JSON.stringify({ refreshToken: old }));
    let lost: unknown; session.onLost((r) => { lost = r; });
    expect(await code(api.drivers({}))).toBe('REFRESH_TOKEN_INVALID'); expect(lost).toBe('REFRESH_TOKEN_INVALID');
  });
  it('перебор пароля: 429 и Retry-After; дата в Retry-After тоже понятна', async () => {
    for (let i = 0; i < LOCK.attempts; i++) expect(await code(login('ops@tulpar.kg', 'x'))).toBe('INVALID_CREDENTIALS');
    const e = await login('ops@tulpar.kg', 'x').catch((x: ApiError) => x) as ApiError;
    expect(e.code).toBe('RATE_LIMIT_EXCEEDED'); expect(e.retryAt! - Date.now()).toBeGreaterThan(50_000);
    expect(await code(manager())).toBe('RATE_LIMIT_EXCEEDED');
    expect(parseRetryAfter('Fri, 18 Dec 2026 14:32:10 GMT')).toBe(Date.UTC(2026, 11, 18, 14, 32, 10));
  });
});

describe('роли (9.8)', () => {
  it('MANAGER получает 403 на настройки и сотрудников, остальное доступно', async () => {
    await manager();
    for (const p of [api.settings(), api.staff(), api.updateSettings({ quoteTtlSeconds: 1 })]) expect(await code(p)).toBe('FORBIDDEN');
    for (const p of [api.drivers({}), api.trips({}), api.organizations({}), api.entryPoints({}), api.complaints({}), api.auditLogs({}), api.summary(...range())]) expect(await code(p)).toBe('OK');
    expect(session.me()).not.toBeNull();
  });
  it('себя заблокировать нельзя, заблокированный сотрудник теряет доступ', async () => {
    const me = await admin(), ops = (await api.staff()).find((s) => s.email === 'ops@tulpar.kg')!;
    expect(await code(api.setStaffStatus(me.id, 'SUSPENDED'))).toBe('FORBIDDEN');
    await api.setStaffStatus(ops.id, 'SUSPENDED');
    expect(await code(manager())).toBe('ACCOUNT_BLOCKED');
  });
});

describe('CRM', () => {
  it('водитель: одобрение, отклонение, снятие с линии, womenVerified', async () => {
    await manager(); const [a, b] = (await api.drivers({ status: 'PENDING_VERIFICATION' })).items;
    await api.verifyDriver(a!.driverId, { approveVehicle: true, womenVerified: true });
    expect(await api.driver(a!.driverId)).toMatchObject({ verificationStatus: 'VERIFIED', womenVerified: true, vehicle: { approved: true } });
    expect(await code(api.rejectDriver(b!.driverId, ''))).toBe('VALIDATION_ERROR');
    await api.rejectDriver(b!.driverId, 'Bad photo'); await api.suspendDriver(a!.driverId, 'Complaints'); await api.setWomenVerified(a!.driverId, false, 'Request');
    expect(await api.driver(a!.driverId)).toMatchObject({ verificationStatus: 'SUSPENDED', online: false, womenVerified: false });
    expect((await api.auditLogs({ action: 'SUSPEND_DRIVER' })).items[0]).toMatchObject({ reason: 'Complaints', staffId: session.me()!.id });
  });
  it('отмена поездки: от 10 символов, один раз, состав ответа', async () => {
    await manager();
    expect(Object.keys(await api.trip(TRIP.active)).sort()).toEqual(['complaints', 'events', 'payment', 'ratings', 'trip']);
    const short = await api.forceCancel(TRIP.active, 'too short').catch((x: ApiError) => x) as ApiError;
    expect(short.fieldErrors[0]!.field).toBe('reason');
    await api.forceCancel(TRIP.active, 'Medical emergency'); const d = await api.trip(TRIP.active);
    expect(d.trip.status).toBe('CANCELLED'); expect(d.events.at(-1)).toMatchObject({ eventType: 'FORCE_CANCELLED', metadataJson: null }); expect(d.trip.timestamps.cancelledAt).not.toBeNull();
    expect(await code(api.forceCancel(TRIP.active, 'Medical emergency'))).toBe('INVALID_TRIP_TRANSITION');
  });
  it('курсор без повторов и пропусков, фильтры', async () => {
    await manager(); const [from, to] = range(); let cursor: string | null = null; const ids: string[] = [];
    do { const p: Awaited<ReturnType<typeof api.trips>> = await api.trips({ from, to, orderType: 'B2B_BATCH', limit: 7, cursor }); expect(p.items.every((x) => x.orderType === 'B2B_BATCH')).toBe(true); ids.push(...p.items.map((x) => x.id)); cursor = p.pageInfo.nextCursor; } while (cursor);
    expect(new Set(ids).size).toBe(ids.length); expect(ids.length).toBeGreaterThan(7);
  });
  it('организация: участники приходят массивом, телефон проверяется', async () => {
    await admin(); await api.createOrganization({ name: 'Test', billingEmail: 'a@b.kg', taxId: '77' }); const id = (await api.organizations({ search: 'Test' })).items[0]!.id;
    expect(await api.members(id)).toEqual([]);
    await api.addMember(id, '0700 12-34-56'); const [m] = await api.members(id); expect(m!.phone).toBe('+996700123456');
    const twice = await api.addMember(id, '0700123456').catch((x: ApiError) => x) as ApiError; expect(twice).toMatchObject({ code: 'VALIDATION_ERROR', fieldErrors: [{ field: 'phone', code: 'ALREADY_MEMBER' }] });
    const dup = await api.createOrganization({ name: 'X', billingEmail: 'a@b.kg', taxId: '77' }).catch((x: ApiError) => x) as ApiError; expect(dup.fieldErrors[0]!.code).toBe('DUPLICATE_TAX_ID');
    await api.updateOrganization(id, { active: false }); expect((await api.organizations({ search: 'Test' })).items[0]).toMatchObject({ name: 'Test', billingEmail: 'a@b.kg', active: false });
    expect(await code(api.addMember(id, '0123456789'))).toBe('INVALID_KG_PHONE'); expect(await code(api.addMember(id, '0700999999'))).toBe('RESOURCE_NOT_FOUND');
    await api.updateSettings({ allowedKgPhonePrefixes: DEFAULT_PREFIXES.filter((x) => x !== '700') });
    expect(await code(api.addMember(id, '0700654321'))).toBe('INVALID_KG_PHONE');
    await api.removeMember(id, m!.userId); expect(await api.members(id)).toEqual([]);
  });
  it('точки входа, жалобы, блокировка', async () => {
    await admin();
    const n = { nameEn: 'A', nameKy: 'Б', address: 'C', lat: 42.87, lng: 74.6, barrierCode: null, driverInstructionsEn: null, driverInstructionsKy: 'Б' };
    expect(await code(api.createEntryPoint({ ...n, lat: 43.2 }))).toBe('OUTSIDE_SERVICE_AREA');
    const p = await api.createEntryPoint(n); await api.updateEntryPoint(p.id, { ...n, address: 'D' });
    expect((await api.entryPoints({ search: 'gate 2' })).items).toHaveLength(1);
    expect((await api.entryPoints({})).items.find((x) => x.id === p.id)!.address).toBe('D');
    await api.deleteEntryPoint(p.id); expect((await api.entryPoints({})).items.some((x) => x.id === p.id)).toBe(false);
    const c = (await api.complaints({ status: 'OPEN' })).items[0]!; expect(await code(api.updateComplaint(c.id, { status: 'IN_REVIEW', resolutionNote: ' ' }))).toBe('VALIDATION_ERROR'); await api.updateComplaint(c.id, { status: 'RESOLVED', resolutionNote: 'ok' }); await api.blockUser(c.reportedUserId!, 'Safety');
    expect((await api.complaints({ status: 'RESOLVED' })).items.find((x) => x.id === c.id)).toMatchObject({ resolutionNote: 'ok', resolvedByStaffId: session.me()!.id });
  });
  it('пределы настроек как на сервере', async () => {
    await admin();
    for (const b of [{ commissionRatePercent: 50.1 }, { dispatchOfferTimeoutSeconds: 4 }, { dispatchOfferTimeoutSeconds: 121 }, { quoteTtlSeconds: 59 }, { quoteTtlSeconds: 1801 }, { allowedKgPhonePrefixes: [] }]) expect(await code(api.updateSettings(b))).toBe('VALIDATION_ERROR');
    expect(await code(api.updateSettings({ commissionRatePercent: 50, dispatchOfferTimeoutSeconds: 5, quoteTtlSeconds: 1800 }))).toBe('OK');
  });
  it('неожиданный вид списка — понятная ошибка, а не падение', async () => {
    await admin(); const real = session.accessToken();
    setTransport(async () => Response.json({ items: [] })); expect(real).toBeTruthy();
    expect(await code(api.staff())).toBe('UNKNOWN'); expect(await code(api.trips({}))).toBe('UNKNOWN');
  });
});
