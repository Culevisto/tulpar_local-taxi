// @vitest-environment node
import { parquetReadObjects } from 'hyparquet';
import { expect, it } from 'vitest';
import { api } from '../src/api/endpoints';
import { login, setTransport } from '../src/api/http';
import { handle } from '../src/mock/server';

const admin = () => login('admin@tulpar.kg', 'TulparDev123!');
const range = () => [new Date(Date.now() - 10 * 86_400_000).toISOString(), new Date().toISOString()] as const;
setTransport((url, init) => handle(init?.method ?? 'GET', String(url).split('/api/v1/admin')[1]!, new Headers(init?.headers), (init?.body as string) ?? null));

it('аналитика: массив точек, суммы целые и сходятся; CSV snake_case, Parquet camelCase', async () => {
  await admin(); const r = range(), s = await api.summary(...r);
  for (const g of ['HOUR', 'DAY'] as const) { const t = await api.timeseries(r[0], r[1], g); expect(Array.isArray(t)).toBe(true); expect(t.reduce((a, x) => a + x.revenueMinorUnits, 0)).toBe(s.grossMerchandiseValueMinorUnits); expect(t.reduce((a, x) => a + x.tripsCompleted, 0)).toBe(s.completedTrips); expect(t.every((x) => Number.isInteger(x.revenueMinorUnits))).toBe(true); }
  const csv = await (await api.export('TRIPS', 'CSV', ...r)).blob.text(); expect(csv.startsWith('trip_id,')).toBe(true); expect(csv.trim().split('\n')).toHaveLength(s.totalTrips + 1);
  const pq = await api.export('TRIPS', 'PARQUET', ...r); expect(pq.filename).toMatch(/^tulpar_trips_\d{4}-\d\d\.parquet$/);
  const rows = await parquetReadObjects({ file: await new Response(pq.blob).arrayBuffer() }); expect(rows).toHaveLength(s.totalTrips); expect(rows[0]).toHaveProperty('tripId');
});
