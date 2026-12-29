import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { Outlet, useNavigate, useParams } from 'react-router-dom';
import { api } from '../api/endpoints';
import { toApiError } from '../api/http';
import { LIMITS, type DriverAdminDetail, type DriverAdminSummary, type DriverVerification } from '../api/types';
import { useI18n } from '../i18n';
import { useAction, useDebounced, usePages } from '../lib/hooks';
import { formatDateTime, formatMoney, fullName, prettyPhone, searchText } from '../lib/util';
import { BlockButtons, ReasonDialog } from '../ui/dialogs';
import { CopyId, cx, Dialog, DialogButtons, driverTone, ErrorBox, Field, FormError, Id, PagedTable, PageHead, Pill, Raw, RefreshButton, Row, Skeleton, Switch, Tabs, useFieldError, useToast } from '../ui/ui';

const TABS: { value: DriverVerification | ''; label: string }[] = [
  { value: 'PENDING_VERIFICATION', label: 'PENDING' }, { value: 'VERIFIED', label: 'VERIFIED' }, { value: 'REJECTED', label: 'REJECTED' },
  { value: 'SUSPENDED', label: 'SUSPENDED' }, { value: 'UNSUBMITTED', label: 'UNSUBMITTED' },
];
const carText = ({ vehicle: v }: DriverAdminSummary) => (v ? `${v.make} ${v.model} · ${v.color} (${v.year})` : '');
const ratingText = (d: DriverAdminSummary) => (d.ratingAverage != null && d.ratingCount ? `★ ${d.ratingAverage} (${d.ratingCount})` : '—');

/** Сервер ищет имя и фамилию по отдельности, «Azamat Osmonov» он не находит. Спрашиваем самое длинное слово и отбираем остальное сами. */
async function findDrivers(q: { status: string; womenVerified: string; cursor: string | null }, search: string, signal: AbortSignal) {
  const words = search.split(/\s+/), name = words.length > 1 && words.every((w) => /^\p{L}+$/u.test(w));
  if (!name) return api.drivers({ ...q, search }, signal);
  const r = await api.drivers({ ...q, search: [...words].sort((a, b) => b.length - a.length)[0] }, signal);
  return { ...r, items: r.items.filter((d) => words.every((w) => fullName(d).toLowerCase().includes(w.toLowerCase()))) };
}

export function Drivers() {
  const { t } = useI18n();
  const nav = useNavigate();
  const [status, setStatus] = useState<DriverVerification | ''>('PENDING_VERIFICATION');
  const [women, setWomen] = useState(''), [text, setText] = useState('');
  const search = useDebounced(searchText(text));
  const pages = usePages(['drivers', status, women, search], (cursor, s) => findDrivers({ status, womenVerified: women, cursor }, search, s), { refetchInterval: 30_000 });
  return (
    <div className="space-y-4">
      <PageHead title={t.drivers.title} sub={t.drivers.sub}>
        <input type="search" className="filter w-52" placeholder={t.drivers.search} aria-label={t.drivers.search} value={text} onChange={(e) => setText(e.target.value)} />
        <select className="filter" aria-label="WOMEN" value={women} onChange={(e) => setWomen(e.target.value)}><option value="">{t.drivers.anyWomen}</option><option value="true">{t.drivers.onlyWomen}</option><option value="false">{t.drivers.notWomen}</option></select>
        <RefreshButton busy={pages.isFetching} onClick={() => void pages.refetch()} />
      </PageHead>
      <Tabs label={t.common.status} value={status} onChange={setStatus} options={[...TABS, { value: '', label: t.common.all }]} />
      <PagedTable pages={pages} empty={t.drivers.empty} filtered={!!(women || search)} rowKey={(d) => d.driverId} onRow={(d) => nav(`/drivers/${d.driverId}`)} cols={[
        { head: 'ID', cell: (d) => <Id id={d.driverId} /> },
        { head: t.drivers.colDriver, cell: (d) => <><div className="font-semibold">{fullName(d)}</div><div className="tabular-mono text-[11px] text-muted">{prettyPhone(d.phone)}</div></> },
        { head: t.drivers.colPlate, cell: (d) => (d.vehicle ? <><div className="tabular-mono font-bold">{d.vehicle.plateNumber}</div><div className="text-[11px] text-muted">{d.vehicle.carClass} · {carText(d)}</div></> : '—') },
        { head: 'WOMEN', cell: (d) => (d.womenVerified ? <Pill tone="women">WOMEN</Pill> : <span className="text-muted">—</span>) },
        { head: t.drivers.colStatus, cell: (d) => <Pill tone={driverTone(d.verificationStatus)}>{d.verificationStatus}</Pill> },
        { head: t.drivers.colRating, cell: (d) => <span className="tabular-mono font-semibold whitespace-nowrap">{ratingText(d)}</span> },
        { head: t.common.actions, right: true, cell: () => <button type="button" className="btn-row">{t.drivers.inspect}</button> },
      ]} />
      <Outlet />
    </div>
  );
}

