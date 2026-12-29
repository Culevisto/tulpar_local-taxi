import { useQuery } from '@tanstack/react-query';
import { Plus } from 'lucide-react';
import { useState } from 'react';
import { api } from '../api/endpoints';
import { toApiError } from '../api/http';
import { LIMITS, type Organization, type OrganizationMember } from '../api/types';
import { useI18n } from '../i18n';
import { useAction, useDebounced, usePages } from '../lib/hooks';
import { formatDateTime, formatMoney, fullName, normalizePhone, prettyPhone } from '../lib/util';
import { ConfirmDialog } from '../ui/dialogs';
import { CopyId, cx, Dialog, DialogButtons, Empty, ErrorBox, Field, FormError, Id, PagedTable, PageHead, Pill, RefreshButton, Row, Segmented, Skeleton, Spinner, useFieldError, useToast } from '../ui/ui';

const OrgStatus = ({ active }: { active: boolean }) => { const { t } = useI18n(); return <Pill tone={active ? 'success' : 'plain'}>{active ? t.orgs.active : t.orgs.inactive}</Pill>; };

export function Organizations() {
  const { t } = useI18n();
  const [text, setText] = useState(''), [open, setOpen] = useState<Organization | null>(null), [creating, setCreating] = useState(false);
  const search = useDebounced(text.trim());
  const pages = usePages(['orgs', search], (cursor, s) => api.organizations({ search, cursor }, s));
  // После правки берём свежую строку из списка.
  const current = open && (pages.items?.find((o) => o.id === open.id) ?? open);
  return (
    <div className="space-y-4">
      <PageHead title={t.orgs.title} sub={t.orgs.sub}>
        <input type="search" className="filter w-52" placeholder={t.orgs.search} aria-label={t.orgs.search} value={text} onChange={(e) => setText(e.target.value)} />
        <RefreshButton busy={pages.isFetching} onClick={() => void pages.refetch()} />
        <button type="button" className="btn-brand" onClick={() => setCreating(true)}><Plus className="w-4 h-4" />{t.orgs.create}</button>
      </PageHead>
      <PagedTable pages={pages} empty={t.orgs.empty} filtered={!!search} rowKey={(o) => o.id} onRow={setOpen} cols={[
        { head: t.orgs.colId, cell: (o) => <Id id={o.id} /> },
        { head: t.orgs.colName, cell: (o) => <span className="font-semibold">{o.name}</span> },
        { head: t.orgs.colTax, cell: (o) => <span className="tabular-mono">{o.taxId || '—'}</span> },
        { head: t.orgs.colEmail, cell: (o) => o.billingEmail },
        { head: t.common.status, cell: (o) => <OrgStatus active={o.active} /> },
        { head: t.common.actions, right: true, cell: () => <button type="button" className="btn-row">{t.orgs.manage}</button> },
      ]} />
      {creating && <OrgForm org={null} onClose={() => setCreating(false)} />}
      {current && <OrgDrawer key={current.id} org={current} onClose={() => setOpen(null)} />}
    </div>
  );
}

