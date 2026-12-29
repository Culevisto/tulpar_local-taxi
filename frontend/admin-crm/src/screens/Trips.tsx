import { useQuery } from '@tanstack/react-query';
import { AlertOctagon } from 'lucide-react';
import { useState } from 'react';
import { Link, Outlet, useNavigate, useParams } from 'react-router-dom';
import { api } from '../api/endpoints';
import { toApiError } from '../api/http';
import { isTerminal, LIMITS, TRIP_STATUSES, type OrderType, type TripStatus } from '../api/types';
import { useI18n } from '../i18n';
import { useDebounced, usePages } from '../lib/hooks';
import { dayEnd, dayStart, decodePolyline, formatDateTime, formatMoney, searchText } from '../lib/util';
import { MapView, type MapPin } from '../map/MapView';
import { PersonCard, ReasonDialog, Staffer } from '../ui/dialogs';
import { complaintTone, CopyId, Dialog, ErrorBox, Id, JsonFacts, PagedTable, PageHead, Pill, Raw, RefreshButton, Row, Segmented, Skeleton, tripTone } from '../ui/ui';

const km = (m: number) => `${(m / 1000).toFixed(1)} km`;

export function Trips() {
  const { t, lang } = useI18n();
  const nav = useNavigate();
  const [orderType, setType] = useState<OrderType | 'ALL'>('ALL'), [status, setStatus] = useState<TripStatus | ''>('');
  const [from, setFrom] = useState(''), [to, setTo] = useState(''), [text, setText] = useState('');
  const search = useDebounced(searchText(text)), bad = !!from && !!to && from > to;
  const pages = usePages(['trips', orderType, status, from, to, search],
    (cursor, s) => api.trips({ status, orderType: orderType === 'ALL' ? '' : orderType, from: dayStart(from), to: dayEnd(to), search, cursor }, s), { enabled: !bad, refetchInterval: 20_000 });
  return (
    <div className="space-y-4">
      <PageHead title={t.trips.title} sub={t.trips.sub}>
        <input type="search" className="filter w-48" placeholder={t.trips.search} aria-label={t.trips.search} value={text} onChange={(e) => setText(e.target.value)} />
        <Segmented label={t.trips.colMode} value={orderType} onChange={setType} options={[{ value: 'ALL', label: t.common.all }, { value: 'SINGLE', label: 'SINGLE' }, { value: 'B2B_BATCH', label: 'B2B_BATCH' }]} />
        <RefreshButton busy={pages.isFetching} onClick={() => void pages.refetch()} />
      </PageHead>
      <div className="flex flex-wrap items-center gap-2 text-xs">
        <select className="filter" aria-label={t.common.status} value={status} onChange={(e) => setStatus(e.target.value as TripStatus | '')}><option value="">{t.trips.allStatuses}</option>{TRIP_STATUSES.map((s) => <option key={s}>{s}</option>)}</select>
        <label className="flex items-center gap-1.5 text-muted font-semibold">{t.trips.from}<input type="date" className="filter text-txt" value={from} onChange={(e) => setFrom(e.target.value)} /></label>
        <label className="flex items-center gap-1.5 text-muted font-semibold">{t.trips.to}<input type="date" className="filter text-txt" value={to} onChange={(e) => setTo(e.target.value)} /></label>
        {(status || from || to || text || orderType !== 'ALL') && <button type="button" className="text-muted font-semibold underline" onClick={() => { setStatus(''); setFrom(''); setTo(''); setText(''); setType('ALL'); }}>{t.common.reset}</button>}
        {bad && <span role="alert" className="text-danger font-semibold">{t.dash.badRange}</span>}
      </div>
      <PagedTable pages={pages} empty={t.trips.empty} filtered rowKey={(r) => r.id} onRow={(r) => nav(`/trips/${r.id}`)} cols={[
        { head: t.trips.colId, cell: (r) => <Id id={r.id} className="text-accent" /> },
        { head: t.trips.colMode, cell: (r) => <Pill>{r.orderType}</Pill> },
        { head: t.trips.colRoute, cell: (r) => <><div className="font-semibold">{r.pickupAddress} → {r.finalDropoffAddress}</div><div className="tabular-mono text-[11px] text-muted">{formatDateTime(r.createdAt, lang)}</div></> },
        { head: t.trips.colClass, cell: (r) => r.carClass },
        { head: t.trips.colProgress, cell: (r) => <Pill tone={tripTone(r.status)}>{r.status}</Pill> },
        { head: t.trips.colAmount, cell: (r) => <span className="tabular-mono font-bold whitespace-nowrap">{formatMoney(r.lockedFareMinorUnits, r.currency)}</span> },
      ]} />
      <Outlet />
    </div>
  );
}

