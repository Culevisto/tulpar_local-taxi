import { Bug } from 'lucide-react';
import { useState } from 'react';
import { ERROR_CODES, type ErrorCode } from '../api/types';
import { useI18n } from '../i18n';
import { cx, Dialog, Switch, useToast } from '../ui/ui';
import { expireAccessTokens, getSettings, resetMock, updateSettings, type MockSettings } from './server';

/** Пульт тестового режима. В режиме live этот код не загружается. */
export function TestPanel() {
  const { t } = useI18n();
  const toast = useToast();
  const [open, setOpen] = useState(false);
  const [s, setS] = useState(getSettings);
  const set = (p: Partial<MockSettings>) => { updateSettings(p); setS(getSettings()); };
  const choice = <K extends keyof MockSettings>(k: K, label: string, opts: [MockSettings[K], string][]) => (
    <div>
      <div className="label">{label}</div>
      <div className="flex gap-2">{opts.map(([v, text]) => <button key={String(v)} type="button" aria-pressed={s[k] === v} onClick={() => set({ [k]: v } as Partial<MockSettings>)} className={cx('flex-1 min-h-9 px-1 rounded-btn border text-[11px] font-semibold', s[k] === v ? 'bg-brand/10 border-brand' : 'bg-elevated border-bordercol text-muted')}>{text}</button>)}</div>
    </div>
  );
  return <>
    <button type="button" onClick={() => { setS(getSettings()); setOpen(true); }} className="fixed bottom-4 left-4 sm:left-1/2 sm:-translate-x-1/2 z-40 inline-flex items-center gap-1.5 px-3 py-2 rounded-full bg-surface/95 border border-warning/50 text-warning text-xs font-semibold shadow-lg"><Bug className="w-3.5 h-3.5" />{t.test.title}</button>
    {open && (
      <Dialog title={t.test.title} subtitle={t.test.desc} onClose={() => setOpen(false)}>
        {choice('nextTrip', t.test.next, [['NORMAL', t.test.nextNormal], ['NO_DRIVER', t.test.nextNoDriver], ['DRIVER_CANCELS', t.test.nextCancel]])}
        {choice('speed', t.test.speed, [[1, t.test.normal], [4, t.test.fast]])}
        {choice('quoteTtlSeconds', t.test.quote, [[300, t.test.quote5], [15, t.test.quote15]])}
        <div className="flex items-center justify-between text-xs font-semibold"><span>{t.test.offline}</span><Switch label={t.test.offline} checked={s.offline} onChange={(offline) => set({ offline })} /></div>
        <div><label className="label" htmlFor="next-error">{t.test.error}</label>
          <select id="next-error" value={s.nextError ?? ''} onChange={(e) => set({ nextError: (e.target.value || null) as ErrorCode | null })} className="field h-10 px-3"><option value="">{t.test.none}</option>{ERROR_CODES.map((c) => <option key={c}>{c}</option>)}</select></div>
        <div className="grid grid-cols-2 gap-2">
          <button type="button" onClick={() => { expireAccessTokens(); toast(t.test.expired); }} className="btn-ghost min-h-10 px-2">{t.test.expire}</button>
          <button type="button" onClick={() => { resetMock(); location.reload(); }} className="btn-danger min-h-10 px-2">{t.test.reset}</button>
        </div>
      </Dialog>
    )}
  </>;
}
