import { useQuery } from '@tanstack/react-query';
import { UserX } from 'lucide-react';
import { useState } from 'react';
import { Link } from 'react-router-dom';
import { api } from '../api/endpoints';
import { COMPLAINT_STATUSES, LIMITS, type ComplaintStatus, type ComplaintView } from '../api/types';
import { useI18n } from '../i18n';
import { useAction, usePages } from '../lib/hooks';
import { formatDateTime } from '../lib/util';
import { BlockByIdDialog, PersonCard, Staffer } from '../ui/dialogs';
import { complaintTone, CopyId, Dialog, Field, FormError, Id, PagedTable, PageHead, Pill, Raw, RefreshButton, Row, Tabs, useFieldError, useToast } from '../ui/ui';

export function Complaints() {
  const { t, lang } = useI18n();
  const [status, setStatus] = useState<ComplaintStatus | ''>('OPEN'), [open, setOpen] = useState<ComplaintView | null>(null), [byId, setById] = useState(false);
  const pages = usePages(['complaints', status], (cursor, s) => api.complaints({ status, cursor }, s), { refetchInterval: 30_000 });
  return (
    <div className="space-y-4">
      <PageHead title={t.complaints.title} sub={t.complaints.sub}>
        <RefreshButton busy={pages.isFetching} onClick={() => void pages.refetch()} />
        <button type="button" className="btn-tool" onClick={() => setById(true)}><UserX className="w-3.5 h-3.5" />{t.complaints.byId}</button>
      </PageHead>
      <Tabs label={t.common.status} value={status} onChange={setStatus} options={[...COMPLAINT_STATUSES.map((s) => ({ value: s as ComplaintStatus | '', label: s })), { value: '', label: t.common.all }]} />
      <PagedTable pages={pages} empty={t.complaints.empty} rowKey={(c) => c.id} onRow={setOpen} cols={[
        { head: 'ID', cell: (c) => <Id id={c.id} /> },
        { head: t.complaints.colTrip, cell: (c) => <Id id={c.tripId} className="text-accent" /> },
        { head: t.complaints.colCategory, cell: (c) => <><div className="font-semibold">{c.category}</div><div className="text-[11px] text-muted max-w-xs truncate">{c.description}</div></> },
        { head: t.common.status, cell: (c) => <Pill tone={complaintTone(c.status)}>{c.status}</Pill> },
        { head: t.complaints.colDate, cell: (c) => <span className="tabular-mono text-muted whitespace-nowrap">{formatDateTime(c.createdAt, lang)}</span> },
        { head: t.common.actions, right: true, cell: () => <button type="button" className="btn-row">{t.complaints.review}</button> },
      ]} />
      {open && <ComplaintDrawer key={open.id} c={pages.items?.find((x) => x.id === open.id) ?? open} onClose={() => setOpen(null)} />}
      {byId && <BlockByIdDialog onClose={() => setById(false)} />}
    </div>
  );
}

function ComplaintDrawer({ c, onClose }: { c: ComplaintView; onClose(): void }) {
  const { t, lang } = useI18n();
  const toast = useToast();
  const [note, setNote] = useState(c.resolutionNote ?? ''), [asked, setAsked] = useState(false);
  const act = useAction((status: ComplaintStatus) => api.updateComplaint(c.id, { status, resolutionNote: note.trim() }), () => { toast(t.complaints.saved); onClose(); });
  const fe = useFieldError(act.error);
  const set = (s: ComplaintStatus) => { if (!note.trim()) { setAsked(true); return; } void act.run(s); };
  // Сервер присылает только ID людей. Имена берём из поездки, а если её нет, показываем ID.
  const trip = useQuery({ queryKey: ['trip', c.tripId], queryFn: ({ signal }) => api.trip(c.tripId!, signal), enabled: !!c.tripId, placeholderData: undefined }).data?.trip;
  const who = (id: string | null) => (id ? [trip?.commuter, trip?.driver].find((x) => x?.id === id) : undefined);
  const card = (label: string, id: string | null) => <PersonCard label={label} userId={id} name={who(id)?.firstName} phone={who(id)?.phone} empty={t.complaints.missing}>{id && id === trip?.driver?.id && <Link className="text-accent underline" to={`/drivers/${id}`}>{t.complaints.openDriver}</Link>}</PersonCard>;
  const closed = c.status === 'RESOLVED' || c.status === 'DISMISSED';
  return (
    <Dialog side title={c.category} over={<>{c.id.slice(-8)}<CopyId id={c.id} /></>} onClose={onClose}>
      <div className="flex items-center justify-between text-xs"><Pill tone={complaintTone(c.status)}>{c.status}</Pill><span className="tabular-mono text-muted">{formatDateTime(c.createdAt, lang)}</span></div>
      <div className="box"><div className="caption">{t.complaints.description}</div><p className="whitespace-pre-wrap">{c.description || '—'}</p>{c.tripId && <Row label={t.complaints.colTrip}><Link className="text-accent underline" to={`/trips/${c.tripId}`}>{t.complaints.openTrip}</Link></Row>}</div>
      {card(t.complaints.reporter, c.reporterId)}{card(t.complaints.against, c.reportedUserId)}
      {c.resolvedByStaffId && <div className="box"><Row label={t.complaints.closedBy}><Staffer id={c.resolvedByStaffId} /></Row><Row label={t.complaints.updatedAt}>{formatDateTime(c.updatedAt, lang)}</Row></div>}
      <Field multiline maxLength={LIMITS.resolutionNote} label={t.complaints.note} value={note} onChange={(e) => setNote(e.target.value)} error={asked && !note.trim() ? t.common.required : fe('resolutionNote')} hint={t.complaints.noteHint} />
      <FormError error={act.error} known={['resolutionNote']} />
      <div className="grid grid-cols-2 gap-2">
        {c.status !== 'IN_REVIEW' && <button type="button" disabled={act.busy} className="btn-line col-span-2" onClick={() => set('IN_REVIEW')}>{closed ? t.complaints.reopen : t.complaints.take}</button>}
        {!closed && <><button type="button" disabled={act.busy} className="btn-success" onClick={() => set('RESOLVED')}>{t.complaints.resolve}</button><button type="button" disabled={act.busy} className="btn-line" onClick={() => set('DISMISSED')}>{t.complaints.dismiss}</button></>}
      </div>
      <Raw data={c} />
    </Dialog>
  );
}
