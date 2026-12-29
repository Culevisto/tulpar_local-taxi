// @vitest-environment node
/**
 * Проверка админки на НАСТОЯЩЕМ сервере, запущенном на этом компьютере в профиле dev: `npm run test:live`.
 * Проходит по всем адресам /admin и сверяет каждый ответ со схемой. В обычный `npm test` не входит.
 * Пишет в базу: создаёт организацию, сотрудника и точку входа с пометкой E2E, водителя Bermet приостанавливает и возвращает.
 */
import { beforeAll, describe, expect, it } from 'vitest';
import { api } from '../src/api/endpoints';
import { ApiError, login, logout, refreshAccessToken, setTransport } from '../src/api/http';
import { AUDIT_ACTIONS, isTerminal } from '../src/api/types';
import { config } from '../src/config';
import { PREFIX, watch } from './schema';

const problems: string[] = [], used = new Set<string>(), nulls = new Set<string>();
const MARK = `E2E ${Date.now()}`, BERMET = '99999999-9999-4999-8999-999999999902', RIDER = '+996700123456';
const from = new Date(Date.now() - 30 * 86_400_000).toISOString(), to = () => new Date(Date.now() + 60_000).toISOString();
/** Код ошибки и коды полей, которыми ответил сервер. */
const fails = async (p: Promise<unknown>) => {
  try { await p; } catch (e) { if (e instanceof ApiError) return [e.status, e.code, ...e.fieldErrors.map((f) => `${f.field}:${f.code}`)].join(' ') + (process.env.VERBOSE ? ` «${e.message}»` : ''); throw e; }
  return 'нет ошибки';
};
const seen = (v: unknown, at: string): void => {
  if (v === null) nulls.add(at);
  else if (Array.isArray(v)) v.forEach((x) => seen(x, `${at}[]`));
  else if (typeof v === 'object') for (const [k, x] of Object.entries(v!)) seen(x, `${at}.${k}`);
};

