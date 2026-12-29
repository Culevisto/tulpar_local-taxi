import { useQuery } from '@tanstack/react-query';
import { UserPlus } from 'lucide-react';
import { useState } from 'react';
import { api } from '../api/endpoints';
import { toApiError } from '../api/http';
import { LIMITS, type StaffRole, type StaffSummary } from '../api/types';
import { useI18n } from '../i18n';
import { useAction } from '../lib/hooks';
import { formatDateTime } from '../lib/util';
import { useSession } from '../state/session';
import { ConfirmDialog } from '../ui/dialogs';
import { cx, DataTable, Dialog, DialogButtons, Empty, ErrorBox, Field, Forbidden, FormError, Id, PageHead, Pill, RefreshButton, TableSkeleton, useFieldError, useToast } from '../ui/ui';

export function Staff() {
  const { t, lang } = useI18n();
  const { me } = useSession();
  const [creating, setCreating] = useState(false), [toggle, setToggle] = useState<StaffSummary | null>(null);
  const q = useQuery({ queryKey: ['staff'], queryFn: ({ signal }) => api.staff(signal) });
  const err = q.error && toApiError(q.error);
  if (err?.status === 403) return <Forbidden />;
  const isMe = (s: StaffSummary) => s.id === me?.id; // себя заблокировать нельзя (раздел 9.8)
  return (
    <div className="space-y-4">
      <PageHead title={t.staff.title} sub={t.staff.sub} admin>
        <RefreshButton busy={q.isFetching} onClick={() => void q.refetch()} />
        <button type="button" className="btn-brand" onClick={() => setCreating(true)}><UserPlus className="w-4 h-4" /> {t.staff.create}</button>
      </PageHead>
      {err && <ErrorBox error={err} onRetry={() => void q.refetch()} />}
      {(q.data || !err) && <div className="card overflow-x-auto">
        {!q.data ? <TableSkeleton /> : !q.data.length ? <Empty title={t.staff.empty} /> : <DataTable rows={q.data} rowKey={(s) => s.id} cols={[
          { head: 'ID', cell: (s) => <Id id={s.id} /> },
          { head: t.staff.colName, cell: (s) => <><div className="font-semibold">{s.fullName} {isMe(s) && <Pill tone="accent">{t.staff.you}</Pill>}</div><div className="text-muted">{s.email}</div></> },
          { head: t.staff.colRole, cell: (s) => <Pill tone={s.role === 'ADMIN' ? 'danger' : 'accent'}>{s.role}</Pill> },
          { head: t.staff.colCreated, cell: (s) => <span className="tabular-mono text-muted whitespace-nowrap">{formatDateTime(s.createdAt, lang)}</span> },
          { head: t.common.status, cell: (s) => <Pill tone={s.status === 'ACTIVE' ? 'success' : 'danger'}>{s.status}</Pill> },
          { head: t.common.actions, right: true, cell: (s) => <button type="button" disabled={isMe(s)} title={isMe(s) ? t.staff.self : undefined} onClick={() => setToggle(s)} className={cx('btn-row disabled:opacity-40 disabled:cursor-not-allowed disabled:hover:border-bordercol', s.status !== 'SUSPENDED' && 'text-danger')}>{s.status === 'SUSPENDED' ? t.staff.activate : t.staff.suspend}</button> },
        ]} />}
      </div>}
      {creating && <CreateStaff onClose={() => setCreating(false)} />}
      {toggle && (toggle.status === 'SUSPENDED'
        ? <ConfirmDialog kind="brand" title={t.staff.activateTitle} desc={`${toggle.fullName} (${toggle.email}). ${t.staff.activateDesc}`} label={t.staff.activate} done={t.staff.updated} action={() => api.setStaffStatus(toggle.id, 'ACTIVE')} onClose={() => setToggle(null)} />
        : <ConfirmDialog title={t.staff.suspendTitle} desc={`${toggle.fullName} (${toggle.email}). ${t.staff.suspendDesc}`} label={t.staff.suspend} done={t.staff.updated} action={() => api.setStaffStatus(toggle.id, 'SUSPENDED')} onClose={() => setToggle(null)} />)}
    </div>
  );
}

function generatePassword(): string {
  const sets = ['ABCDEFGHJKLMNPQRSTUVWXYZ', 'abcdefghijkmnpqrstuvwxyz', '23456789', '!@#$%*'], all = sets.join('');
  const rnd = (n: number) => { const a = new Uint32Array(1); const top = Math.floor(2 ** 32 / n) * n; do crypto.getRandomValues(a); while (a[0]! >= top); return a[0]! % n; };
  const out = [...sets, ...Array<string>(12).fill(all)].map((s) => s[rnd(s.length)]!);
  for (let i = out.length - 1; i > 0; i--) { const j = rnd(i + 1); [out[i], out[j]] = [out[j]!, out[i]!]; }
  return out.join('');
}

function CreateStaff({ onClose }: { onClose(): void }) {
  const { t } = useI18n();
  const toast = useToast();
  const [fullName, setName] = useState(''), [email, setEmail] = useState(''), [role, setRole] = useState<StaffRole>('MANAGER'), [temporaryPassword, setPass] = useState(''), [touched, setTouched] = useState(false);
  const act = useAction(() => api.createStaff({ email: email.trim(), fullName: fullName.trim(), role, temporaryPassword }), () => { toast(t.staff.created); onClose(); });
  const fe = useFieldError(act.error), mailOk = /^\S+@\S+\.\S+$/.test(email.trim()), passOk = temporaryPassword.length >= LIMITS.passwordMin && temporaryPassword.length <= LIMITS.passwordMax;
  return (
    <Dialog title={t.staff.create} onClose={onClose}>
      <form noValidate autoComplete="off" className="space-y-3" onSubmit={(e) => { e.preventDefault(); setTouched(true); if (fullName.trim() && mailOk && passOk) void act.run(); }}>
        <Field autoFocus maxLength={LIMITS.staffName} label={t.staff.fullName} value={fullName} onChange={(e) => setName(e.target.value)} error={touched && !fullName.trim() ? t.common.required : fe('fullName')} />
        <Field label={t.staff.email} type="email" autoComplete="off" placeholder="email@tulpar.kg" value={email} onChange={(e) => setEmail(e.target.value)} error={touched && !mailOk ? t.login.badEmail : fe('email')} />
        <div><label className="label" htmlFor="staff-role">{t.staff.colRole}</label><select id="staff-role" className="field" value={role} onChange={(e) => setRole(e.target.value as StaffRole)}><option>MANAGER</option><option>ADMIN</option></select></div>
        <div className="flex gap-2 items-start"><div className="flex-1"><Field label={t.staff.password} autoComplete="new-password" className="tabular-mono" value={temporaryPassword} onChange={(e) => setPass(e.target.value)} error={touched && !passOk ? t.staff.passwordRule : fe('temporaryPassword')} hint={`${t.staff.passwordRule} ${t.staff.passwordHint}`} /></div><button type="button" className="btn-line px-3 mt-5" onClick={() => setPass(generatePassword())}>{t.staff.generate}</button></div>
        <FormError error={act.error} known={['fullName', 'email', 'role', 'temporaryPassword']} />
        <DialogButtons label={t.staff.createBtn} busy={act.busy} retryAt={act.error?.retryAt} onCancel={onClose} />
      </form>
    </Dialog>
  );
}
