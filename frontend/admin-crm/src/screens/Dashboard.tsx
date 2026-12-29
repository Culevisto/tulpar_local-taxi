import { useQuery } from '@tanstack/react-query';
import { Car, Clock, Coins, Database, Download, Navigation, Wallet, XCircle, type LucideIcon } from 'lucide-react';
import { useMemo, useState } from 'react';
import { api } from '../api/endpoints';
import { toApiError } from '../api/http';
import { LIMITS, type AnalyticsSummary, type Dataset, type ExportFormat, type Granularity, type TimeseriesPoint } from '../api/types';
import { useI18n } from '../i18n';
import { useAction } from '../lib/hooks';
import { addDays, bishkekDate, dayEnd, dayStart, fillBuckets, formatDateTime, formatMoney, saveFile, serverNow } from '../lib/util';
import { ChartCard, type Point } from '../ui/charts';
import { cx, ErrorBox, PageHead, RefreshButton, Segmented, Skeleton, Spinner, useToast } from '../ui/ui';

type Range = 'today' | '7d' | '30d' | 'custom';
const DAY = 86_400_000;
const minutes = (s: number) => (s / 60).toFixed(2);
/** Разница с прошлым периодом в процентах. null — сравнивать не с чем. */
export const deltaPercent = (cur?: number | null, prev?: number | null) => (cur == null || !prev ? null : ((cur - prev) / prev) * 100);

/** Сервер присылает количества, долю отмен и число незавершённых поездок считаем сами. */
export const cancelRate = (s?: AnalyticsSummary) => (s?.totalTrips ? (s.cancelledTrips / s.totalTrips) * 100 : null);
/** Если завершённых поездок нет, сервер присылает ошибку 0, хотя считать её не по чему. */
const etaError = (s?: AnalyticsSummary) => (s?.completedTrips ? s.averageEtaErrorSeconds : null);
const unfinished = (s: AnalyticsSummary) => Math.max(0, s.totalTrips - s.completedTrips - s.cancelledTrips - s.noDriverFoundTrips);