export function DriverDrawer() {
  const { t, lang } = useI18n();
  const id = useParams().driverId!;
  const nav = useNavigate();
  const close = () => nav('/drivers');
  const q = useQuery({ queryKey: ['driver', id], queryFn: ({ signal }) => api.driver(id, signal), placeholderData: undefined });
  const [modal, setModal] = useState<'verify' | 'reject' | 'suspend' | 'women' | null>(null);
  const d = q.data, done = () => setModal(null), name = d ? fullName(d) : '', balance = d?.commissionBalanceMinorUnits ?? 0;
  const women = !!d?.womenVerified, v = d?.vehicle;
  const canApprove = !!d && d.verificationStatus !== 'UNSUBMITTED' && (d.verificationStatus !== 'VERIFIED' || v?.approved === false);
  return (
    <Dialog side title={d ? name : t.common.loading} over={<>{id.slice(-8)}<CopyId id={id} /></>} onClose={close}>
      {q.error && <ErrorBox error={toApiError(q.error)} onRetry={() => void q.refetch()} />}
      {!d ? !q.error && <><Skeleton className="h-24" /><Skeleton className="h-16" /><Skeleton className="h-16" /></> : <>
        <div className="flex flex-wrap gap-1.5"><Pill tone={driverTone(d.verificationStatus)}>{d.verificationStatus}</Pill><Pill tone={d.online ? 'success' : 'plain'}>{d.online ? t.drivers.online : t.drivers.offline}</Pill>{women && <Pill tone="women">WOMEN</Pill>}</div>
        {d.rejectionReason && <div className="p-3 rounded-btn bg-danger/10 border border-danger/30 text-xs"><b className="text-danger">{t.drivers.rejection}:</b> {d.rejectionReason}</div>}
        <div className="box">
          <div className="caption">{t.drivers.vehicle}</div>
          {v ? <>
            <div className="font-semibold">{carText(d)}</div><div className="tabular-mono font-bold text-accent">{v.plateNumber}</div>
            <div className="text-muted">{t.drivers.cls}: {v.carClass}</div>
            <Pill tone={v.approved ? 'success' : 'warning'}>{v.approved ? t.drivers.vehicleOk : t.drivers.vehicleNo}</Pill>
          </> : <div className="text-muted">{t.drivers.noVehicle}</div>}
        </div>
        <div className="box">
          <Row label={t.drivers.phone}><span className="tabular-mono">{prettyPhone(d.phone)}</span></Row>
          <Row label={t.drivers.license}><span className="tabular-mono">{d.licenseNumber || '—'}</span></Row>
          <Row label={t.drivers.rating}>{ratingText(d)}</Row>
          <Row label={t.drivers.registered}>{formatDateTime(d.createdAt, lang)}</Row>
        </div>
        <div className={cx('flex items-center justify-between p-3.5 rounded-btn border', women ? 'bg-women/10 border-women/40' : 'bg-elevated border-bordercol')}>
          <div className="pr-2"><div className="text-xs font-bold">{t.drivers.womenFlag}</div><div className="text-[11px] text-muted">{t.drivers.womenHint}</div></div>
          <Switch tone="women" label={t.drivers.womenFlag} checked={women} onChange={() => setModal('women')} />
        </div>
        <div className="box">
          <div className="caption">{t.drivers.ledger}</div>
          <Row label={t.drivers.balance}><span className={cx('tabular-mono', balance < 0 && 'text-warning')}>{formatMoney(balance, d.currency)}</span></Row>
          {balance !== 0 && <div className="text-[11px] text-muted text-right">{balance < 0 ? t.drivers.owes : t.drivers.owed}</div>}
          <details><summary className="cursor-pointer text-muted font-semibold">{t.drivers.entries} ({d.recentLedgerEntries.length})</summary>
            {d.recentLedgerEntries.length ? <ul className="mt-1.5 divide-y divide-bordercol">{d.recentLedgerEntries.map((e) => <li key={e.id} className="py-1.5 flex justify-between gap-2"><div><div className="tabular-mono text-[11px] font-semibold">{e.type}</div><div className="text-[11px] text-muted">{formatDateTime(e.createdAt, lang)}{e.tripFareMinorUnits != null && ` · ${formatMoney(e.tripFareMinorUnits, d.currency)}`}{e.commissionRatePercent != null && ` × ${e.commissionRatePercent}%`}</div></div><span className="tabular-mono font-semibold whitespace-nowrap">{formatMoney(e.amountMinorUnits, d.currency)}</span></li>)}</ul> : <p className="mt-1.5 text-muted">{t.drivers.noEntries}</p>}
          </details>
        </div>
        <div className="space-y-2">
          <div className="grid grid-cols-3 gap-2">
            <button type="button" className="btn-success px-1" disabled={!canApprove} onClick={() => setModal('verify')}>{t.drivers.approve}</button>
            <button type="button" className="btn-danger-o px-1" disabled={d.verificationStatus !== 'PENDING_VERIFICATION'} onClick={() => setModal('reject')}>{t.drivers.reject}</button>
            <button type="button" className="btn-warning-o px-1" disabled={d.verificationStatus !== 'VERIFIED'} onClick={() => setModal('suspend')}>{t.drivers.suspend}</button>
          </div>
          {d.verificationStatus === 'SUSPENDED' && <p className="text-[11px] text-muted">{t.drivers.afterSuspend}</p>}
          {d.verificationStatus === 'UNSUBMITTED' && <p className="text-[11px] text-muted">{t.drivers.unsubmitted}</p>}
        </div>
        <div className="box"><div className="caption">{t.drivers.account}</div><p className="text-[11px] text-muted">{t.drivers.accountHint}</p><div className="flex gap-2 pt-1"><BlockButtons userId={d.driverId} name={name} /></div></div>
        <Raw data={d} />
        {modal === 'verify' && <VerifyDialog driver={d} id={id} onClose={done} />}
        {modal === 'reject' && <ReasonDialog title={`${t.drivers.rejectTitle}: ${name}`} done={t.drivers.rejected} action={(r) => api.rejectDriver(id, r)} onClose={done} />}
        {modal === 'suspend' && <ReasonDialog title={`${t.drivers.suspendTitle}: ${name}`} hint={t.drivers.suspendHint} done={t.drivers.suspended} action={(r) => api.suspendDriver(id, r)} onClose={done} />}
        {modal === 'women' && <ReasonDialog kind="brand" title={`${women ? t.drivers.womenOffTitle : t.drivers.womenOnTitle}: ${name}`} done={t.drivers.womenSaved} action={(r) => api.setWomenVerified(id, !women, r)} onClose={done} />}
      </>}
    </Dialog>
  );
}

