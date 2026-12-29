// @vitest-environment node
/**
 * Сверка с сервером: каждый запрос админки и каждый ответ тестового сервера сравниваются со схемой бэкенда.
 * Когда бэкенд изменится, замените contract/openapi-generated.json и запустите `npm test`: тест покажет, что разошлось.
 */
import { beforeAll, expect, it } from 'vitest';
import { api } from '../src/api/endpoints';
import { login, logout, refreshAccessToken, setTransport } from '../src/api/http';
import { AUDIT_ACTIONS } from '../src/api/types';
import { TRIP } from '../src/mock/data';
import { handle, resetMock } from '../src/mock/server';
import { paths, PREFIX, watch } from './schema';

const problems: string[] = [], used = new Set<string>();
const admin = () => login('admin@tulpar.kg', 'TulparDev123!');

beforeAll(async () => {
  resetMock();
  setTransport(watch((input, init) => {
    const url = new URL(String(input));
    return handle(init?.method ?? 'GET', url.pathname.slice(PREFIX.length) + url.search, new Headers(init?.headers), (init?.body as string) ?? null);
  }, problems, used));
});

it('все запросы и ответы совпадают со схемой бэкенда', async () => {
  const from = new Date(Date.now() - 5 * 86_400_000).toISOString(), to = new Date().toISOString();
  await admin(); await refreshAccessToken();
  const drivers = (await api.drivers({ status: 'PENDING_VERIFICATION', womenVerified: 'false', search: 'a' })).items, id = drivers[0]!.driverId;
  for (const status of ['UNSUBMITTED', 'REJECTED', 'SUSPENDED', 'VERIFIED']) for (const d of (await api.drivers({ status })).items.slice(0, 3)) await api.driver(d.driverId);
  await api.verifyDriver(id, { approveVehicle: true, womenVerified: true, note: 'ok' }); await api.setWomenVerified(id, false, 'Request'); await api.suspendDriver(id, 'Complaints'); await api.rejectDriver(drivers[1]!.driverId, 'Bad photo');
  await api.trips({ status: 'COMPLETED', orderType: 'SINGLE', from, to, search: 'a' }); const next = (await api.trips({})).pageInfo.nextCursor; await api.trips({ cursor: next });
  for (const t of Object.values(TRIP)) await api.trip(t);
  await api.forceCancel(TRIP.active, 'Medical emergency'); await api.trip(TRIP.active);
  await api.createOrganization({ name: 'Osh Trade', billingEmail: 'pay@osh.example', taxId: '1', contactPhone: '+996312000000' });
  const org = (await api.organizations({ search: 'Osh Trade' })).items[0]!.id; await api.updateOrganization(org, { name: 'Osh', active: false });
  await api.addMember(org, '+996700123456'); const m = (await api.members(org))[0]!; await api.removeMember(org, m.userId);
  for (const o of (await api.organizations({})).items) await api.invoices(o.id, {});
  const point = { nameEn: 'A', nameKy: 'Б', address: 'C', lat: 42.87, lng: 74.6, barrierCode: null, driverInstructionsEn: 'x', driverInstructionsKy: null };
  const p = await api.createEntryPoint(point); await api.updateEntryPoint(p.id, { ...point, address: 'D' }); await api.entryPoints({ search: 'A' }); await api.deleteEntryPoint(p.id);
  for (const c of (await api.complaints({})).items) await api.updateComplaint(c.id, { status: 'IN_REVIEW', resolutionNote: 'Checking' }); await api.complaints({ status: 'OPEN' });
  await api.blockUser(m.userId, 'Fraud'); await api.unblockUser(m.userId, 'Mistake');
  await api.summary(from, to); await api.timeseries(from, to, 'HOUR'); await api.timeseries(from, to, 'DAY'); await api.export('TRIPS', 'CSV', from, to); await api.export('TELEMETRY', 'PARQUET', from, to);
  await api.settings(); await api.updateSettings({ commissionRatePercent: 3.5 });
  await api.createStaff({ email: 'new@tulpar.kg', fullName: 'New', role: 'MANAGER', temporaryPassword: 'Secret123!' }); const s = (await api.staff()).find((x) => x.email === 'new@tulpar.kg')!; await api.setStaffStatus(s.id, 'SUSPENDED');
  const me = await admin(); const log = await api.auditLogs({ actorId: me.id, from, to }); await api.auditLogs({ action: 'BLOCK_USER', targetType: 'USER' });
  expect(log.items.every((a) => AUDIT_ACTIONS[a.targetType]!.includes(a.action))).toBe(true);
  await logout();
  expect([...new Set(problems)]).toEqual([]);
});

it('админка использует все адреса /admin из схемы', () => {
  const all = Object.entries(paths).filter(([p]) => p.startsWith(PREFIX)).flatMap(([p, o]) => Object.keys(o).map((m) => `${m.toUpperCase()} ${p.slice(PREFIX.length)}`));
  expect(all.filter((x) => !used.has(x))).toEqual([]);
});