function OrgForm({ org, onClose }: { org: Organization | null; onClose(): void }) {
  const { t } = useI18n();
  const toast = useToast();
  const [name, setName] = useState(org?.name ?? ''), [billingEmail, setEmail] = useState(org?.billingEmail ?? ''), [taxId, setTax] = useState(''), [contactPhone, setPhone] = useState(org?.contactPhone ?? ''), [touched, setTouched] = useState(false);
  const f = { name: name.trim(), billingEmail: billingEmail.trim(), contactPhone: normalizePhone(contactPhone) ?? contactPhone.trim() }, mailOk = /^\S+@\S+\.\S+$/.test(f.billingEmail), phoneOk = !f.contactPhone || !!normalizePhone(f.contactPhone);
  // Правка отправляет только изменённое. Пустой телефон не отправляем: стереть номер сервер не предлагает.
  const changes = org ? { ...(f.name !== org.name && { name: f.name }), ...(f.billingEmail !== org.billingEmail && { billingEmail: f.billingEmail }), ...(f.contactPhone && f.contactPhone !== org.contactPhone && { contactPhone: f.contactPhone }) } : {};
  const act = useAction(() => (org ? api.updateOrganization(org.id, changes) : api.createOrganization({ name: f.name, billingEmail: f.billingEmail, ...(taxId.trim() && { taxId: taxId.trim() }), ...(f.contactPhone && { contactPhone: f.contactPhone }) })), () => { toast(t.orgs.saved); onClose(); });
  const fe = useFieldError(act.error);
  return (
    <Dialog title={org ? t.orgs.edit : t.orgs.create} onClose={onClose}>
      <form noValidate className="space-y-3" onSubmit={(e) => { e.preventDefault(); setTouched(true); if (f.name && mailOk && phoneOk) void act.run(); }}>
        <Field autoFocus maxLength={LIMITS.orgName} label={t.orgs.name} value={name} onChange={(e) => setName(e.target.value)} error={touched && !f.name ? t.common.required : fe('name')} />
        <Field type="email" maxLength={LIMITS.email} label={t.orgs.colEmail} value={billingEmail} onChange={(e) => setEmail(e.target.value)} error={touched && !mailOk ? t.login.badEmail : fe('billingEmail')} />
        {org ? <p className="text-[11px] text-muted">{t.orgs.colTax}: <span className="tabular-mono">{org.taxId || '—'}</span>. {t.orgs.taxFixed}</p>
          : <Field maxLength={LIMITS.taxId} label={t.orgs.taxOptional} className="tabular-mono" value={taxId} onChange={(e) => setTax(e.target.value)} error={fe('taxId')} hint={t.orgs.taxFixed} />}
        <Field type="tel" maxLength={LIMITS.contactPhone} label={t.orgs.phone} className="tabular-mono" value={contactPhone} onChange={(e) => setPhone(e.target.value)} error={touched && !phoneOk ? t.orgs.badPhone : fe('contactPhone') ?? fe('phone') /* так сервер называет это поле в ошибке */} hint={org?.contactPhone && !f.contactPhone ? t.orgs.phoneKeep : undefined} />
        <FormError error={act.error} known={['name', 'billingEmail', 'taxId', 'contactPhone', 'phone']} />
        <DialogButtons label={t.common.save} busy={act.busy} disabled={!!org && !Object.keys(changes).length} retryAt={act.error?.retryAt} onCancel={onClose} />
      </form>
    </Dialog>
  );
}

function OrgDrawer({ org, onClose }: { org: Organization; onClose(): void }) {
  const { t, lang } = useI18n();
  const [toggle, setToggle] = useState(false);
  const [tab, setTab] = useState<'members' | 'invoices'>('members'), [edit, setEdit] = useState(false);
  return (
    <Dialog side title={org.name} over={<>{org.id.slice(-8)}<CopyId id={org.id} /></>} onClose={onClose}>
      <div className="box">
        <div className="flex items-center justify-between gap-2"><OrgStatus active={org.active} /><div className="flex gap-2"><button type="button" className="btn-row" onClick={() => setEdit(true)}>{t.orgs.edit}</button><button type="button" className={cx('btn-row', org.active && 'text-danger')} onClick={() => setToggle(true)}>{org.active ? t.orgs.disable : t.orgs.enable}</button></div></div>
        <Row label={t.orgs.colTax}><span className="tabular-mono">{org.taxId || '—'}</span></Row>
        <Row label={t.orgs.colEmail}><span className="break-all">{org.billingEmail}</span></Row>
        <Row label={t.drivers.phone}><span className="tabular-mono">{prettyPhone(org.contactPhone) || '—'}</span></Row>
        <Row label={t.orgs.since}>{formatDateTime(org.createdAt, lang)}</Row>
      </div>
      <div>
        <Segmented label={org.name} value={tab} onChange={setTab} options={[{ value: 'members', label: t.orgs.members }, { value: 'invoices', label: t.orgs.invoices }]} />
      </div>
      {tab === 'members' ? <Members id={org.id} /> : <Invoices id={org.id} />}
      {edit && <OrgForm org={org} onClose={() => setEdit(false)} />}
      {toggle && <ConfirmDialog kind={org.active ? 'danger' : 'brand'} title={org.active ? t.orgs.disableTitle : t.orgs.enableTitle} desc={`${org.name}. ${org.active ? t.orgs.disableDesc : t.orgs.enableDesc}`} label={org.active ? t.orgs.disable : t.orgs.enable} done={t.orgs.saved} action={() => api.updateOrganization(org.id, { active: !org.active })} onClose={() => setToggle(false)} />}
    </Dialog>
  );
}

