import { AlertCircle, AlertTriangle, CheckCircle2, LoaderCircle, Moon, Navigation, RotateCw, Sun, X } from 'lucide-react';
import { createContext, useCallback, useContext, useEffect, useId, useRef, useState, type ReactNode } from 'react';
import type { ApiError } from '../api/http';
import type { TripStatus } from '../api/types';
import { useI18n } from '../i18n';
import { storage } from '../lib/util';

export const cx = (...c: (string | false | null | undefined)[]) => c.filter(Boolean).join(' ');

// ------------------------------------------------------------------ всплывающие сообщения
type Toast = { id: number; msg: string; kind: 'success' | 'danger' };
const ToastCtx = createContext<(msg: string, kind?: Toast['kind']) => void>(() => {});
export const useToast = () => useContext(ToastCtx);
export function ToastProvider({ children }: { children: ReactNode }) {
  const [list, setList] = useState<Toast[]>([]);
  const next = useRef(0);
  const push = useCallback((msg: string, kind: Toast['kind'] = 'success') => {
    const id = next.current++;
    setList((l) => [...l, { id, msg, kind }]);
    setTimeout(() => setList((l) => l.filter((x) => x.id !== id)), kind === 'danger' ? 5000 : 2800);
  }, []);
  return (
    <ToastCtx.Provider value={push}>
      {children}
      <div aria-live="polite" className="fixed bottom-5 right-5 left-5 sm:left-auto z-[2000] flex flex-col items-end gap-2 pointer-events-none">
        {list.map((x) => (
          <div key={x.id} className={cx('flex items-center gap-2 px-4 py-2.5 rounded-btn bg-surface border shadow-lg text-sm font-medium', x.kind === 'danger' ? 'border-danger/40 text-danger' : 'border-brand/40 text-brand')}>
            {x.kind === 'danger' ? <AlertCircle className="w-4 h-4 shrink-0" /> : <CheckCircle2 className="w-4 h-4 shrink-0" />}
            <span>{x.msg}</span>
          </div>
        ))}
      </div>
    </ToastCtx.Provider>
  );
}

// ------------------------------------------------------------------ мелочи
export const Spinner = ({ className = 'w-4 h-4' }) => <LoaderCircle className={cx('animate-spin', className)} aria-hidden />;
export const Skeleton = ({ className = '' }) => <div className={cx('animate-pulse rounded-btn bg-elevated', className)} />;

export function Logo({ small }: { small?: boolean }) {
  return (
    <span className={cx('rounded-btn bg-brand/15 border border-brand/30 flex items-center justify-center text-brand', small ? 'w-7 h-7' : 'w-8 h-8')}>
      <Navigation className={small ? 'w-3.5 h-3.5' : 'w-4 h-4'} aria-hidden />
    </span>
  );
}

export function LangSwitch({ onChange }: { onChange?: (l: 'en' | 'ky') => void }) {
  const { lang, setLang, t } = useI18n();
  return (
    <div className="flex items-center bg-elevated border border-bordercol rounded-full p-0.5" role="group" aria-label={t.common.language}>
      {(['en', 'ky'] as const).map((l) => (
        <button key={l} type="button" aria-pressed={lang === l} onClick={() => { if (l !== lang) { setLang(l); onChange?.(l); } }}
          className={cx('px-2.5 py-1 rounded-full text-xs font-semibold transition-colors', lang === l ? 'bg-surface text-txt shadow-sm' : 'text-muted hover:text-txt')}>{l.toUpperCase()}</button>
      ))}
    </div>
  );
}

export function ThemeButton() {
  const { t } = useI18n();
  const [dark, setDark] = useState(() => document.documentElement.classList.contains('dark'));
  return (
    <button type="button" aria-label={t.common.theme} title={t.common.theme}
      onClick={() => { document.documentElement.classList.toggle('dark', !dark); storage.set('tulpar.theme', dark ? 'light' : 'dark'); setDark(!dark); }}
      className="w-8 h-8 rounded-full bg-elevated border border-bordercol flex items-center justify-center text-muted hover:text-txt transition-colors shrink-0">
      {dark ? <Sun className="w-4 h-4" /> : <Moon className="w-4 h-4" />}
    </button>
  );
}

