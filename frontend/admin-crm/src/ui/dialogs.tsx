import { useQuery } from '@tanstack/react-query';
import { useState, type ReactNode } from 'react';
import { api } from '../api/endpoints';
import { LIMITS } from '../api/types';
import { useI18n } from '../i18n';
import { useAction } from '../lib/hooks';
import { isUuid, prettyPhone } from '../lib/util';
import { useSession } from '../state/session';
import { CopyId, cx, Dialog, DialogButtons, Field, FormError, Id, useFieldError, useToast } from './ui';

/** Сервер задаёт минимум только для отмены поездки (10). Для остальных причин 5 символов взято из макета. */
export const MIN_REASON = 5;

export function ReasonDialog({ title, hint, min = MIN_REASON, kind = 'danger', done, action, onClose, children }: {
  title: string; hint?: string; min?: number; kind?: 'danger' | 'brand'; done: string; action(reason: string): Promise<unknown>; onClose(): void; children?: ReactNode;
}) {
  const { t } = useI18n();
  const toast = useToast();
  const [reason, setReason] = useState('');
  const act = useAction(action, () => { toast(done); onClose(); });
  const fieldError = useFieldError(act.error);
  const n = reason.trim().length;
  return (
    <Dialog title={title} onClose={onClose}>
      <form className="space-y-3" onSubmit={(e) => { e.preventDefault(); if (n >= min) void act.run(reason.trim()); }}>
        {hint && <p className="text-xs text-muted">{hint}</p>}{children}
        <Field multiline autoFocus maxLength={LIMITS.reason} label={`${t.common.reason} (${t.common.minChars.replace('{n}', String(min))})`} value={reason} onChange={(e) => setReason(e.target.value)} error={fieldError('reason')} />
        <div className="tabular-mono text-[11px] text-muted">{n} / {min}</div>
        <FormError error={act.error} known={['reason']} />
        <DialogButtons kind={kind} label={t.common.confirm} busy={act.busy} disabled={n < min} retryAt={act.error?.retryAt} onCancel={onClose} />
      </form>
    </Dialog>
  );
}

export function ConfirmDialog({ title, desc, label, kind = 'danger', done, action, onClose }: { title: string; desc: string; label: string; kind?: 'danger' | 'brand'; done: string; action(): Promise<unknown>; onClose(): void }) {
  const toast = useToast();
  const act = useAction(action, () => { toast(done); onClose(); });
  return (
    <Dialog title={title} onClose={onClose}>
      <form className="space-y-3" onSubmit={(e) => { e.preventDefault(); void act.run(); }}>
        <p className="text-xs text-muted">{desc}</p>
        <FormError error={act.error} known={[]} />
        <DialogButtons kind={kind} label={label} busy={act.busy} retryAt={act.error?.retryAt} onCancel={onClose} />
      </form>
    </Dialog>
  );
}

/** Блокировка аккаунта. Сервер не сообщает, заблокирован ли он, поэтому кнопки всегда обе. */
export function BlockButtons({ userId, name }: { userId: string; name: string }) {
  const { t } = useI18n();
  const [mode, setMode] = useState<'block' | 'unblock' | null>(null);
  return <>
    <button type="button" className="btn-danger-o h-8 px-3" onClick={() => setMode('block')}>{t.block.block}</button>
    <button type="button" className="btn-line h-8 px-3" onClick={() => setMode('unblock')}>{t.block.unblock}</button>
    {mode && <ReasonDialog title={`${mode === 'block' ? t.block.blockTitle : t.block.unblockTitle}: ${name}`} kind={mode === 'block' ? 'danger' : 'brand'} done={mode === 'block' ? t.block.blocked : t.block.unblocked}
      action={(r) => (mode === 'block' ? api.blockUser(userId, r) : api.unblockUser(userId, r))} onClose={() => setMode(null)} />}
  </>;
}
/** Участник поездки или жалобы. Имя бывает неизвестно: в жалобе сервер присылает только ID. */
export function PersonCard({ label, userId, name, phone, empty, children }: { label: string; userId: string | null | undefined; name?: string; phone?: string | null; empty: string; children?: ReactNode }) {
  if (!userId) return <div className="box"><div className="caption">{label}</div><div className="text-muted">{empty}</div></div>;
  return (
    <div className="box">
      <div className="caption">{label}</div>
      <div className="font-semibold break-all">{name || <span className="tabular-mono">{userId}</span>}<CopyId id={userId} /></div>
      {phone && <div className="tabular-mono text-muted">{prettyPhone(phone)}</div>}
      {children}
      <div className="flex gap-2 pt-1"><BlockButtons userId={userId} name={name || userId.slice(-8)} /></div>
    </div>
  );
}

/** Сотрудников по ID может назвать только ADMIN: остальным сервер список не отдаёт. */
export function useStaffNames() {
  const { me, isAdmin } = useSession();
  const q = useQuery({ queryKey: ['staff'], queryFn: ({ signal }) => api.staff(signal), enabled: isAdmin, staleTime: 60_000 });
  return { list: q.data, emailOf: (id: string) => q.data?.find((s) => s.id === id)?.email ?? (id === me?.id ? me.email : undefined) };
}
export function Staffer({ id }: { id: string }) {
  const email = useStaffNames().emailOf(id);
  return email ? <span title={id}>{email}</span> : <Id id={id} />;
}

/** Списка пользователей на сервере нет, поэтому есть и блокировка по известному userId. */
export function BlockByIdDialog({ onClose }: { onClose(): void }) {
  const { t } = useI18n();
  const toast = useToast();
  const [id, setId] = useState(''), [reason, setReason] = useState(''), [mode, setMode] = useState<'block' | 'unblock'>('block'), [touched, setTouched] = useState(false);
  const act = useAction(() => (mode === 'block' ? api.blockUser(id.trim(), reason.trim()) : api.unblockUser(id.trim(), reason.trim())), () => { toast(mode === 'block' ? t.block.blocked : t.block.unblocked); onClose(); });
  const fe = useFieldError(act.error), ok = isUuid(id.trim()), n = reason.trim().length;
  return (
    <Dialog title={t.complaints.byId} onClose={onClose}>
      <form className="space-y-3" onSubmit={(e) => { e.preventDefault(); setTouched(true); if (ok && n >= MIN_REASON) void act.run(); }}>
        <p className="text-xs text-muted">{t.block.desc}</p>
        <div className="grid grid-cols-2 gap-2">{(['block', 'unblock'] as const).map((m) => <button key={m} type="button" aria-pressed={mode === m} onClick={() => setMode(m)} className={cx('h-9 rounded-btn border text-xs font-bold', mode === m ? (m === 'block' ? 'bg-danger/10 border-danger/40 text-danger' : 'bg-brand/10 border-brand/40 text-brand') : 'border-bordercol text-muted')}>{m === 'block' ? t.block.block : t.block.unblock}</button>)}</div>
        <Field label={t.block.userId} value={id} onChange={(e) => setId(e.target.value)} className="tabular-mono" error={touched && !ok ? t.block.badId : fe('userId')} />
        <Field multiline maxLength={LIMITS.reason} label={`${t.common.reason} (${t.common.minChars.replace('{n}', String(MIN_REASON))})`} value={reason} onChange={(e) => setReason(e.target.value)} error={fe('reason')} />
        <FormError error={act.error} known={['reason', 'userId']} />
        <DialogButtons kind={mode === 'block' ? 'danger' : 'brand'} label={t.common.confirm} busy={act.busy} disabled={n < MIN_REASON} retryAt={act.error?.retryAt} onCancel={onClose} />
      </form>
    </Dialog>
  );
}
