import { useQueryClient } from '@tanstack/react-query';
import { Bug } from 'lucide-react';
import { useState } from 'react';
import { session } from '../api/http';
import { ERROR_CODES, type ErrorCode } from '../api/types';
import { useI18n } from '../i18n';
import { Dialog, Switch, useToast } from '../ui/ui';
import { clearLocks, expireAccessTokens, getSettings, resetMock, revokeSessions, updateSettings, type MockSettings } from './server';

/** Пульт тестового режима. В режимах local и prod этот код не загружается. */
export function TestPanel() {
  const { t } = useI18n();
  const toast = useToast();
  const qc = useQueryClient();
  const [open, setOpen] = useState(false), [s, setS] = useState(getSettings);
  const set = (p: Partial<MockSettings>) => { updateSettings(p); setS(getSettings()); };
  const close = () => { setOpen(false); void qc.invalidateQueries(); };
  const toggle = (k: 'offline' | 'slow' | 'empty', label: string) => <div className="flex items-center justify-between text-xs font-semibold"><span>{label}</span><Switch label={label} checked={s[k]} onChange={(v) => set({ [k]: v })} /></div>;
  return <>
    <button type="button" onClick={() => { setS(getSettings()); setOpen(true); }} className="fixed bottom-4 left-1/2 -translate-x-1/2 z-30 inline-flex items-center gap-1.5 px-3 py-2 rounded-full bg-surface/95 border border-warning/50 text-warning text-xs font-semibold shadow-lg"><Bug className="w-3.5 h-3.5" />{t.test.title}</button>
    {open && (
      <Dialog title={t.test.title} onClose={close}>
        <p className="text-xs text-muted">{t.test.desc}</p>
        {toggle('offline', t.test.offline)}{toggle('slow', t.test.slow)}{toggle('empty', t.test.empty)}
        <div><label className="label" htmlFor="next-error">{t.test.error}</label><select id="next-error" className="field" value={s.nextError ?? ''} onChange={(e) => set({ nextError: (e.target.value || null) as ErrorCode | null })}><option value="">{t.test.none}</option>{ERROR_CODES.map((c) => <option key={c}>{c}</option>)}</select></div>
        <div className="grid grid-cols-2 gap-2">
          <button type="button" className="btn-line px-1" onClick={() => { expireAccessTokens(); toast(t.test.expired); }}>{t.test.expire}</button>
          <button type="button" className="btn-line px-1" onClick={() => { clearLocks(); toast(t.test.unlocked); }}>{t.test.unlock}</button>
          <button type="button" className="btn-line px-1" onClick={() => { revokeSessions(); close(); }}>{t.test.revoke}</button>
          <button type="button" className="btn-danger-o px-1" onClick={() => { resetMock(); session.clear(); location.reload(); }}>{t.test.reset}</button>
        </div>
      </Dialog>
    )}
  </>;
}