function VerifyDialog({ driver, id, onClose }: { driver: DriverAdminDetail; id: string; onClose(): void }) {
  const { t } = useI18n();
  const toast = useToast();
  const [vehicle, setVehicle] = useState(!!driver.vehicle?.approved), [women, setWomen] = useState(driver.womenVerified), [note, setNote] = useState('');
  // womenVerified и note необязательны: отправляем, только если их изменили или заполнили.
  const act = useAction(() => api.verifyDriver(id, { approveVehicle: vehicle, ...(women !== driver.womenVerified && { womenVerified: women }), ...(note.trim() && { note: note.trim() }) }), () => { toast(t.drivers.approved); onClose(); });
  const fe = useFieldError(act.error);
  return (
    <Dialog title={`${t.drivers.approveTitle}: ${fullName(driver)}`} onClose={onClose}>
      <form className="space-y-3" onSubmit={(e) => { e.preventDefault(); void act.run(); }}>
        <label className="flex items-start gap-2.5 p-3 rounded-btn bg-elevated border border-bordercol text-xs cursor-pointer"><input type="checkbox" className="mt-0.5 w-4 h-4 accent-[var(--brand-teal)]" checked={vehicle} onChange={(e) => setVehicle(e.target.checked)} /><span><b>{t.drivers.approveVehicle}</b><span className="block text-muted text-[11px]">{carText(driver)} · {driver.vehicle?.plateNumber}</span>{!vehicle && <span className="block text-warning text-[11px]">{t.drivers.approveVehicleHint}</span>}</span></label>
        <label className={cx('flex items-start gap-2.5 p-3 rounded-btn border text-xs cursor-pointer', women ? 'bg-women/10 border-women/40' : 'bg-elevated border-bordercol')}><input type="checkbox" className="mt-0.5 w-4 h-4 accent-[var(--women-pink)]" checked={women} onChange={(e) => setWomen(e.target.checked)} /><span><b>{t.drivers.womenFlag}</b><span className="block text-muted text-[11px]">{t.drivers.womenHint}</span></span></label>
        <Field multiline maxLength={LIMITS.note} label={t.drivers.note} value={note} onChange={(e) => setNote(e.target.value)} error={fe('note')} />
        <FormError error={act.error} known={['note']} />
        <DialogButtons kind="success" label={t.drivers.approve} busy={act.busy} retryAt={act.error?.retryAt} onCancel={onClose} />
      </form>
    </Dialog>
  );
}