function Members({ id }: { id: string }) {
  const { t } = useI18n();
  const toast = useToast();
  const q = useQuery({ queryKey: ['members', id], queryFn: ({ signal }) => api.members(id, signal), placeholderData: undefined });
  const [phone, setPhone] = useState(''), [touched, setTouched] = useState(false), [gone, setGone] = useState<OrganizationMember | null>(null);
  const e164 = normalizePhone(phone);
  const add = useAction((p: string) => api.addMember(id, p), () => { toast(t.orgs.memberAdded); setPhone(''); setTouched(false); });
  const fe = useFieldError(add.error);
  return <>
    <form noValidate className="space-y-2" onSubmit={(e) => { e.preventDefault(); setTouched(true); if (e164) void add.run(e164); }}>
      <div className="flex gap-2 items-start">
        <div className="flex-1"><Field label={t.orgs.addMember} type="tel" placeholder="+996 555 XXX XXX" className="tabular-mono" value={phone} onChange={(e) => { setPhone(e.target.value); add.clear(); }} error={touched && !e164 && phone ? t.errors.INVALID_KG_PHONE : fe('phone')} /></div>
        <button type="submit" disabled={add.busy || !phone.trim()} className="btn-brand px-3 mt-5">{add.busy && <Spinner className="w-3.5 h-3.5" />}{t.orgs.add}</button>
      </div>
      <FormError error={add.error} known={['phone']} />
    </form>
    {q.error && <ErrorBox error={toApiError(q.error)} onRetry={() => void q.refetch()} />}
    {!q.data ? !q.error && <><Skeleton className="h-10" /><Skeleton className="h-10" /></> : q.data.length === 0 ? <Empty title={t.orgs.noMembers} /> : (
      <div className="divide-y divide-bordercol border border-bordercol rounded-btn">
        {q.data.map((m) => <div key={m.userId} data-member className="p-2.5 flex items-center justify-between gap-2 text-xs"><div><div className="font-semibold">{fullName(m)}<CopyId id={m.userId} /></div><div className="tabular-mono text-muted">{prettyPhone(m.phone)}</div></div><div className="flex items-center gap-2"><button type="button" className="text-danger font-semibold" onClick={() => setGone(m)}>{t.orgs.remove}</button></div></div>)}
      </div>
    )}
    {gone && <ConfirmDialog title={t.orgs.removeTitle} desc={`${fullName(gone) || prettyPhone(gone.phone)}. ${t.orgs.removeDesc}`} label={t.orgs.remove} done={t.orgs.memberRemoved} action={() => api.removeMember(id, gone.userId)} onClose={() => setGone(null)} />}
  </>;
}

function Invoices({ id }: { id: string }) {
  const { t } = useI18n();
  const pages = usePages(['invoices', id], (cursor, s) => api.invoices(id, { cursor }, s));
  return <PagedTable pages={pages} empty={t.orgs.noInvoices} rowKey={(i) => i.invoiceId} cols={[
    { head: t.orgs.period, cell: (i) => <span className="tabular-mono whitespace-nowrap">{i.periodStart}{i.periodEnd !== i.periodStart && <><br />{i.periodEnd}</>}</span> },
    { head: t.orgs.trips, cell: (i) => <span className="tabular-mono">{i.tripCount}</span> },
    { head: t.orgs.total, cell: (i) => <span className="tabular-mono font-bold whitespace-nowrap">{formatMoney(i.totalAmountMinorUnits)}</span> },
    { head: t.common.status, cell: (i) => <Pill tone={i.status === 'PAID' ? 'success' : i.status === 'UNPAID' ? 'warning' : 'plain'}>{i.status}</Pill> },
  ]} />;
}