export function ErrorBox({ error, onRetry }: { error: ApiError; onRetry?: () => void }) {
  const { t, errorText } = useI18n();
  return (
    <div role="alert" className="p-3 rounded-btn bg-danger/10 border border-danger/30 flex items-start gap-2.5 text-danger">
      <AlertTriangle className="w-4 h-4 mt-0.5 shrink-0" />
      <div className="min-w-0 flex-1">
        <div className="text-xs font-semibold">{errorText(error.code)}</div>
        {error.traceId && error.status >= 500 && <div className="text-[10px] opacity-80 break-all">{t.common.requestId}: <span className="tabular-mono">{error.traceId}</span></div>}
      </div>
      {onRetry && <button type="button" onClick={onRetry} className="text-xs font-bold underline flex items-center gap-1 shrink-0"><RotateCw className="w-3 h-3" />{t.common.retry}</button>}
    </div>
  );
}

export function EmptyState({ icon, title, desc, children, tone = 'muted' }: { icon: ReactNode; title: string; desc?: string; children?: ReactNode; tone?: 'muted' | 'success' | 'danger' }) {
  return (
    <div className="bg-surface border border-bordercol rounded-card p-8 sm:p-12 text-center space-y-4">
      <div className={cx('w-12 h-12 mx-auto rounded-full border flex items-center justify-center', tone === 'success' ? 'bg-success/15 border-success/30 text-success' : tone === 'danger' ? 'bg-danger/10 border-danger/30 text-danger' : 'bg-elevated border-bordercol text-muted')}>{icon}</div>
      <h2 className="text-lg font-bold">{title}</h2>
      {desc && <p className="text-sm text-muted max-w-sm mx-auto">{desc}</p>}
      {children}
    </div>
  );
}

export const statusTone = (s: TripStatus) =>
  s === 'COMPLETED' ? 'bg-success/10 text-success' : s === 'CANCELLED' || s === 'NO_DRIVER_FOUND' ? 'bg-danger/10 text-danger' : 'bg-accent/10 text-accent';
export const Pill = ({ children, className }: { children: ReactNode; className?: string }) =>
  <span className={cx('px-2 py-0.5 rounded-full text-[11px] font-semibold', className ?? 'bg-elevated border border-bordercol text-muted')}>{children}</span>;

export function Row({ label, children, className }: { label: ReactNode; children: ReactNode; className?: string }) {
  return <div className={cx('flex justify-between gap-3', className)}><span className="text-muted">{label}</span><span className="text-right">{children}</span></div>;
}

export function Switch({ checked, onChange, label, disabled, tone = 'brand' }: { checked: boolean; onChange(v: boolean): void; label: string; disabled?: boolean; tone?: 'brand' | 'women' }) {
  return (
    <button type="button" role="switch" aria-checked={checked} aria-label={label} disabled={disabled} onClick={() => onChange(!checked)}
      className={cx('relative w-11 h-6 rounded-full transition-colors shrink-0 disabled:opacity-50 disabled:cursor-not-allowed', checked ? (tone === 'women' ? 'bg-women' : 'bg-brand') : 'bg-bordercol')}>
      <span className={cx('absolute top-0.5 left-0.5 w-5 h-5 rounded-full bg-white shadow transition-transform', checked && 'translate-x-5')} />
    </button>
  );
}

// ------------------------------------------------------------------ окно поверх страницы
export function Dialog({ title, subtitle, onClose, children, side }: { title: string; subtitle?: string; onClose(): void; children: ReactNode; side?: boolean }) {
  const { t } = useI18n();
  const ref = useRef<HTMLDialogElement>(null);
  const id = useId();
  useEffect(() => {
    const d = ref.current!;
    if (!d.open) d.showModal();
    return () => d.close();
  }, []);
  return (
    <dialog ref={ref} aria-labelledby={id} onCancel={(e) => { e.preventDefault(); onClose(); }}
      onMouseDown={(e) => { if (e.target === e.currentTarget) onClose(); }}
      className={cx('text-txt backdrop:bg-black/60 backdrop:backdrop-blur-sm bg-surface border-bordercol shadow-2xl p-0',
        side ? 'ml-auto mr-0 my-0 h-dvh max-h-none w-full max-w-md border-l' : 'm-auto w-[calc(100%-2rem)] max-w-sm border rounded-card')}>
      <div className={cx('space-y-4', side ? 'p-6' : 'p-5')}>
        <div className="flex items-start justify-between gap-3">
          <div>
            <h2 id={id} className="text-lg font-bold">{title}</h2>
            {subtitle && <p className="text-xs text-muted mt-0.5">{subtitle}</p>}
          </div>
          <button type="button" onClick={onClose} aria-label={t.common.close} className="w-8 h-8 rounded-full bg-elevated flex items-center justify-center text-muted hover:text-txt shrink-0"><X className="w-4 h-4" /></button>
        </div>
        {children}
      </div>
    </dialog>
  );
}
