import { ApiError, rawRequest, request } from './http';
import type {
  AnalyticsSummary, AuditLog, ComplaintPatch, ComplaintView, CreateOrganizationBody, CreateStaffBody, CursorPage, Dataset,
  DriverAdminDetail, DriverAdminSummary, EntryPoint, EntryPointBody, ExportFormat, Granularity, Invoice, Organization,
  OrganizationMember, Settings, StaffSummary, TimeseriesPoint, TripAdminDetail, TripSummaryView, UpdateOrganizationBody, VerifyDriverBody,
} from './types';

type Q = Record<string, string | number | boolean | null | undefined>;
export const qs = (q: Q) => {
  const p = new URLSearchParams();
  for (const [k, v] of Object.entries(q)) if (v !== null && v !== undefined && v !== '') p.set(k, String(v));
  const s = p.toString();
  return s ? `?${s}` : '';
};
const e = encodeURIComponent;
export const PAGE = 20;

async function page<T>(path: string, q: Q, signal?: AbortSignal): Promise<CursorPage<T>> {
  const r = await request<CursorPage<T>>(path + qs({ limit: PAGE, ...q }), { signal });
  if (!Array.isArray(r?.items) || !r.pageInfo) throw new ApiError(200, 'UNKNOWN', `${path}: CursorPage expected`);
  return r;
}
/** Раздел 1.5: эти списки приходят обычным массивом, без CursorPage. */
async function list<T>(path: string, signal?: AbortSignal): Promise<T[]> {
  const r = await request<T[]>(path, { signal });
  if (!Array.isArray(r)) throw new ApiError(200, 'UNKNOWN', `${path}: array expected`);
  return r;
}
const post = (path: string, body?: unknown) => request<unknown>(path, { method: 'POST', body });
const patch = (path: string, body: unknown) => request<unknown>(path, { method: 'PATCH', body });
const del = (path: string) => request<unknown>(path, { method: 'DELETE' });

export const api = {
  // 9.2
  drivers: (q: Q, s?: AbortSignal) => page<DriverAdminSummary>('/drivers', q, s),
  driver: (id: string, signal?: AbortSignal) => request<DriverAdminDetail>(`/drivers/${e(id)}`, { signal }),
  verifyDriver: (id: string, b: VerifyDriverBody) => post(`/drivers/${e(id)}/verify`, b),
  rejectDriver: (id: string, reason: string) => post(`/drivers/${e(id)}/reject`, { reason }),
  suspendDriver: (id: string, reason: string) => post(`/drivers/${e(id)}/suspend`, { reason }),
  setWomenVerified: (id: string, womenVerified: boolean, reason: string) => patch(`/drivers/${e(id)}/women-verified`, { womenVerified, reason }),
  // 9.3
  trips: (q: Q, s?: AbortSignal) => page<TripSummaryView>('/trips', q, s),
  trip: (id: string, signal?: AbortSignal) => request<TripAdminDetail>(`/trips/${e(id)}`, { signal }),
  forceCancel: (id: string, reason: string) => post(`/trips/${e(id)}/force-cancel`, { reason }),
  // 9.4
  organizations: (q: Q, s?: AbortSignal) => page<Organization>('/organizations', q, s),
  createOrganization: (b: CreateOrganizationBody) => post('/organizations', b),
  updateOrganization: (id: string, b: UpdateOrganizationBody) => patch(`/organizations/${e(id)}`, b),
  members: (id: string, s?: AbortSignal) => list<OrganizationMember>(`/organizations/${e(id)}/members`, s),
  addMember: (id: string, phone: string) => post(`/organizations/${e(id)}/members`, { phone }),
  removeMember: (id: string, userId: string) => del(`/organizations/${e(id)}/members/${e(userId)}`),
  invoices: (id: string, q: Q, s?: AbortSignal) => page<Invoice>(`/organizations/${e(id)}/invoices`, q, s),
  // 9.5
  entryPoints: (q: Q, s?: AbortSignal) => page<EntryPoint>('/entry-points', q, s),
  createEntryPoint: (b: EntryPointBody) => request<EntryPoint>('/entry-points', { method: 'POST', body: b }),
  updateEntryPoint: (id: string, b: EntryPointBody) => request<EntryPoint>(`/entry-points/${e(id)}`, { method: 'PATCH', body: b }),
  deleteEntryPoint: (id: string) => del(`/entry-points/${e(id)}`),
  // 9.6
  complaints: (q: Q, s?: AbortSignal) => page<ComplaintView>('/complaints', q, s),
  updateComplaint: (id: string, b: ComplaintPatch) => patch(`/complaints/${e(id)}`, b),
  blockUser: (id: string, reason: string) => post(`/users/${e(id)}/block`, { reason }),
  unblockUser: (id: string, reason: string) => post(`/users/${e(id)}/unblock`, { reason }),
  auditLogs: (q: Q, s?: AbortSignal) => page<AuditLog>('/audit-logs', q, s),
  // 9.7
  summary: (from: string, to: string, signal?: AbortSignal) => request<AnalyticsSummary>('/analytics/summary' + qs({ from, to }), { signal }),
  timeseries: (from: string, to: string, granularity: Granularity, s?: AbortSignal) => list<TimeseriesPoint>('/analytics/timeseries' + qs({ from, to, granularity }), s),
  async export(dataset: Dataset, format: ExportFormat, from: string, to: string): Promise<{ blob: Blob; filename: string }> {
    const res = await rawRequest('/analytics/export' + qs({ dataset, format, from, to }), { timeoutMs: 180_000 });
    const m = /filename="?([^";]+)"?/i.exec(res.headers.get('Content-Disposition') ?? '');
    const name = `tulpar_${dataset.toLowerCase()}_${from.slice(0, 10)}_${to.slice(0, 10)}.${format.toLowerCase()}`;
    return { blob: await res.blob(), filename: m?.[1]?.replace(/[\\/]/g, '_') ?? name };
  },
  // 9.8, только ADMIN
  settings: (signal?: AbortSignal) => request<Settings>('/settings', { signal }),
  updateSettings: (b: Partial<Settings>) => patch('/settings', b),
  staff: (s?: AbortSignal) => list<StaffSummary>('/staff', s),
  createStaff: (b: CreateStaffBody) => post('/staff', b),
  setStaffStatus: (id: string, status: 'ACTIVE' | 'SUSPENDED') => patch(`/staff/${e(id)}/status`, { status }),
};
