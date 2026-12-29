import { ArrowRight, Check } from 'lucide-react';
import { useEffect, useRef, useState, type FormEvent } from 'react';
import { api } from '../api/endpoints';
import { toApiError, type ApiError } from '../api/http';
import { LIMITS, type Gender, type OtpRequestResult } from '../api/types';
import { config } from '../config';
import { useI18n } from '../i18n';
import { useCountdown } from '../lib/hooks';
import { formatMMSS, normalizePhone, prettyPhone, serverNow } from '../lib/util';
import { DecorativeMap } from '../map/DecorativeMap';
import { useSession } from '../state/session';
import { cx, ErrorBox, LangSwitch, Logo, Spinner } from '../ui/ui';

const GENDERS: Gender[] = ['FEMALE', 'MALE', 'UNSPECIFIED'];

export function Login() {
  const { t, errorText } = useI18n();
  const { state, signedIn } = useSession();
  const [phone, setPhone] = useState('+996 ');
  const [sent, setSent] = useState<OtpRequestResult | null>(null);
  const [resendAt, setResendAt] = useState<number | null>(null);
  const [blockedUntil, setBlockedUntil] = useState<number | null>(null);
  const [code, setCode] = useState('');
  const [name, setName] = useState({ firstName: '', lastName: '' });
  const [gender, setGender] = useState<Gender>('UNSPECIFIED');
  const [error, setError] = useState<ApiError | null>(null);
  const [phoneError, setPhoneError] = useState(false);
  const [touched, setTouched] = useState(false);
  const [busy, setBusy] = useState(false);
  const resendIn = useCountdown(resendAt);
  const blockedFor = useCountdown(blockedUntil);
  const isNew = sent ? !sent.isExistingUser : false;
  const notice = state.kind === 'guest' ? state.notice : null;

  // Номер водителя: сервер впустил, но этот сайт — нет. Возвращаемся к вводу номера.
  useEffect(() => { if (state.kind === 'guest' && state.notice) { setBusy(false); setSent(null); setError(null); } }, [state]);

  async function request(raw: string) {
    setBusy(true); setError(null); setPhoneError(false);
    try {
      const r = await api.requestOtp(raw);
      setSent(r); setCode(''); setBlockedUntil(null);
      setResendAt(serverNow() + r.resendCooldownSeconds * 1000);
    } catch (e) {
      const err = toApiError(e);
      if (err.code === 'RATE_LIMIT_EXCEEDED') setBlockedUntil(serverNow() + (err.retryAfterSeconds ?? 60) * 1000);
      else if (err.code === 'INVALID_KG_PHONE') setPhoneError(true);
      else setError(err);
    } finally { setBusy(false); }
  }
  function submitPhone(e: FormEvent) {
    e.preventDefault();
    if (!normalizePhone(phone)) { setPhoneError(true); return; }
    void request(phone.trim());
  }
  async function submitCode(e: FormEvent) {
    e.preventDefault();
    setTouched(true);
    const firstName = name.firstName.trim(), lastName = name.lastName.trim();
    if (code.length !== 6 || (isNew && (!firstName || !lastName))) return;
    setBusy(true); setError(null);
    try {
      signedIn(await api.verifyOtp({
        phone: sent!.normalizedPhone, otpCode: code, role: 'COMMUTER',
        ...(isNew ? { firstName, lastName, gender } : {}),
      }));
    } catch (e2) {
      const err = toApiError(e2);
      setError(err);
      if (err.code === 'OTP_INVALID' || err.code === 'OTP_EXPIRED') setCode('');
      setBusy(false);
    }
  }

  const input = (k: 'firstName' | 'lastName') => {
    const bad = touched && !name[k].trim();
    return (
      <div>
        <label className="label" htmlFor={k}>{t.login[k]}</label>
        <input id={k} maxLength={LIMITS.name} autoComplete={k === 'firstName' ? 'given-name' : 'family-name'} value={name[k]} aria-invalid={bad} onChange={(e) => setName({ ...name, [k]: e.target.value })} className="field h-10 px-3" />
        {bad && <p className="text-[11px] text-danger mt-1">{t.login.required}</p>}
      </div>
    );
  };

  return (
    <div className="flex-1 flex items-center justify-center p-4 sm:p-8 bg-canvas">
      <div className="w-full max-w-4xl grid grid-cols-1 md:grid-cols-2 bg-surface border border-bordercol rounded-card overflow-hidden shadow-2xl">
        <div className="relative h-44 sm:h-56 md:h-auto md:min-h-[440px] bg-elevated overflow-hidden border-b md:border-b-0 md:border-r border-bordercol">
          <div className="absolute inset-0"><DecorativeMap /></div>
          <div className="absolute inset-0 bg-gradient-to-t from-black/70 via-black/10 to-transparent pointer-events-none" />
          <div className="absolute bottom-4 left-4 right-4 flex items-center justify-between">
            <div className="inline-flex items-center gap-2 px-3 py-1.5 rounded-full bg-surface/90 backdrop-blur border border-bordercol text-xs font-medium">
              <span className="w-2 h-2 rounded-full bg-brand" />{t.login.mapTag}
            </div>
            <span className="tabular-mono text-[11px] font-semibold text-white/90 bg-black/50 px-2.5 py-1 rounded-full">42.8746° N</span>
          </div>
        </div>

        <div className="p-6 sm:p-8 flex flex-col justify-between">
          <div>
            <div className="flex items-center justify-between mb-6">
              <div className="flex items-center gap-2"><Logo /><span className="font-bold text-lg">Tulpar</span></div>
              <LangSwitch />
            </div>
            <h1 className="text-2xl font-bold tracking-tight mb-1">{t.login.title}</h1>
            <p className="text-sm text-muted mb-6">{t.login.subtitle}</p>

            <div className="space-y-3 mb-4 empty:hidden">
              {notice && !sent && <div role="alert" className="p-3 rounded-btn bg-warning/10 border border-warning/30 text-warning text-xs font-semibold">{notice === 'NOT_COMMUTER' ? t.login.notCommuter : errorText(notice)}</div>}
              {!!blockedFor && (
                <div role="alert" className="p-3 rounded-btn bg-danger/10 border border-danger/30 text-danger text-xs">
                  <div className="font-semibold">{t.login.errorTitle}</div>
                  <div>{t.login.errorDesc} <span className="tabular-mono font-bold">{formatMMSS(blockedFor)}</span></div>
                </div>
              )}
              {error && <ErrorBox error={error} />}
            </div>

            {!sent ? (
              <form onSubmit={submitPhone} className="space-y-4" noValidate>
                <div>
                  <label className="label" htmlFor="phone">{t.login.phoneLabel}</label>
                  <div className="relative">
                    <span className="absolute left-3 top-1/2 -translate-y-1/2 text-sm" aria-hidden>🇰🇬</span>
                    <input id="phone" type="tel" autoComplete="tel" inputMode="tel" autoFocus value={phone} aria-invalid={phoneError} aria-describedby="phone-err"
                      onChange={(e) => { setPhone(e.target.value); setPhoneError(false); }} placeholder="+996 XXX XXX XXX" className="field h-11 pl-10 pr-3 !text-sm tabular-mono" />
                  </div>
                  <p id="phone-err" className="text-[11px] text-danger mt-1 empty:hidden">{phoneError && errorText('INVALID_KG_PHONE')}</p>
                </div>
                <button disabled={busy || !!blockedFor} className="btn-primary w-full h-11 text-sm">{busy ? <Spinner /> : <><span>{t.login.sendOtp}</span><ArrowRight className="w-4 h-4" /></>}</button>
              </form>
            ) : (
              <form onSubmit={(e) => void submitCode(e)} className="space-y-4" noValidate>
                <div className="flex items-center justify-between gap-2">
                  <span className="text-xs text-muted">{t.login.otpSentTo} <strong className="tabular-mono text-txt">{prettyPhone(sent.normalizedPhone)}</strong></span>
                  <button type="button" onClick={() => { setSent(null); setError(null); setTouched(false); }} className="text-xs font-medium text-brand hover:underline shrink-0">{t.login.changePhone}</button>
                </div>
                <OtpInput value={code} onChange={setCode} label={t.login.otpTitle} invalid={touched && code.length !== 6} />
                {isNew && (
                  <div className="space-y-3 p-3 rounded-btn border border-bordercol">
                    <p className="text-xs font-medium">{t.login.newUser}</p>
                    <div className="grid grid-cols-2 gap-2">{input('firstName')}{input('lastName')}</div>
                    <fieldset>
                      <legend className="label">{t.login.gender}</legend>
                      <div className="grid grid-cols-3 gap-2">
                        {GENDERS.map((g) => (
                          <button key={g} type="button" aria-pressed={gender === g} onClick={() => setGender(g)}
                            className={cx('min-h-9 px-1 rounded-btn border text-[11px] font-semibold transition-colors', gender === g ? 'bg-brand/10 border-brand text-txt' : 'bg-elevated border-bordercol text-muted hover:text-txt')}>{t.login.genders[g]}</button>
                        ))}
                      </div>
                      <p className="text-[11px] text-muted mt-1.5">{t.login.genderHint}</p>
                    </fieldset>
                  </div>
                )}
                <div className="text-xs text-muted">
                  {resendIn ? <>{t.login.resendIn} <span className="tabular-mono font-semibold text-txt">{resendIn}s</span></>
                    : <button type="button" disabled={busy || !!blockedFor} onClick={() => void request(sent.normalizedPhone)} className="text-brand font-semibold disabled:opacity-60">{t.login.resendNow}</button>}
                </div>
                <button disabled={busy} className="btn-primary w-full h-11 text-sm">{busy ? <Spinner /> : <><span>{t.login.verify}</span><Check className="w-4 h-4" /></>}</button>
              </form>
            )}
          </div>
          {config.isMock && <p className="mt-6 pt-4 border-t border-bordercol text-[11px] text-muted">{t.login.testHint}</p>}
        </div>
      </div>
    </div>
  );
}

