import { useQuery } from '@tanstack/react-query';
import { X } from 'lucide-react';
import { useState } from 'react';
import { api } from '../api/endpoints';
import { toApiError } from '../api/http';
import { DEFAULT_PREFIXES, LIMITS, type Settings as S } from '../api/types';
import { useI18n } from '../i18n';
import { useAction } from '../lib/hooks';
import { formatMMSS } from '../lib/util';
import { ErrorBox, Field, Forbidden, FormError, PageHead, Skeleton, Spinner, useFieldError, useToast } from '../ui/ui';

export function Settings() {
  const { t } = useI18n();
  const q = useQuery({ queryKey: ['settings'], queryFn: ({ signal }) => api.settings(signal), refetchOnWindowFocus: false });
  const err = q.error && toApiError(q.error);
  if (err?.status === 403) return <Forbidden />;
  return (
    <div className="max-w-2xl space-y-4">
      <PageHead title={t.settings.title} sub={t.settings.sub} admin />
      {err && <ErrorBox error={err} onRetry={() => void q.refetch()} />}
      {q.data ? <Form key={JSON.stringify(q.data)} s={q.data} /> : !err && <Skeleton className="h-72" />}
    </div>
  );
}

function Form({ s }: { s: S }) {
  const { t } = useI18n();
  const toast = useToast();
  const [rate, setRate] = useState(String(s.commissionRatePercent)), [disp, setDisp] = useState(String(s.dispatchOfferTimeoutSeconds)), [ttl, setTtl] = useState(String(s.quoteTtlSeconds));
  const [codes, setCodes] = useState(s.allowedKgPhonePrefixes), [text, setText] = useState(''), [addErr, setAddErr] = useState<string>();
  const r = rate.trim().replace(',', '.'), rateOk = /^\d+(\.\d{1,2})?$/.test(r) && Number(r) >= LIMITS.commission[0] && Number(r) <= LIMITS.commission[1];
  const int = (v: string, [min, max]: readonly [number, number]) => /^\d{1,6}$/.test(v.trim()) && Number(v) >= min && Number(v) <= max;
  const range = (text: string, [a, b]: readonly [number, number]) => text.replace('{a}', String(a)).replace('{b}', String(b));
  const same = codes.length === s.allowedKgPhonePrefixes.length && codes.every((c) => s.allowedKgPhonePrefixes.includes(c));
  const patch: Partial<S> = {
    ...(rateOk && Number(r) !== s.commissionRatePercent && { commissionRatePercent: Number(r) }),
    ...(int(disp, LIMITS.dispatch) && Number(disp) !== s.dispatchOfferTimeoutSeconds && { dispatchOfferTimeoutSeconds: Number(disp) }),
    ...(int(ttl, LIMITS.quoteTtl) && Number(ttl) !== s.quoteTtlSeconds && { quoteTtlSeconds: Number(ttl) }),
    ...(!same && { allowedKgPhonePrefixes: codes }),
  };
  const valid = rateOk && int(disp, LIMITS.dispatch) && int(ttl, LIMITS.quoteTtl) && codes.length > 0, dirty = Object.keys(patch).length > 0;
  const act = useAction(() => api.updateSettings(patch), () => toast(t.settings.saved));
  const fe = useFieldError(act.error);
  function add() {
    const next = text.split(/[\s,;]+/).filter(Boolean).map((x) => x.replace(/^(\+?996|0)(?=\d{3}$)/, ''));
    if (!next.length) return;
    if (next.some((x) => !/^\d{3}$/.test(x))) { setAddErr(t.settings.badPrefix); return; }
    const fresh = [...new Set(next)].filter((x) => !codes.includes(x));
    if (!fresh.length) { setAddErr(t.settings.dupPrefix); return; }
    setCodes([...codes, ...fresh].sort()); setText(''); setAddErr(undefined);
  }
  return (
    <form noValidate className="card p-5 space-y-4 text-xs" onSubmit={(e) => { e.preventDefault(); if (valid && dirty) void act.run(); }}>
      <div className="grid grid-cols-1 sm:grid-cols-3 gap-3">
        <Field label={t.settings.commission} inputMode="decimal" className="tabular-mono font-bold" value={rate} onChange={(e) => setRate(e.target.value)} error={rateOk ? fe('commissionRatePercent') : range(t.settings.range, LIMITS.commission)} />
        <Field label={t.settings.dispatch} inputMode="numeric" className="tabular-mono font-bold" value={disp} onChange={(e) => setDisp(e.target.value)} error={int(disp, LIMITS.dispatch) ? fe('dispatchOfferTimeoutSeconds') : range(t.settings.rangeInt, LIMITS.dispatch)} />
        <Field label={t.settings.quoteTtl} inputMode="numeric" className="tabular-mono font-bold" value={ttl} onChange={(e) => setTtl(e.target.value)} error={int(ttl, LIMITS.quoteTtl) ? fe('quoteTtlSeconds') : range(t.settings.rangeInt, LIMITS.quoteTtl)} hint={int(ttl, LIMITS.quoteTtl) ? `= ${formatMMSS(Number(ttl))} ${t.dash.min}` : undefined} />
      </div>
      <div className="space-y-2">
        <div className="flex items-center justify-between"><span className="text-muted font-semibold">{t.settings.prefixes} <span className="tabular-mono">({codes.length} {t.settings.codes})</span></span><button type="button" className="text-muted font-semibold underline" onClick={() => setCodes(DEFAULT_PREFIXES)}>{t.settings.restore}</button></div>
        <div className="flex flex-wrap gap-1.5 p-2.5 rounded-[8px] bg-elevated border border-bordercol max-h-56 overflow-y-auto">
          {codes.map((c) => <span key={c} data-prefix className="inline-flex items-center gap-1 pl-2 pr-1 py-0.5 rounded bg-surface border border-bordercol tabular-mono font-bold">{c}<button type="button" aria-label={`${t.common.remove} ${c}`} className="text-muted hover:text-danger p-0.5" onClick={() => setCodes(codes.filter((x) => x !== c))}><X className="w-3 h-3" /></button></span>)}
          {!codes.length && <span className="text-danger">{t.settings.noPrefixes}</span>}
        </div>
        <div className="flex gap-2 items-start"><div className="w-48"><input className="field tabular-mono" placeholder={t.settings.addPrefix} aria-label={t.settings.addPrefix} aria-invalid={!!addErr} value={text} onChange={(e) => { setText(e.target.value); setAddErr(undefined); }} onKeyDown={(e) => { if (e.key === 'Enter') { e.preventDefault(); add(); } }} /></div><button type="button" className="btn-line" onClick={add}>{t.settings.add}</button></div>
        {(addErr ?? fe('allowedKgPhonePrefixes')) && <p className="text-[11px] text-danger">{addErr ?? fe('allowedKgPhonePrefixes')}</p>}
      </div>
      <FormError error={act.error} known={['commissionRatePercent', 'dispatchOfferTimeoutSeconds', 'quoteTtlSeconds', 'allowedKgPhonePrefixes']} />
      <div className="flex gap-2">
        <button type="submit" disabled={act.busy || !valid || !dirty} className="btn-brand px-5">{act.busy && <Spinner className="w-3.5 h-3.5" />}{t.settings.save}</button>
        {(dirty || !valid) && <button type="button" className="btn-line" onClick={() => { setRate(String(s.commissionRatePercent)); setDisp(String(s.dispatchOfferTimeoutSeconds)); setTtl(String(s.quoteTtlSeconds)); setCodes(s.allowedKgPhonePrefixes); act.clear(); }}>{t.settings.reset}</button>}
      </div>
    </form>
  );
}
