import { LogOut } from 'lucide-react';
import { useState, type FormEvent } from 'react';
import { api } from '../api/endpoints';
import { LIMITS } from '../api/types';
import { toApiError, type ApiError } from '../api/http';
import { useI18n } from '../i18n';
import { prettyPhone } from '../lib/util';
import { useSession } from '../state/session';
import { ErrorBox, LangSwitch, Pill, Row, Spinner, useToast } from '../ui/ui';

export function Profile() {
  const { t } = useI18n();
  const { user, setUser, logout, saveLocale } = useSession();
  const toast = useToast();
  const [form, setForm] = useState({ firstName: user!.firstName, lastName: user!.lastName });
  const [busy, setBusy] = useState(false);
  const [leaving, setLeaving] = useState(false);
  const [error, setError] = useState<ApiError | null>(null);
  const firstName = form.firstName.trim(), lastName = form.lastName.trim();
  const changed = firstName !== user!.firstName || lastName !== user!.lastName;
  async function save(e: FormEvent) {
    e.preventDefault(); setBusy(true); setError(null);
    try { setUser(await api.updateMe({ firstName, lastName })); toast(t.profile.saved); }
    catch (e2) { setError(toApiError(e2)); }
    setBusy(false);
  }
  const u = user!;
  return (
    <div className="flex-1 max-w-xl w-full mx-auto px-4 sm:px-6 py-8 space-y-6">
      <div><h1 className="text-2xl font-bold tracking-tight">{t.profile.title}</h1><p className="text-sm text-muted">{t.profile.subtitle}</p></div>
      <div className="bg-surface border border-bordercol rounded-card p-5 space-y-5">
        <div className="flex items-center gap-3">
          <div className="w-12 h-12 rounded-full bg-brand/15 border border-brand/30 flex items-center justify-center font-bold text-brand text-lg">{u.firstName[0]}</div>
          <div><div className="font-bold">{u.firstName} {u.lastName}</div><div className="tabular-mono text-xs text-muted">{prettyPhone(u.phone)}</div></div>
        </div>
        <div className="p-4 rounded-[12px] bg-elevated border border-bordercol space-y-2.5 text-xs">
          <Row label={t.profile.gender}>{t.login.genders[u.gender]}</Row>
          <Row label={t.profile.rating}>{u.ratingCount ? <><span className="text-warning font-semibold">★ {u.ratingAverage.toFixed(1)}</span> · {u.ratingCount} {t.profile.trips}</> : t.profile.noRating}</Row>
          <Row label={t.profile.organization}>{u.organization ? <b>{u.organization.name}</b> : t.profile.noOrganization}</Row>
          <Row label={t.profile.women}><Pill className={u.womenOptionEligible ? 'bg-women/10 text-women' : undefined}>{u.womenOptionEligible ? t.profile.eligible : t.profile.notEligible}</Pill></Row>
        </div>
        <form onSubmit={(e) => void save(e)} className="space-y-3">
          <div className="grid grid-cols-2 gap-2">
            {(['firstName', 'lastName'] as const).map((k) => <div key={k}><label className="label" htmlFor={k}>{t.login[k]}</label><input id={k} maxLength={LIMITS.name} value={form[k]} onChange={(e) => setForm({ ...form, [k]: e.target.value })} className="field h-10 px-3" /></div>)}
          </div>
          {error && <ErrorBox error={error} />}
          <button disabled={busy || !changed || !firstName || !lastName} className="btn-primary w-full h-10 text-xs">{busy ? <Spinner /> : t.common.save}</button>
        </form>
        <div className="flex items-center justify-between text-xs font-semibold text-muted"><span>{t.profile.language}</span><LangSwitch onChange={saveLocale} /></div>
      </div>
      <button type="button" disabled={leaving} onClick={() => { setLeaving(true); void logout(); }} className="btn-danger w-full h-11">{leaving ? <Spinner /> : <><LogOut className="w-4 h-4" />{t.profile.logout}</>}</button>
    </div>
  );
}