/** Шесть клеток из макета поверх одного настоящего поля: так без сюрпризов работают вставка, стирание и автозаполнение из СМС. */
function OtpInput({ value, onChange, label, invalid }: { value: string; onChange(v: string): void; label: string; invalid: boolean }) {
  const ref = useRef<HTMLInputElement>(null);
  const [focus, setFocus] = useState(false);
  useEffect(() => { if (!value) ref.current?.focus(); }, [value]);
  return (
    <div className="relative">
      <div className="grid grid-cols-6 gap-2" aria-hidden>
        {Array.from({ length: 6 }, (_, i) => (
          <div key={i} className={cx('h-12 flex items-center justify-center rounded-btn bg-elevated border text-lg font-bold tabular-mono', focus && i === Math.min(value.length, 5) ? 'border-brand' : invalid ? 'border-danger' : 'border-bordercol')}>{value[i]}</div>
        ))}
      </div>
      <input ref={ref} id="otp" type="text" inputMode="numeric" autoComplete="one-time-code" aria-label={label} aria-invalid={invalid} value={value}
        onFocus={() => setFocus(true)} onBlur={() => setFocus(false)} onChange={(e) => onChange(e.target.value.replace(/\D/g, '').slice(0, 6))}
        onSelect={(e) => { const el = e.currentTarget; if (el.selectionStart === el.selectionEnd) el.setSelectionRange(el.value.length, el.value.length); }}
        className="absolute inset-0 w-full h-full opacity-0 cursor-text" />
    </div>
  );
}
