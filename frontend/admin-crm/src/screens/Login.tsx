import { Eye, EyeOff, Lock, Moon, Sun } from 'lucide-react';
import { useState } from 'react';
import { toApiError, type ApiError } from '../api/http';
import { testLogin } from '../config';
import { useI18n } from '../i18n';
import { useRemaining } from '../lib/hooks';
import { formatMMSS } from '../lib/util';
import { useSession } from '../state/session';
import { cx, ErrorBox, LangSwitch, LogoMark, Spinner, useFieldError, useTheme } from '../ui/ui';

export function Login() {
  const { t, errorText } = useI18n();
  const { signIn, notice } = useSession();
  const { dark, toggle } = useTheme();
  const [email, setEmail] = useState(''), [password, setPassword] = useState('');
  const [show, setShow] = useState(false), [busy, setBusy] = useState(false), [touched, setTouched] = useState(false);
  const [error, setError] = useState<ApiError | null>(null);
  const left = useRemaining(error?.retryAt);
  const limited = error?.code === 'RATE_LIMIT_EXCEEDED', locked = left > 0;
  const fe = useFieldError(error);
  const emailErr = touched && !/^\S+@\S+\.\S+$/.test(email.trim()) ? t.login.badEmail : fe('email');
  const passErr = touched && !password ? t.login.needPassword : fe('password');

  async function submit() {
    setTouched(true);
    if (busy || locked || !/^\S+@\S+\.\S+$/.test(email.trim()) || !password) return;
    setBusy(true); setError(null);
    try { await signIn(email.trim(), password); } catch (e) { setError(toApiError(e)); setBusy(false); }
  }
  const input = 'w-full h-10 px-3 rounded-btn bg-elevated border border-bordercol text-sm focus:outline-none focus:border-brand disabled:opacity-60';

  return (
    <div className="min-h-dvh flex items-center justify-center p-4 bg-canvas">
      <div className="w-full max-w-md bg-surface border border-bordercol rounded-modal shadow-xl p-7 space-y-6">
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2.5"><LogoMark big /><div><h1 className="font-bold text-base leading-tight">{t.login.title}</h1><div className="text-xs text-muted">{t.login.sub}</div></div></div>
          <LangSwitch />
        </div>
        {notice && !error && <div role="alert" className="p-3 rounded-btn bg-warning/10 border border-warning/30 text-warning text-xs font-semibold">{notice === 'WRONG_AUDIENCE' ? t.login.wrongAudience : errorText(notice === 'UNAUTHORIZED' ? 'REFRESH_TOKEN_INVALID' : notice)}</div>}
        {limited && (locked || !error.retryAt) ? (
          <div role="alert" className="p-3.5 rounded-btn bg-danger/10 border border-danger/30 text-danger flex items-start gap-2.5"><Lock className="w-4 h-4 mt-0.5 shrink-0" /><div className="text-xs"><div className="font-bold">{t.login.lockTitle}</div><div className="mt-0.5">{locked ? <>{t.login.lockDesc} <strong className="tabular-mono">{formatMMSS(left)}</strong></> : t.login.lockNoTime}</div></div></div>
        ) : error && !limited && <ErrorBox error={error} />}
        <form className="space-y-4" noValidate onSubmit={(e) => { e.preventDefault(); void submit(); }}>
          <div>
            <label htmlFor="email" className="label">{t.login.email}</label>
            <input id="email" type="email" autoComplete="username" autoFocus value={email} disabled={locked} aria-invalid={!!emailErr} onChange={(e) => setEmail(e.target.value)} className={cx(input, emailErr && 'border-danger')} />
            {emailErr && <p className="mt-1 text-[11px] text-danger">{emailErr}</p>}
          </div>
          <div>
            <label htmlFor="password" className="label">{t.login.password}</label>
            <div className="relative">
              <input id="password" type={show ? 'text' : 'password'} autoComplete="current-password" value={password} disabled={locked} aria-invalid={!!passErr} onChange={(e) => setPassword(e.target.value)} className={cx(input, 'pr-10', passErr && 'border-danger')} />
              <button type="button" aria-label={show ? t.login.hidePassword : t.login.showPassword} onClick={() => setShow(!show)} className="absolute right-0 top-0 h-10 w-10 flex items-center justify-center text-muted">{show ? <EyeOff className="w-4 h-4" /> : <Eye className="w-4 h-4" />}</button>
            </div>
            {passErr && <p className="mt-1 text-[11px] text-danger">{passErr}</p>}
          </div>
          <button type="submit" disabled={busy || locked} className={cx('w-full h-10 rounded-btn font-semibold text-sm flex items-center justify-center gap-2', locked ? 'bg-bordercol text-muted cursor-not-allowed' : 'bg-brand hover:opacity-95 text-white disabled:opacity-70')}>{busy && <Spinner />}{t.login.btn}</button>
        </form>
        <div className="pt-4 border-t border-bordercol flex items-end justify-between gap-3 text-xs">
          {testLogin.value ? <div className="text-muted space-y-1"><div>{t.login.testHint}<span className="tabular-mono">{testLogin.value.password}</span></div><div className="flex flex-wrap gap-x-3">{testLogin.value.users.map((u) => <button key={u} type="button" className="font-semibold text-brand hover:underline" onClick={() => { setEmail(u); setPassword(testLogin.value!.password); }}>{u}</button>)}</div></div> : <span />}
          <button type="button" onClick={toggle} className="text-muted hover:text-txt flex items-center gap-1 shrink-0">{dark ? <Sun className="w-3.5 h-3.5" /> : <Moon className="w-3.5 h-3.5" />}{dark ? t.login.light : t.login.dark}</button>
        </div>
      </div>
    </div>
  );
}