export function TripDrawer() {
  const { t, lang } = useI18n();
  const id = useParams().tripId!;
  const nav = useNavigate();
  const [cancel, setCancel] = useState(false);
  const q = useQuery({ queryKey: ['trip', id], queryFn: ({ signal }) => api.trip(id, signal), refetchInterval: (s) => (s.state.data && isTerminal(s.state.data.trip.status) ? false : 15_000), placeholderData: undefined });
  const d = q.data, tr = d?.trip, stops = [...(tr?.stops ?? [])].sort((a, b) => a.sequence - b.sequence);
  const pins: MapPin[] = stops.map((s, i) => ({ lat: s.lat, lng: s.lng, kind: i === stops.length - 1 ? 'end' : undefined }));
  if (tr?.driver?.currentLocation) pins.push({ ...tr.driver.currentLocation, kind: 'car' });
  const p = d?.payment;
  return (
    <Dialog side title={tr ? `${tr.status}${!isTerminal(tr.status) ? ` (${Math.round(tr.progressPercent)}%)` : ''}` : t.common.loading} over={<>{id.slice(-8)}{tr && ` · ${tr.orderType} · ${tr.carClass}`}<CopyId id={id} /></>} onClose={() => nav('/trips')}>
      {q.error && <ErrorBox error={toApiError(q.error)} onRetry={() => void q.refetch()} />}
      {!d || !tr ? !q.error && <><Skeleton className="h-44" /><Skeleton className="h-20" /><Skeleton className="h-40" /></> : <>
        {pins.length > 0 && <div className="h-44 rounded-card overflow-hidden border border-bordercol"><MapView pins={pins} route={decodePolyline(tr.routePolyline)} /></div>}
        <div className="box">
          <div className="caption">{t.trips.payment}</div>
          <Row label={t.trips.method}>{tr.paymentMethod}</Row>
          <Row label={t.trips.fare}><span className="tabular-mono text-brand">{formatMoney(tr.lockedFareMinorUnits, tr.currency)}</span></Row>
          {p && p.amountMinorUnits !== tr.lockedFareMinorUnits && <Row label={t.trips.amount}><span className="tabular-mono">{formatMoney(p.amountMinorUnits, p.currency)}</span></Row>}
          <Row label={t.trips.payStatus}>{p?.status ?? tr.paymentStatus}</Row>
          {p?.paidAt && <Row label={t.trips.paidAt}>{formatDateTime(p.paidAt, lang)}</Row>}
        </div>
        <div className="box">
          <Row label={t.trips.created}>{formatDateTime(tr.timestamps.createdAt, lang)}</Row>
          <Row label={t.trips.distance}><span className="tabular-mono">{km(tr.coveredDistanceMeters)} / {km(tr.plannedDistanceMeters)}</span></Row>
          {tr.womenOnly && <Pill tone="women">WOMEN</Pill>}
        </div>
        {stops.length > 0 && <section className="space-y-2"><h3 className="caption">{t.trips.stops}</h3><ol className="border border-bordercol rounded-btn divide-y divide-bordercol text-xs">{stops.map((s) => <li key={s.id} className="p-2.5 flex items-center justify-between gap-2"><div><div className="font-semibold">{s.address}</div><div className="text-[11px] text-muted">{s.type} · {s.status}</div>{[s.driverInstructions, s.contactNote].map((x, i) => x && <div key={i} className="text-[11px]">{x}</div>)}</div>{s.barrierCode && <span title={t.trips.barrier} className="tabular-mono font-bold text-accent bg-accent/10 px-2 py-0.5 rounded">{s.barrierCode}</span>}</li>)}</ol></section>}
        <section className="space-y-2"><h3 className="caption">{t.trips.timeline}</h3>
          {d.events.length ? <ol className="space-y-2 border-l-2 border-brand/40 pl-3 ml-1 text-xs">{d.events.map((ev) => <li key={ev.id}><div className="font-bold" title={ev.eventType}>{t.trips.events[ev.eventType] ?? (ev.toStatus && ev.toStatus !== ev.fromStatus ? ev.toStatus : ev.eventType)} <span className="tabular-mono font-normal text-muted ml-1">{formatDateTime(ev.createdAt, lang)}</span></div>{ev.actorRole && <div className="text-[11px] text-muted">{ev.actorRole}</div>}{ev.eventType === 'FORCE_CANCELLED' && <CancelReason tripId={id} at={ev.createdAt} />}<JsonFacts json={ev.metadataJson} /></li>)}</ol> : <p className="text-xs text-muted">{t.trips.none}</p>}
        </section>
        <section className="space-y-2"><h3 className="caption">{t.trips.people}</h3>
          <PersonCard label={t.trips.commuter} userId={tr.commuter.id} name={tr.commuter.firstName} phone={tr.commuter.phone} empty="—" />
          <PersonCard label={t.trips.driver} userId={tr.driver?.id} name={tr.driver?.firstName} phone={tr.driver?.phone} empty={t.trips.noDriver}>
            {tr.driver?.vehicle && <div><span className="tabular-mono font-bold">{tr.driver.vehicle.plateNumber}</span> <span className="text-muted">{tr.driver.vehicle.make} {tr.driver.vehicle.model} · {tr.driver.vehicle.color}</span></div>}
            {tr.driver && <Link className="text-accent underline" to={`/drivers/${tr.driver.id}`}>{t.trips.openDriver}</Link>}
          </PersonCard>
          {tr.organization && <div className="box"><Row label={t.trips.org}>{tr.organization.name}</Row></div>}
        </section>
        <section className="space-y-2"><h3 className="caption">{t.trips.ratings}</h3>
          {d.ratings.length ? d.ratings.map((r) => <div key={r.id} className="box"><div className="flex justify-between"><b className="text-warning" aria-label={`${r.score} / 5`}>{'★'.repeat(r.score)}{'☆'.repeat(Math.max(0, 5 - r.score))}</b><span className="text-muted">{r.direction === 'COMMUTER_TO_DRIVER' ? t.trips.toDriver : r.direction === 'DRIVER_TO_COMMUTER' ? t.trips.toCommuter : r.direction}</span></div>{r.comment && <div>{r.comment}</div>}</div>) : <p className="text-xs text-muted">{t.trips.none}</p>}
        </section>
        <section className="space-y-2"><h3 className="caption">{t.trips.complaints}</h3>
          {d.complaints.length ? d.complaints.map((c) => <div key={c.id} className="box"><div className="flex justify-between gap-2"><b>{c.category}</b><Pill tone={complaintTone(c.status)}>{c.status}</Pill></div><div>{c.description}</div></div>) : <p className="text-xs text-muted">{t.trips.none}</p>}
        </section>
        <Raw data={d} />
        <div className="pt-3 border-t border-bordercol space-y-1.5">
          <button type="button" disabled={isTerminal(tr.status)} onClick={() => setCancel(true)} className="btn-danger w-full h-10"><AlertOctagon className="w-4 h-4" /> {t.trips.forceCancel}</button>
          <p className="text-[11px] text-muted text-center">{isTerminal(tr.status) ? t.trips.finished : t.trips.forceHint}</p>
        </div>
        {cancel && <ReasonDialog min={LIMITS.cancelReasonMin} title={`${t.trips.forceCancel} ${id.slice(-8)}`} done={t.trips.cancelled} action={(r) => api.forceCancel(id, r)} onClose={() => setCancel(false)} />}
      </>}
    </Dialog>
  );
}

/** Причину принудительной отмены сервер хранит не в поездке, а в журнале аудита. */
function CancelReason({ tripId, at }: { tripId: string; at: string }) {
  const { t } = useI18n(), ms = Date.parse(at), iso = (x: number) => new Date(x).toISOString();
  const q = useQuery({ queryKey: ['cancel-reason', tripId], queryFn: ({ signal }) => api.auditLogs({ action: 'FORCE_CANCEL_TRIP', targetType: 'TRIP', from: iso(ms - 60_000), to: iso(ms + 60_000), limit: 100 }, signal), staleTime: Infinity, placeholderData: undefined });
  const row = q.data?.items.find((a) => a.targetId === tripId);
  return row?.reason ? <div className="text-muted break-words">{t.common.reasonShort}: {row.reason} · <Staffer id={row.staffId} /></div> : null;
}
