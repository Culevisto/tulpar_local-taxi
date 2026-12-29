import { Copy, ExternalLink, QrCode, Trash2 } from 'lucide-react';
import QRCode from 'qrcode';
import { useCallback, useEffect, useRef, useState } from 'react';
import { api } from '../api/endpoints';
import { toApiError, type ApiError } from '../api/http';
import { COMPLAINT_CATEGORIES, LIMITS, type ComplaintCategory, type PaymentStatus, type QrIntent, type TripDto } from '../api/types';
import { useI18n } from '../i18n';
import { useCountdown, useIdempotent } from '../lib/hooks';
import { formatDateTime, formatMMSS, formatMoney } from '../lib/util';
import { cx, Dialog, ErrorBox, Skeleton, Spinner, useToast } from '../ui/ui';

// ------------------------------------------------------------------ отмена
export function CancelModal({ trip, onClose, onDone }: { trip: TripDto; onClose(): void; onDone(): Promise<void> }) {
  const { t } = useI18n();
  const toast = useToast();
  const [pick, setPick] = useState(0);
  const [other, setOther] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<ApiError | null>(null);
  const isOther = pick === t.cancel.reasons.length;
  const reason = isOther ? other.trim() : t.cancel.reasons[pick]!;
  async function go() {
    setBusy(true); setError(null);
    try { await api.cancelTrip(trip.id, reason); await onDone(); toast(t.cancel.done, 'danger'); onClose(); }
    catch (e) { setError(toApiError(e)); setBusy(false); void onDone(); }
  }
  return (
    <Dialog title={t.cancel.title} subtitle={t.cancel.subtitle} onClose={onClose}>
      <div className="space-y-2">
        {[...t.cancel.reasons, t.cancel.other].map((r, i) => (
          <label key={r} className={cx('flex items-center gap-2 h-10 px-3 rounded-btn border text-xs font-medium cursor-pointer', pick === i ? 'bg-brand/10 border-brand' : 'bg-elevated border-bordercol')}>
            <input type="radio" name="reason" checked={pick === i} onChange={() => setPick(i)} className="accent-[#14B8A6]" />{r}
          </label>
        ))}
        {isOther && <textarea rows={2} autoFocus maxLength={LIMITS.cancelReason} value={other} onChange={(e) => setOther(e.target.value)} aria-label={t.cancel.otherPlaceholder} placeholder={t.cancel.otherPlaceholder} className="field p-2.5" />}
      </div>
      {error && <ErrorBox error={error} />}
      <div className="grid grid-cols-2 gap-2">
        <button type="button" onClick={onClose} className="btn-ghost h-10">{t.cancel.keep}</button>
        <button type="button" disabled={busy || !reason} onClick={() => void go()} className="btn-danger h-10">{busy ? <Spinner /> : t.cancel.confirm}</button>
      </div>
    </Dialog>
  );
}