export function Dashboard() {
  const { t } = useI18n();
  const toast = useToast();
  const [range, setRange] = useState<Range>('7d'), [now, setNow] = useState(serverNow);
  const today = bishkekDate(now);
  const [from, setFrom] = useState(addDays(today, -6)), [to, setTo] = useState(today);
  const [wanted, setGranularity] = useState<Granularity>('DAY'), [dataset, setDataset] = useState<Dataset>('TRIPS');

  const start = range === 'today' ? today : range === '7d' ? addDays(today, -6) : range === '30d' ? addDays(today, -29) : from;
  const endDate = range === 'custom' ? to : today;
  const days = (Date.parse(endDate) - Date.parse(start)) / DAY + 1;
  const problem = !start || !endDate || !(days >= 1) ? t.dash.badRange : days > LIMITS.analyticsDays ? t.dash.bigRange : null;
  const granularity: Granularity = days > 7 ? 'DAY' : range === 'today' ? 'HOUR' : wanted;
  // Конец периода не позже текущего момента, чтобы прошлый период сравнивался с такой же частью дня.
  const fromIso = problem ? '' : dayStart(start), toIso = problem ? '' : new Date(Math.min(Date.parse(dayEnd(endDate)), Math.max(now, Date.parse(fromIso) + 1000))).toISOString();
  const back = (iso: string) => new Date(Date.parse(iso) - days * DAY).toISOString();

  const enabled = !problem;
  const sum = useQuery({ queryKey: ['summary', fromIso, toIso], queryFn: ({ signal }) => api.summary(fromIso, toIso, signal), enabled });
  const prev = useQuery({ queryKey: ['summary-prev', fromIso, toIso], queryFn: ({ signal }) => api.summary(back(fromIso), back(toIso), signal), enabled });
  const series = useQuery({ queryKey: ['timeseries', fromIso, toIso, granularity], queryFn: ({ signal }) => api.timeseries(fromIso, toIso, granularity, signal), enabled });
  const exp = useAction(async (f: ExportFormat) => { const r = await api.export(dataset, f, fromIso, toIso); saveFile(r.blob, r.filename); return r.filename; }, (name) => toast(`${t.dash.exported}: ${String(name)}`));
  const [format, setFormat] = useState<ExportFormat>('CSV');

  const s = sum.data, p = prev.isPlaceholderData ? undefined : prev.data;
  const kpis: { label: string; icon: LucideIcon; color: string; val: string; hint?: string; get?(x?: AnalyticsSummary): number | null | undefined; lowerIsBetter?: boolean }[] = [
    { label: t.dash.active, icon: Navigation, color: 'text-brand', val: s ? String(unfinished(s)) : '—', hint: t.dash.activeHint },
    { label: t.dash.drivers, icon: Car, color: 'text-accent', val: String(s?.activeDriversOnlineNow ?? '—'), hint: t.dash.now },
    { label: t.dash.revenue, icon: Wallet, color: 'text-success', val: formatMoney(s?.grossMerchandiseValueMinorUnits, s?.currency), get: (x) => x?.grossMerchandiseValueMinorUnits },
    { label: t.dash.commission, icon: Coins, color: 'text-success', val: formatMoney(s?.platformCommissionMinorUnits, s?.currency), get: (x) => x?.platformCommissionMinorUnits },
    { label: t.dash.cancel, icon: XCircle, color: 'text-warning', val: cancelRate(s) === null ? '—' : `${cancelRate(s)!.toFixed(1)}%`, get: cancelRate, lowerIsBetter: true },
    { label: t.dash.eta, icon: Clock, color: 'text-brand', val: etaError(s) == null ? '—' : `${minutes(etaError(s)!)} ${t.dash.min}`, get: etaError, lowerIsBetter: true },
  ];
  const points = useMemo(() => {
    const filled = series.data?.length ? fillBuckets(series.data, fromIso, toIso, granularity) : [];
    const make = (get: (x: TimeseriesPoint) => number | null, note?: (x: TimeseriesPoint) => string): Point[] => filled.map((x) => {
      const full = formatDateTime(x.bucketStart, 'ky'), dm = full.slice(0, 5), hm = full.slice(-5);
      return { label: granularity === 'DAY' ? dm : days <= 1 ? hm : `${dm} ${hm}`, full: granularity === 'DAY' ? full.slice(0, 10) : full, value: get(x), note: note?.(x) };
    });
    return { trips: make((x) => x.tripsCompleted + x.tripsCancelled, (x) => `${x.tripsCompleted} ${t.dash.completed} · ${x.tripsCancelled} ${t.dash.cancelled}`), revenue: make((x) => x.revenueMinorUnits), eta: make((x) => (x.avgEtaErrorSeconds == null || !x.tripsCompleted ? null : x.avgEtaErrorSeconds / 60)) };
  }, [series.data, fromIso, toIso, granularity, days, t]);
  const som = (v: number) => { const k = Math.round(v / 100); return k >= 10_000 ? `${Math.round(k / 1000)}k` : k >= 1000 ? `${(k / 1000).toFixed(1)}k` : String(k); };
  const pick = (r: Range) => { setNow(serverNow()); setRange(r); };
  const refresh = () => { setNow(serverNow()); void sum.refetch(); void prev.refetch(); void series.refetch(); };
  const runExport = (f: ExportFormat) => { setFormat(f); void exp.run(f); };

  return (
    <div className="space-y-5">
      <PageHead title={t.dash.title} sub={t.dash.sub}>
        <Segmented label={t.dash.custom} value={range} onChange={pick} options={[{ value: 'today', label: t.dash.today }, { value: '7d', label: t.dash.d7 }, { value: '30d', label: t.dash.d30 }, { value: 'custom', label: t.dash.custom }]} />
        <Segmented label={t.dash.time} value={granularity} onChange={setGranularity} options={[{ value: 'HOUR', label: t.dash.hour, disabled: days > 7, title: days > 7 ? t.dash.hourLimit : undefined }, { value: 'DAY', label: t.dash.day, disabled: range === 'today' }]} />
        <RefreshButton busy={sum.isFetching || series.isFetching} onClick={refresh} />
      </PageHead>
      <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
        <div className="flex flex-wrap items-center gap-2">
          {range === 'custom' && <><label className="flex items-center gap-1.5 text-muted font-semibold">{t.common.from}<input type="date" className="filter text-txt" value={from} max={today} onChange={(e) => setFrom(e.target.value)} /></label><label className="flex items-center gap-1.5 text-muted font-semibold">{t.common.to}<input type="date" className="filter text-txt" value={to} max={today} onChange={(e) => setTo(e.target.value)} /></label></>}
          {problem && <span role="alert" className="text-danger font-semibold">{problem}</span>}
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <select className="filter" aria-label={t.dash.dataset} value={dataset} onChange={(e) => setDataset(e.target.value as Dataset)}><option>TRIPS</option><option>TELEMETRY</option></select>
          <button type="button" title={t.dash.exportHint} disabled={exp.busy || !!problem} onClick={() => runExport('CSV')} className="btn-tool">{exp.busy && format === 'CSV' ? <Spinner className="w-3.5 h-3.5" /> : <Download className="w-3.5 h-3.5" />}{t.dash.exportCsv}</button>
          <button type="button" title={t.dash.exportHint} disabled={exp.busy || !!problem} onClick={() => runExport('PARQUET')} className="btn-tool hover:border-accent">{exp.busy && format === 'PARQUET' ? <Spinner className="w-3.5 h-3.5" /> : <Database className="w-3.5 h-3.5" />}{t.dash.exportParquet}</button>
        </div>
      </div>
      {exp.error && <ErrorBox error={exp.error} onRetry={() => void exp.run(format)} />}
      {sum.error && <ErrorBox error={toApiError(sum.error)} onRetry={() => void sum.refetch()} />}
      {(s || (!sum.error && !problem)) && <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 2xl:grid-cols-6 gap-3">
        {kpis.map((k) => {
          const d = k.get ? deltaPercent(k.get(s), k.get(p)) : null;
          const good = d !== null && (k.lowerIsBetter ? d <= 0 : d >= 0);
          return (
            <div key={k.label} className="card p-4 space-y-2">
              <div className="flex items-center justify-between text-xs text-muted font-medium"><span>{k.label}</span><k.icon className={cx('w-4 h-4', k.color)} /></div>
              {s ? <div className="tabular-mono text-xl font-bold">{k.val}</div> : <Skeleton className="h-7" />}
              <div className={cx('text-[11px] font-semibold', d === null ? 'text-muted' : good ? 'text-success' : 'text-danger')}>{!k.get ? k.hint : d === null ? '—' : `${d > 0 ? '+' : ''}${d.toFixed(1)}% ${t.dash.vsPrev}`}</div>
            </div>
          );
        })}
      </div>}
      {series.error && <ErrorBox error={toApiError(series.error)} onRetry={() => void series.refetch()} />}
      {series.data ? <>
        <div className="grid grid-cols-1 lg:grid-cols-3 gap-4">
          <ChartCard className="lg:col-span-2 min-w-0" title={t.dash.chartTrips} kind="area" color="var(--brand-teal)" points={points.trips} format={(v) => String(Math.round(v))} minMax={4} height={240} />
          <ChartCard className="min-w-0" title={t.dash.chartEta} kind="line" color="var(--accent-blue)" points={points.eta} format={(v) => `${v.toFixed(2)} ${t.dash.min}`} axis={(v) => String(+v.toFixed(2))} height={240} />
        </div>
        <ChartCard title={t.dash.chartRevenue} kind="bar" color="var(--brand-teal)" points={points.revenue} format={(v) => formatMoney(v)} axis={som} height={224} />
      </> : !series.error && !problem && <><Skeleton className="h-72" /><Skeleton className="h-64" /></>}
    </div>
  );
}
