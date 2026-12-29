import { ChevronDown, ChevronRight } from 'lucide-react';
import { useState } from 'react';
import { Link } from 'react-router-dom';
import { api } from '../api/endpoints';
import { AUDIT_ACTIONS } from '../api/types';
import { useI18n } from '../i18n';
import { useDebounced, usePages } from '../lib/hooks';
import { dayEnd, dayStart, formatDateTime, isUuid, parseJsonString } from '../lib/util';
import { Staffer, useStaffNames } from '../ui/dialogs';
import { CopyId, Id, PagedTable, PageHead, Pill, RefreshButton } from '../ui/ui';

/** Карточки, которые можно открыть по ссылке. */
const LINKS: Record<string, string> = { TRIP: '/trips', DRIVER: '/drivers' };
const NONE = { actorId: '', action: '', targetType: '', from: '', to: '' };

export function Audit() {
  const { t, lang } = useI18n();
  const [f, setF] = useState(NONE), [open, setOpen] = useState<string | null>(null);
  const d = useDebounced(f), actorId = d.actorId.trim(), badId = !!actorId && !isUuid(actorId), badDates = !!f.from && !!f.to && f.from > f.to;
  const pages = usePages(['audit', d], (cursor, s) => api.auditLogs({ actorId, action: d.action, targetType: d.targetType, from: dayStart(d.from), to: dayEnd(d.to), cursor }, s), { enabled: !badId && !badDates });
  const staff = useStaffNames().list, actions = f.targetType ? AUDIT_ACTIONS[f.targetType]! : Object.values(AUDIT_ACTIONS).flat();
  return (
    <div className="space-y-4">
      <PageHead title={t.audit.title} sub={t.audit.sub}><RefreshButton busy={pages.isFetching} onClick={() => void pages.refetch()} /></PageHead>
      <div className="flex flex-wrap items-center gap-2 text-xs">
        {staff
          ? <select className="filter" aria-label={t.audit.colActor} value={f.actorId} onChange={(e) => setF({ ...f, actorId: e.target.value })}><option value="">{t.audit.allStaff}</option>{staff.map((s) => <option key={s.id} value={s.id}>{s.email}</option>)}</select>
          : <input className="filter tabular-mono w-72 max-w-full" placeholder={t.audit.actorId} aria-label={t.audit.actorId} value={f.actorId} onChange={(e) => setF({ ...f, actorId: e.target.value })} />}
        <select className="filter" aria-label={t.audit.targetType} value={f.targetType} onChange={(e) => setF({ ...f, targetType: e.target.value, action: '' })}><option value="">{t.audit.allTargets}</option>{Object.keys(AUDIT_ACTIONS).map((x) => <option key={x}>{x}</option>)}</select>
        <select className="filter" aria-label={t.audit.action} value={f.action} onChange={(e) => setF({ ...f, action: e.target.value })}><option value="">{t.audit.allActions}</option>{actions.map((x) => <option key={x}>{x}</option>)}</select>
        <label className="flex items-center gap-1.5 text-muted font-semibold">{t.common.from}<input type="date" className="filter text-txt" value={f.from} onChange={(e) => setF({ ...f, from: e.target.value })} /></label>
        <label className="flex items-center gap-1.5 text-muted font-semibold">{t.common.to}<input type="date" className="filter text-txt" value={f.to} onChange={(e) => setF({ ...f, to: e.target.value })} /></label>
        {Object.values(f).some(Boolean) && <button type="button" className="text-muted font-semibold underline" onClick={() => setF(NONE)}>{t.common.reset}</button>}
        {badId && <span role="alert" className="text-danger font-semibold">{t.block.badId}</span>}{badDates && <span role="alert" className="text-danger font-semibold">{t.dash.badRange}</span>}
      </div>
      <PagedTable pages={pages} empty={t.audit.empty} filtered={Object.values(d).some(Boolean)} rowKey={(a) => a.id} onRow={(a) => setOpen(open === a.id ? null : a.id)}
        extra={(a) => open === a.id && <div className="space-y-1">{a.targetId && LINKS[a.targetType] && <Link className="text-accent underline font-semibold" to={`${LINKS[a.targetType]}/${a.targetId}`}>{a.targetType === 'TRIP' ? t.complaints.openTrip : t.complaints.openDriver}</Link>}<div><strong>{t.audit.reason}:</strong> {a.reason || '—'}</div><div className="tabular-mono text-[11px] text-muted break-all">{t.audit.actorId}: {a.staffId}<CopyId id={a.staffId} /> · {t.audit.colTarget}: {a.targetId ?? '—'} · {t.common.requestId}: {a.requestId ?? '—'}</div>{a.metadata && <pre className="tabular-mono text-[11px] p-2 rounded bg-surface border border-bordercol overflow-x-auto">{JSON.stringify(parseJsonString(a.metadata), null, 2)}</pre>}</div>}
        cols={[
          { head: 'ID', cell: (a) => <button type="button" aria-expanded={open === a.id} aria-label={t.audit.details} className="flex items-center gap-1">{open === a.id ? <ChevronDown className="w-3 h-3" /> : <ChevronRight className="w-3 h-3" />}<Id id={a.id} /></button> },
          { head: t.audit.colActor, cell: (a) => <span className="font-semibold"><Staffer id={a.staffId} /></span> },
          { head: t.audit.colAction, cell: (a) => <Pill><span className="tabular-mono">{a.action}</span></Pill> },
          { head: t.audit.colTarget, cell: (a) => <><span className="text-muted">{a.targetType} </span><Id id={a.targetId} className="text-accent" /></> },
          { head: t.audit.reason, cell: (a) => <div className="max-w-xs truncate" title={a.reason ?? undefined}>{a.reason || '—'}</div> },
          { head: t.audit.colTime, cell: (a) => <span className="tabular-mono text-muted whitespace-nowrap">{formatDateTime(a.createdAt, lang)}</span> },
        ]} />
    </div>
  );
}
