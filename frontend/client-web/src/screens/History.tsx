import { ChevronRight, Route as RouteIcon } from 'lucide-react';
import { useCallback, useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { api } from '../api/endpoints';
import { toApiError, type ApiError } from '../api/http';
import { isTerminal, type TripDto, type TripStatus, type TripSummaryDto } from '../api/types';
import { useI18n } from '../i18n';
import { formatDateTime, formatMoney } from '../lib/util';
import { ComplaintForm, RateForm } from '../modals/modals';
import { cx, Dialog, EmptyState, ErrorBox, Pill, Row, Skeleton, Spinner, statusTone } from '../ui/ui';
import { barrier } from './AddressField';

type Filter = 'ALL' | 'COMPLETED' | 'CANCELLED' | 'NO_DRIVER_FOUND' | 'B2B_BATCH';
const PAGE = 10;

export function History() {
  const { t, lang } = useI18n();
  const nav = useNavigate();
  const [filter, setFilter] = useState<Filter>('ALL');
  const [items, setItems] = useState<TripSummaryDto[] | null>(null);
  const [cursor, setCursor] = useState<string | null>(null);
  const [more, setMore] = useState(false);
  const [error, setError] = useState<ApiError | null>(null);
  const [open, setOpen] = useState<string | null>(null);
  const run = useRef(0);
  // В контракте у GET /trips есть только фильтр status, поэтому B2B отбираем среди загруженных.
  const status: TripStatus | undefined = filter === 'ALL' || filter === 'B2B_BATCH' ? undefined : filter;

  const load = useCallback(async (from: string | null) => {
    const mine = from ? run.current : ++run.current;
    setError(null);
    if (from) setMore(true); else { setItems(null); setCursor(null); setMore(false); }
    try {
      const page = await api.trips({ status, cursor: from, limit: PAGE });
      if (mine !== run.current) return;
      setItems((old) => (from && old ? [...old, ...page.items] : page.items));
      setCursor(page.pageInfo.hasNext ? page.pageInfo.nextCursor : null);
    } catch (e) { if (mine === run.current) setError(toApiError(e)); }
    if (mine === run.current) setMore(false);
  }, [status]);
  useEffect(() => { void load(null); }, [load]);

  const shown = filter === 'B2B_BATCH' ? items?.filter((x) => x.orderType === 'B2B_BATCH') : items;
  const filters: [Filter, string][] = [['ALL', t.history.all], ['COMPLETED', t.history.completed], ['CANCELLED', t.history.cancelled], ['NO_DRIVER_FOUND', t.history.noDriver], ['B2B_BATCH', t.history.b2b]];

  return (
    <div className="flex-1 max-w-6xl w-full mx-auto px-4 sm:px-6 py-8 space-y-6">
      <div><h1 className="text-2xl font-bold tracking-tight">{t.history.title}</h1><p className="text-sm text-muted">{t.history.subtitle}</p></div>
      <div className="flex flex-wrap items-center gap-2">
        {filters.map(([k, label]) => <button key={k} type="button" aria-pressed={filter === k} onClick={() => setFilter(k)} className={cx('px-3.5 py-1.5 rounded-full text-xs font-semibold border transition-colors', filter === k ? 'bg-brand text-white border-brand' : 'bg-surface border-bordercol text-muted hover:text-txt')}>{label}</button>)}
      </div>

      {!shown ? (error ? <ErrorBox error={error} onRetry={() => void load(null)} /> : <div aria-busy className="bg-surface border border-bordercol rounded-card p-4 space-y-3">{[1, 2, 3, 4].map((n) => <Skeleton key={n} className="h-16" />)}</div>)
        : !shown.length && !cursor ? (
          filter === 'ALL' ? <EmptyState icon={<RouteIcon className="w-6 h-6" />} title={t.history.emptyTitle} desc={t.history.emptyDesc}><button type="button" onClick={() => nav('/')} className="btn-primary px-5 py-2.5 text-sm mx-auto">{t.history.emptyCta}</button></EmptyState>
            : <EmptyState icon={<RouteIcon className="w-6 h-6" />} title={t.history.emptyFilter} />
        ) : (
          <div className="bg-surface border border-bordercol rounded-card overflow-hidden">
            {!shown.length && <p className="p-6 text-sm text-muted text-center">{t.history.emptyFilterB2b}</p>}
            <ul className="divide-y divide-bordercol">
              {shown.map((x) => (
                  <li key={x.id}>
                    <button type="button" onClick={() => (isTerminal(x.status) ? setOpen(x.id) : nav('/active'))} className="w-full text-left p-4 hover:bg-elevated/60 transition-colors flex flex-col sm:flex-row sm:items-center justify-between gap-3">
                      <span className="space-y-1 min-w-0 block w-full">
                        <span className="flex items-center flex-wrap gap-2">
                          <span className="tabular-mono text-xs font-bold text-muted">{x.id.slice(0, 8)}</span>
                          <Pill className={statusTone(x.status)}>{x.status}</Pill>
                          {x.orderType === 'B2B_BATCH' && <Pill className="bg-accent/10 text-accent">B2B_BATCH</Pill>}
                          <Pill>{x.carClass}</Pill>
                        </span>
                        <span className="block text-sm font-semibold truncate">{x.pickupAddress} → {x.finalDropoffAddress}</span>
                        <span className="block text-xs text-muted">{formatDateTime(x.createdAt, lang)}</span>
                      </span>
                      <span className="flex items-center justify-between sm:justify-end gap-3 shrink-0">
                        <span className={cx('tabular-mono text-base font-bold', (x.status === 'CANCELLED' || x.status === 'NO_DRIVER_FOUND') && 'text-muted line-through decoration-1')}>{formatMoney(x.lockedFareMinorUnits, x.currency)}</span>
                        <ChevronRight className="w-4 h-4 text-muted" />
                      </span>
                    </button>
                  </li>
              ))}
            </ul>
            {error && <div className="p-3"><ErrorBox error={error} onRetry={() => void load(cursor)} /></div>}
            {cursor && <div className="p-3 bg-elevated/40 border-t border-bordercol flex justify-center"><button type="button" disabled={more} onClick={() => void load(cursor)} className="btn-ghost !bg-surface px-4 py-1.5 min-w-28">{more ? <Spinner /> : t.history.loadMore}</button></div>}
          </div>
        )}
      {open && <Receipt id={open} onClose={() => setOpen(null)} />}
    </div>
  );
}

function Receipt({ id, onClose }: { id: string; onClose(): void }) {
  const { t, lang } = useI18n();
  const [trip, setTrip] = useState<TripDto | null>(null);
  const [error, setError] = useState<ApiError | null>(null);
  const load = useCallback(() => { setError(null); api.trip(id).then(setTrip).catch((e) => setError(toApiError(e))); }, [id]);
  useEffect(load, [load]);
  const codes = trip?.stops.filter((s) => s.barrierCode) ?? [];
  return (
    <Dialog side title={t.history.receipt} onClose={onClose}>
      {error && <ErrorBox error={error} onRetry={load} />}
      {!trip ? !error && <div className="space-y-3" aria-busy><Skeleton className="h-36" /><Skeleton className="h-28" /></div> : (
        <div className="space-y-5">
          <div className="p-4 rounded-[12px] bg-elevated border border-bordercol space-y-2 text-xs">
            <Row label={t.history.tripId}><span className="tabular-mono font-bold break-all">{trip.id}</span></Row>
            <Row label={t.history.date}>{formatDateTime(trip.timestamps.createdAt, lang)}</Row>
            {trip.timestamps.completedAt && <Row label={t.history.finished}>{formatDateTime(trip.timestamps.completedAt, lang)}</Row>}
            <Row label={t.status[trip.status]}><Pill className={statusTone(trip.status)}>{trip.status}</Pill></Row>
            <Row label={t.history.carClass}>{trip.carClass}</Row>
            {trip.organization && <Row label={t.profile.organization}><b>{trip.organization.name}</b></Row>}
            {trip.driver && <Row label={t.history.driver}><b>{trip.driver.firstName}</b></Row>}
            {trip.driver?.vehicle?.plateNumber && <Row label={t.history.plate}><span className="tabular-mono font-bold">{trip.driver.vehicle.plateNumber}</span></Row>}
            {!!codes.length && <Row label={t.history.barrier}><span className="tabular-mono font-bold text-accent">{codes.map((s) => barrier(s.barrierCode!)).join(', ')}</span></Row>}
            <Row label={t.history.payment}>{trip.paymentMethod}{trip.status === 'COMPLETED' ? ` · ${t.active.paymentStatus[trip.paymentStatus]}` : ''}</Row>
          </div>
          <ol className="space-y-1.5 text-xs">{trip.stops.map((s, i) => <li key={s.id} className="flex gap-2"><span className="tabular-mono text-brand font-bold">{i + 1}</span><span>{s.address}</span></li>)}</ol>
          {trip.status === 'COMPLETED' && (
            <div className="p-4 rounded-[12px] bg-elevated border border-bordercol flex justify-between text-sm font-bold"><span>{t.booking.total}</span><span className="tabular-mono">{formatMoney(trip.lockedFareMinorUnits, trip.currency)}</span></div>
          )}
          {trip.status === 'COMPLETED' && <div className="space-y-2"><div className="text-xs font-bold uppercase tracking-wider text-muted">{t.rate.title}</div><RateForm tripId={trip.id} already={trip.myRatingSubmitted} /></div>}
          <ComplaintForm tripId={trip.id} />
        </div>
      )}
    </Dialog>
  );
}