// ------------------------------------------------------------------ оплата по QR
export function QrModal({ trip, onClose, onPaid }: { trip: TripDto; onClose(): void; onPaid(s: PaymentStatus): void }) {
  const { t, errorText } = useI18n();
  const toast = useToast();
  const [intent, setIntent] = useState<QrIntent | null>(null);
  const [img, setImg] = useState('');
  const [error, setError] = useState<ApiError | null>(null);
  const [failed, setFailed] = useState(false);
  const [busy, setBusy] = useState(false);
  const left = useCountdown(intent?.expiresAt);
  const intentKey = useIdempotent(), confirmKey = useIdempotent();
  const started = useRef(false);

  const create = useCallback(async () => {
    setError(null); setFailed(false); setIntent(null); setImg('');
    try {
      const r = await intentKey(trip.id, (k) => api.qrIntent(trip.id, k));
      setIntent(r);
      setImg(await QRCode.toDataURL(r.qrPayload, { margin: 0, width: 320, color: { dark: '#0F172A', light: '#FFFFFF' } }));
    } catch (e) { setError(toApiError(e)); }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [trip.id]);
  useEffect(() => { if (!started.current) { started.current = true; void create(); } }, [create]);

  async function pay(outcome: 'SUCCESS' | 'FAILED') {
    setBusy(true); setError(null);
    try {
      const r = await confirmKey([intent!.paymentId, outcome], (k) => api.mockConfirm(intent!.paymentId, outcome, k));
      onPaid(r.status);
      if (r.status === 'PAID') { toast(t.qr.paid); onClose(); return; }
      setFailed(true);
    } catch (e) { setError(toApiError(e)); }
    setBusy(false);
  }
  const expired = left === 0;
  return (
    <Dialog title={t.qr.title} subtitle={t.qr.subtitle} onClose={onClose}>
      <div className="text-center space-y-4">
        {error?.code === 'FORBIDDEN' ? <p className="text-xs text-danger font-semibold">{t.qr.forbidden}</p> : error && <ErrorBox error={error} onRetry={intent ? undefined : () => void create()} />}
        <div className="w-44 h-44 mx-auto p-3 rounded-card bg-white border border-bordercol flex items-center justify-center">
          {img ? <img src={img} alt="QR" className={cx('w-full h-full', (expired || failed) && 'opacity-15')} /> : error ? <QrCode className="w-10 h-10 text-slate-300" /> : <Skeleton className="w-full h-full !bg-slate-200" />}
        </div>
        {intent && <div>
          <div className="tabular-mono text-2xl font-bold text-brand">{formatMoney(intent.amountMinorUnits, intent.currency)}</div>
          <div role="status" className={cx('text-xs mt-1 font-semibold', failed || expired ? 'text-danger' : 'text-warning')}>{failed ? t.qr.failedMsg : expired ? t.qr.expired : <span className="tabular-mono">{formatMMSS(left ?? 0)}</span>}</div>
        </div>}
        {intent && (failed || expired
          ? <button type="button" disabled={busy} onClick={() => { setBusy(false); void create(); }} className="btn-primary w-full h-10 text-xs">{t.qr.renew}</button>
          : <div className="space-y-2">
              <button type="button" disabled={busy} onClick={() => void pay('SUCCESS')} className="btn-primary w-full h-10 text-xs">{busy ? <Spinner /> : t.qr.success}</button>
              <button type="button" disabled={busy} onClick={() => void pay('FAILED')} className="text-xs text-muted underline">{t.qr.failed}</button>
            </div>)}
      </div>
      <span className="sr-only">{error && errorText(error.code)}</span>
    </Dialog>
  );
}

// ------------------------------------------------------------------ ссылка для близких
export function ShareModal({ trip, onClose, onChange }: { trip: TripDto; onClose(): void; onChange(): Promise<void> }) {
  const { t, lang } = useI18n();
  const toast = useToast();
  const [link, setLink] = useState(trip.shareTrip?.active ? { url: trip.shareTrip.shareUrl, expiresAt: trip.shareTrip.expiresAt } : null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<ApiError | null>(null);
  const field = useRef<HTMLInputElement>(null);
  const run = async (f: () => Promise<void>) => { setBusy(true); setError(null); try { await f(); void onChange(); } catch (e) { setError(toApiError(e)); } setBusy(false); };
  const create = () => run(async () => { const r = await api.share(trip.id); setLink({ url: r.shareUrl, expiresAt: r.expiresAt }); });
  const revoke = () => run(async () => { await api.revokeShare(trip.id); setLink(null); toast(t.share.revoked, 'danger'); });
  async function copy() {
    try { await navigator.clipboard.writeText(link!.url!); toast(t.share.copied); }
    catch {
      field.current?.select();
      if (document.execCommand('copy')) toast(t.share.copied); else toast(t.share.copyFailed, 'danger');
    }
  }
  return (
    <Dialog title={t.share.title} subtitle={t.share.desc} onClose={onClose}>
      {error && <ErrorBox error={error} />}
      {link && (link.url
        ? <input ref={field} readOnly value={link.url} aria-label={t.share.title} onFocus={(e) => e.target.select()} className="field h-10 px-3 tabular-mono" />
        : <p className="p-3 rounded-btn bg-elevated border border-bordercol text-xs text-muted">{t.share.hidden}</p>)}
      {link && <p className="text-[11px] text-muted">{t.share.validUntil} {formatDateTime(link.expiresAt, lang)}</p>}
      {link?.url ? (
        <div className="grid grid-cols-2 gap-2">
          <button type="button" onClick={() => void copy()} className="btn-primary h-10 text-xs"><Copy className="w-3.5 h-3.5" />{t.share.copy}</button>
          <button type="button" disabled={busy} onClick={() => void revoke()} className="btn-danger h-10"><Trash2 className="w-3.5 h-3.5" />{t.share.revoke}</button>
          <a href={link.url} target="_blank" rel="noreferrer" className="btn-ghost h-10 col-span-2"><ExternalLink className="w-3.5 h-3.5" />{t.share.open}</a>
        </div>
      ) : (
        <div className="space-y-2">
          <button type="button" disabled={busy} onClick={() => void create()} className="btn-primary w-full h-10 text-xs">{busy ? <Spinner /> : t.share.create}</button>
          {link && <button type="button" disabled={busy} onClick={() => void revoke()} className="btn-danger w-full h-10">{t.share.revoke}</button>}
        </div>
      )}
    </Dialog>
  );
}

// ------------------------------------------------------------------ оценка и жалоба
export function ComplaintForm({ tripId, onDone }: { tripId: string; onDone?: () => void }) {
  const { t } = useI18n();
  const toast = useToast();
  const [text, setText] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<ApiError | null>(null);
  const [category, setCategory] = useState<ComplaintCategory>('SAFETY');
  const len = text.trim().length, valid = len >= LIMITS.complaintMin;
  async function send() {
    setBusy(true); setError(null);
    try { await api.complain(tripId, category, text.trim()); toast(t.rate.complaintDone); setText(''); onDone?.(); }
    catch (e) { setError(toApiError(e)); }
    setBusy(false);
  }
  return (
    <div className="space-y-2">
      <div className="text-xs font-semibold text-muted" id="category">{t.rate.category}</div>
      <div className="grid grid-cols-3 gap-1.5" role="radiogroup" aria-labelledby="category">
        {COMPLAINT_CATEGORIES.map((c) => <button key={c} type="button" role="radio" aria-checked={category === c} onClick={() => setCategory(c)} className={cx('min-h-9 px-1.5 py-1 rounded-btn border text-[11px] font-semibold leading-tight', category === c ? 'bg-brand/10 border-brand text-brand' : 'bg-elevated border-bordercol text-muted')}>{t.rate.categories[c]}</button>)}
      </div>
      <label className="label !mb-0" htmlFor="complaint">{t.rate.complaintLabel}</label>
      <textarea id="complaint" rows={3} maxLength={LIMITS.complaintMax} value={text} onChange={(e) => setText(e.target.value)} placeholder={t.rate.complaintPlaceholder} className="field p-3" />
      <div className="flex justify-between text-[11px] text-muted"><span>{t.rate.length}</span><span className="tabular-mono">{len}/{LIMITS.complaintMax}</span></div>
      {error && <ErrorBox error={error} />}
      <button type="button" disabled={!valid || busy} onClick={() => void send()} className="btn-primary w-full h-10 text-xs !font-bold">{busy ? <Spinner /> : t.rate.submitComplaint}</button>
    </div>
  );
}

export function RateForm({ tripId, already, onDone }: { tripId: string; already: boolean; onDone?: () => void }) {
  const { t, errorText } = useI18n();
  const toast = useToast();
  const [score, setScore] = useState(5);
  const [comment, setComment] = useState('');
  const [busy, setBusy] = useState(false);
  const [finished, setFinished] = useState<'done' | 'already' | null>(already ? 'already' : null);
  const [error, setError] = useState<ApiError | null>(null);
  async function send() {
    setBusy(true); setError(null);
    try { await api.rate(tripId, score, comment.trim()); toast(t.rate.done); setFinished('done'); onDone?.(); }
    catch (e) { const err = toApiError(e); if (err.code === 'RATING_ALREADY_SUBMITTED') setFinished('already'); else setError(err); }
    setBusy(false);
  }
  if (finished) return <p role="status" className="p-3 rounded-btn bg-success/10 text-success text-xs font-semibold text-center">{finished === 'done' ? t.rate.done : errorText('RATING_ALREADY_SUBMITTED')}</p>;
  return (
    <div className="space-y-3">
      <div className="flex items-center justify-center gap-2" role="radiogroup" aria-label={t.rate.star}>
        {[1, 2, 3, 4, 5].map((n) => <button key={n} type="button" role="radio" aria-checked={score === n} aria-label={`${t.rate.star}: ${n}`} onClick={() => setScore(n)} className={cx('text-3xl transition-transform hover:scale-110', n <= score ? 'text-warning' : 'text-bordercol')}>★</button>)}
      </div>
      <textarea rows={2} maxLength={LIMITS.ratingComment} value={comment} onChange={(e) => setComment(e.target.value)} aria-label={t.rate.comment} placeholder={t.rate.comment} className="field p-2.5" />
      {error && <ErrorBox error={error} />}
      <button type="button" disabled={busy} onClick={() => void send()} className="btn-primary w-full h-10 text-xs !font-bold">{busy ? <Spinner /> : t.rate.submit}</button>
    </div>
  );
}

export function RateModal({ trip, start, onClose, onRated }: { trip: TripDto; start: 'rate' | 'report'; onClose(): void; onRated(): void }) {
  const { t } = useI18n();
  const [tab, setTab] = useState(start);
  const name = trip.driver?.firstName;
  return (
    <Dialog title={t.rate.title} subtitle={name ? `${t.rate.subtitle} ${name}` : t.rate.subtitle} onClose={onClose}>
      <div className="grid grid-cols-2 p-1 bg-elevated border border-bordercol rounded-btn">
        {(['rate', 'report'] as const).map((k) => <button key={k} type="button" aria-pressed={tab === k} onClick={() => setTab(k)} className={cx('py-1.5 rounded-[8px] text-xs font-bold', tab === k ? 'bg-surface shadow-sm' : 'text-muted')}>{k === 'rate' ? t.rate.tabRate : t.rate.tabReport}</button>)}
      </div>
      {tab === 'report' ? <ComplaintForm tripId={trip.id} onDone={onClose} />
        : trip.status === 'COMPLETED' ? <RateForm tripId={trip.id} already={trip.myRatingSubmitted} onDone={() => { onRated(); onClose(); }} />
        : <p className="p-3 rounded-btn bg-elevated border border-bordercol text-xs text-muted text-center">{t.rate.onlyCompleted}</p>}
    </Dialog>
  );
}