describe.skipIf(import.meta.env.MODE !== 'live')('настоящий сервер', () => {
  beforeAll(async () => {
    if (!['localhost', '127.0.0.1'].includes(new URL(config.apiBaseUrl).hostname)) throw new Error('Только для сервера на этом компьютере (localhost)');
    setTransport(watch(async (input, init) => {
      const res = await fetch(input, init);
      if (process.env.VERBOSE && res.ok && res.headers.get('content-type')?.includes('json')) seen(await res.clone().json(), `${init?.method ?? 'GET'} ${new URL(String(input)).pathname.slice(PREFIX.length).replace(/[0-9a-f-]{36}/g, '*')}`);
      return res;
    }, problems, used));
    await login('admin@tulpar.kg', 'TulparDev123!');
  });

  it('вход, обновление токена и выход', async () => {
    await refreshAccessToken();
    expect((await api.settings()).commissionRatePercent).toBeTypeOf('number');
  });

  it('водители', async () => {
    const list = (await api.drivers({})).items;
    expect(list.map((d) => d.driverId)).toContain(BERMET);
    for (const d of list) await api.driver(d.driverId);
    await api.setWomenVerified(BERMET, false, MARK); await api.rejectDriver(BERMET, MARK); await api.suspendDriver(BERMET, MARK);
    expect(await api.driver(BERMET)).toMatchObject({ verificationStatus: 'SUSPENDED', rejectionReason: MARK, womenVerified: false, online: false });
    await api.verifyDriver(BERMET, { approveVehicle: true, womenVerified: true, note: MARK });
    expect(await api.driver(BERMET)).toMatchObject({ verificationStatus: 'VERIFIED', rejectionReason: null, womenVerified: true, vehicle: { approved: true } });
  });

  it('поездки', async () => {
    for (let cursor: string | null = null; ;) {
      const p = await api.trips({ from, to: to(), limit: 2, cursor });
      for (const t of p.items) {
        const d = await api.trip(t.id);
        if (isTerminal(d.trip.status)) expect(await fails(api.forceCancel(t.id, 'Already finished trip'))).toContain('409 INVALID_TRIP_TRANSITION');
        if (process.env.VERBOSE) console.log(d.trip.status, d.events.map((e) => `${e.eventType}(${e.fromStatus}>${e.toStatus},${e.actorRole},${e.metadataJson})`).join(' '), JSON.stringify(d.payment), JSON.stringify(d.ratings), JSON.stringify(d.complaints));
      }
      if (!p.pageInfo.hasNext) break;
      cursor = p.pageInfo.nextCursor;
    }
    expect(await fails(api.trip(MISSING))).toContain('404 RESOURCE_NOT_FOUND');
    expect(await fails(api.forceCancel(MISSING, 'short'))).toContain('400 VALIDATION_ERROR reason:');
  });

  it('организации', async () => {
    const taxId = String(Date.now()), body = { name: MARK, billingEmail: 'e2e@tulpar.example', taxId, contactPhone: '+996555000111' };
    await api.createOrganization(body);
    const org = (await api.organizations({ search: MARK })).items[0]!;
    expect(await fails(api.createOrganization(body))).toContain('taxId:DUPLICATE_TAX_ID');
    await api.updateOrganization(org.id, { name: `${MARK} LLC`, billingEmail: org.billingEmail, contactPhone: '+996555000222', active: false });
    expect(await api.members(org.id)).toEqual([]);
    expect(await fails(api.addMember(org.id, '+996700999888'))).toContain('404 RESOURCE_NOT_FOUND');
    expect(await fails(api.addMember(org.id, RIDER))).toContain('phone:ALREADY_MEMBER');
    expect(await fails(api.addMember(org.id, '+79001234567'))).toContain('INVALID_KG_PHONE');
    const all = (await api.organizations({})).items;
    for (const o of all) await api.invoices(o.id, {});
    const seeded = all.find((o) => o.taxId === '09876543210987');
    const member = seeded && (await api.members(seeded.id)).find((m) => m.phone === '+996700654321');
    if (seeded && member) {
      await api.removeMember(seeded.id, member.userId); await api.addMember(seeded.id, member.phone);
      await api.blockUser(member.userId, MARK); await api.unblockUser(member.userId, MARK);
    }
  });

  it('точки входа', async () => {
    const point = { nameEn: MARK, nameKy: MARK, address: 'Chuy 1', lat: 42.87, lng: 74.6, barrierCode: '1#', driverInstructionsEn: 'x', driverInstructionsKy: null };
    const p = await api.createEntryPoint(point);
    expect(await api.updateEntryPoint(p.id, { ...point, barrierCode: null })).toMatchObject({ barrierCode: null });
    expect(await fails(api.createEntryPoint({ ...point, lat: 40.5, lng: 72.8 }))).toContain('OUTSIDE_SERVICE_AREA');
    expect((await api.entryPoints({ search: MARK })).items).toHaveLength(1);
    await api.deleteEntryPoint(p.id);
    expect((await api.entryPoints({ search: MARK })).items).toHaveLength(0);
  });

  it('жалобы', async () => {
    for (const c of (await api.complaints({})).items.slice(0, 1)) { await api.updateComplaint(c.id, { status: 'IN_REVIEW', resolutionNote: MARK }); await api.updateComplaint(c.id, { status: c.status, resolutionNote: c.resolutionNote || MARK }); }
    expect(await fails(api.updateComplaint(MISSING, { status: 'RESOLVED', resolutionNote: 'x' }))).toContain('404');
  });

  it('аналитика и выгрузка', async () => {
    const s = await api.summary(from, to());
    expect(s.currency).toBe('KGS');
    await api.timeseries(from, to(), 'HOUR'); await api.timeseries(from, to(), 'DAY');
    for (const d of ['TRIPS', 'TELEMETRY'] as const) for (const f of ['CSV', 'PARQUET'] as const) {
      const { blob, filename } = await api.export(d, f, from, to());
      expect(filename.endsWith(f.toLowerCase())).toBe(true);
      expect(f === 'PARQUET' ? (await blob.text()).slice(0, 4) : (await blob.text()).split('\n')[0]).toMatch(f === 'PARQUET' ? 'PAR1' : /trip_id/);
      if (process.env.VERBOSE) console.log(filename, blob.size, blob.type);
    }
    expect(await fails(api.summary('2024-01-01T00:00:00Z', to()))).toContain('400 VALIDATION_ERROR');
  });

  it('настройки и сотрудники', async () => {
    const s = await api.settings();
    await api.updateSettings({ commissionRatePercent: 4.25 });
    expect((await api.settings()).commissionRatePercent).toBe(4.25);
    await api.updateSettings(s);
    expect(await api.settings()).toEqual(s);
    expect(await fails(api.updateSettings({ commissionRatePercent: 51 }))).toContain('400 VALIDATION_ERROR');
    const staff = { email: `e2e${Date.now()}@tulpar.kg`, fullName: MARK, role: 'MANAGER' as const, temporaryPassword: 'Temporary123!' };
    await api.createStaff(staff);
    expect(await fails(api.createStaff(staff))).toContain('400 VALIDATION_ERROR');
    const list = await api.staff(), mine = list.find((x) => x.email === staff.email)!, me = list.find((x) => x.email === 'admin@tulpar.kg')!;
    await api.setStaffStatus(mine.id, 'SUSPENDED');
    expect(await fails(api.setStaffStatus(me.id, 'SUSPENDED'))).toMatch(/^4\d\d/);
  });

  it('журнал знает все действия', async () => {
    const log = (await api.auditLogs({ from, to: to(), limit: 100 })).items;
    expect(log.filter((a) => !AUDIT_ACTIONS[a.targetType]?.includes(a.action)).map((a) => `${a.targetType} ${a.action}`)).toEqual([]);
    if (process.env.VERBOSE) for (const a of new Map(log.map((x) => [x.action, x])).values()) console.log(a.action, '|', a.targetType, a.targetId, '|', a.reason, '|', a.metadata, '|', a.requestId);
  });

  it('менеджеру закрыты разделы администратора', async () => {
    await logout(); await login('ops@tulpar.kg', 'TulparDev123!');
    expect(await fails(api.settings())).toContain('403 FORBIDDEN'); expect(await fails(api.staff())).toContain('403 FORBIDDEN');
    await api.auditLogs({}); await logout();
  });

  it('все ответы совпали со схемой', () => {
    if (process.env.VERBOSE) console.log([...nulls].sort().join('\n'));
    expect([...new Set(problems)]).toEqual([]);
  });
});
const MISSING = '00000000-0000-4000-8000-000000000000';
