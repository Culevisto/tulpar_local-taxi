import { AlertCircle, AlertTriangle, CheckCircle2, Copy, Inbox, LoaderCircle, Moon, RotateCw, ShieldCheck, ShieldX, Sun, X } from 'lucide-react';
import { createContext, useCallback, useContext, useEffect, useId, useRef, useState, type InputHTMLAttributes, type ReactNode } from 'react';
import type { ApiError } from '../api/http';
import type { ComplaintStatus, DriverVerification, TripStatus } from '../api/types';
import { useI18n } from '../i18n';
import type { Dict } from '../i18n/en';
import { useRemaining, type Pages } from '../lib/hooks';
import { formatMMSS, parseJsonString, shortId, storage } from '../lib/util';

export const cx = (...c: (string | false | null | undefined)[]) => c.filter(Boolean).join(' ');

// ------------------------------------------------------------------ всплывающие сообщения
type Toast = { id: number; msg: string; kind: 'success' | 'danger' };
const ToastCtx = createContext<(msg: string, kind?: Toast['kind']) => void>(() => {});
export const useToast = () => useContext(ToastCtx);
export function ToastProvider({ children }: { children: ReactNode }) {
  const [list, setList] = useState<Toast[]>([]);
  const next = useRef(0), box = useRef<HTMLDivElement>(null);
  const push = useCallback((msg: string, kind: Toast['kind'] = 'success') => {
    const id = next.current++;
    setList((l) => [...l, { id, msg, kind }]);
    setTimeout(() => setList((l) => l.filter((x) => x.id !== id)), kind === 'danger' ? 5000 : 2800);
  }, []);
  useEffect(() => {
    // popover поднимает сообщение поверх открытых окон <dialog>
    const el = box.current;
    if (!el?.showPopover) return;
    if (el.matches(':popover-open')) el.hidePopover();
    if (list.length) el.showPopover();
  }, [list]);
  return (
    <ToastCtx.Provider value={push}>
      {children}
      <div ref={box} popover="manual" aria-live="polite" className={cx('fixed inset-auto bottom-5 right-5 m-0 p-0 border-0 bg-transparent overflow-visible flex-col items-end gap-2 pointer-events-none', list.length ? 'flex' : 'hidden')}>
        {list.map((x) => (
          <div key={x.id} data-toast className={cx('flex items-center gap-2 px-4 py-2.5 rounded-btn bg-surface border shadow-lg text-xs font-semibold', x.kind === 'danger' ? 'border-danger/40 text-danger' : 'border-brand/40 text-brand')}>
            {x.kind === 'danger' ? <AlertCircle className="w-4 h-4 shrink-0" /> : <CheckCircle2 className="w-4 h-4 shrink-0" />}<span>{x.msg}</span>
          </div>
        ))}
      </div>
    </ToastCtx.Provider>
  );
}

// ------------------------------------------------------------------ мелочи
export const Spinner = ({ className = 'w-4 h-4' }) => <LoaderCircle className={cx('animate-spin', className)} aria-hidden />;
export const Skeleton = ({ className = '' }) => <div className={cx('animate-pulse rounded-btn bg-elevated', className)} />;
export const LogoMark = ({ big }: { big?: boolean }) => (
  <div className={cx('rounded-btn bg-brand/15 border border-brand/30 flex items-center justify-center text-brand shrink-0', big ? 'w-9 h-9' : 'w-8 h-8')}><ShieldCheck className={big ? 'w-5 h-5' : 'w-4 h-4'} /></div>
);

export function LangSwitch() {
  const { lang, setLang, t } = useI18n();
  return (
    <div className="inline-flex p-0.5 bg-elevated border border-bordercol rounded-full" role="group" aria-label={t.common.language}>
      {(['en', 'ky'] as const).map((l) => (
        <button key={l} type="button" aria-pressed={lang === l} onClick={() => l !== lang && setLang(l)}
          className={cx('px-2.5 py-1 rounded-full text-[11px] font-semibold', lang === l ? 'bg-surface text-txt shadow-sm' : 'text-muted')}>{l.toUpperCase()}</button>
      ))}
    </div>
  );
}

export function useTheme() {
  const [dark, setDark] = useState(() => document.documentElement.classList.contains('dark'));
  return { dark, toggle() { document.documentElement.classList.toggle('dark', !dark); storage.set('tulpar.crm.theme', dark ? 'light' : 'dark'); setDark(!dark); } };
}
export function ThemeButton() {
  const { t } = useI18n();
  const { dark, toggle } = useTheme();
  return <button type="button" aria-label={t.common.theme} title={t.common.theme} onClick={toggle} className="w-8 h-8 rounded-full bg-elevated border border-bordercol flex items-center justify-center text-muted hover:text-txt">{dark ? <Sun className="w-4 h-4" /> : <Moon className="w-4 h-4" />}</button>;
}

export function PageHead({ title, sub, admin, children }: { title: string; sub: string; admin?: boolean; children?: ReactNode }) {
  const { t } = useI18n();
  return (
    <div className="flex flex-col lg:flex-row lg:items-center justify-between gap-3">
      <div>
        <div className="flex items-center gap-2 flex-wrap"><h1 className="text-xl font-bold tracking-tight">{title}</h1>{admin && <span className="px-2 py-0.5 rounded-full bg-danger/10 text-danger text-[10px] font-bold">{t.adminOnly}</span>}</div>
        <p className="text-xs text-muted">{sub}</p>
      </div>
      {children && <div className="flex flex-wrap items-center gap-2">{children}</div>}
    </div>
  );
}

export function Segmented<T extends string>({ value, onChange, options, label }: { value: T; onChange(v: NoInfer<T>): void; options: { value: NoInfer<T>; label: string; disabled?: boolean; title?: string }[]; label: string }) {
  return (
    <div className="inline-flex p-0.5 bg-elevated border border-bordercol rounded-btn" role="group" aria-label={label}>
      {options.map((o) => (
        <button key={o.value} type="button" aria-pressed={value === o.value} disabled={o.disabled} title={o.title} onClick={() => onChange(o.value)}
          className={cx('px-2.5 py-1 rounded-[8px] text-[11px] font-bold disabled:opacity-40 disabled:cursor-not-allowed', value === o.value ? 'bg-surface text-txt shadow-sm' : 'text-muted hover:text-txt')}>{o.label}</button>
      ))}
    </div>
  );
}
export function Tabs<T extends string>({ value, onChange, options, label }: { value: T; onChange(v: NoInfer<T>): void; options: { value: NoInfer<T>; label: string }[]; label: string }) {
  return (
    <div className="flex flex-wrap gap-2 border-b border-bordercol pb-2" role="group" aria-label={label}>
      {options.map((o) => <button key={o.value} type="button" aria-pressed={value === o.value} onClick={() => onChange(o.value)} className={cx('px-3.5 py-1.5 rounded-btn text-xs font-bold', value === o.value ? 'bg-brand text-white' : 'bg-elevated text-muted hover:text-txt')}>{o.label}</button>)}
    </div>
  );
}

const TONES = { success: 'bg-success/15 text-success', warning: 'bg-warning/15 text-warning', danger: 'bg-danger/15 text-danger', accent: 'bg-accent/15 text-accent', women: 'bg-women/15 text-women', plain: 'bg-elevated border border-bordercol' } as const;
export type Tone = keyof typeof TONES;
export const Pill = ({ tone = 'plain', children }: { tone?: Tone; children: ReactNode }) => <span className={cx('px-2 py-0.5 rounded-full text-[10px] font-bold whitespace-nowrap', TONES[tone])}>{children}</span>;
export const driverTone = (s: DriverVerification): Tone => (s === 'VERIFIED' ? 'success' : s === 'PENDING_VERIFICATION' ? 'warning' : s === 'UNSUBMITTED' ? 'plain' : 'danger');
export const tripTone = (s: TripStatus): Tone => (s === 'COMPLETED' ? 'success' : s === 'CANCELLED' || s === 'NO_DRIVER_FOUND' ? 'danger' : 'accent');
export const complaintTone = (s: ComplaintStatus): Tone => (s === 'OPEN' ? 'warning' : s === 'IN_REVIEW' ? 'accent' : s === 'RESOLVED' ? 'success' : 'plain');

export function Row({ label, children }: { label: ReactNode; children: ReactNode }) {
  return <div className="flex justify-between gap-3"><span className="text-muted shrink-0">{label}</span><span className="text-right min-w-0 break-words font-semibold">{children}</span></div>;
}
export function Id({ id, className }: { id: string | null | undefined; className?: string }) {
  return <span title={id ?? ''} className={cx('tabular-mono font-bold', className ?? 'text-muted')}>{shortId(id)}</span>;
}
export function CopyId({ id }: { id: string }) {
  const { t } = useI18n();
  const toast = useToast();
  if (!id) return null;
  return <button type="button" title={`${t.block.copy}: ${id}`} aria-label={t.block.copy} className="text-muted hover:text-brand align-middle ml-1"
    onClick={() => { navigator.clipboard?.writeText(id).then(() => toast(t.block.copied), () => window.prompt(t.block.copy, id)); }}><Copy className="w-3 h-3" /></button>;
}
export function Raw({ data }: { data: unknown }) {
  const { t } = useI18n();
  return <details className="text-xs"><summary className="cursor-pointer text-muted font-semibold">{t.common.raw}</summary><pre className="mt-2 tabular-mono text-[11px] p-2 rounded bg-elevated border border-bordercol overflow-x-auto max-h-72">{JSON.stringify(data, null, 2)}</pre></details>;
}
/** JSON-строка сервера в виде пар «ключ: значение». */
export function JsonFacts({ json }: { json: string | null }) {
  const v = parseJsonString(json);
  if (v === null || v === '') return null;
  if (typeof v !== 'object' || Array.isArray(v)) return <div className="text-muted break-words">{typeof v === 'string' ? v : JSON.stringify(v)}</div>;
  return <>{Object.entries(v).map(([k, x]) => <div key={k} className="text-muted break-words"><span className="tabular-mono">{k}:</span> {typeof x === 'string' ? x : JSON.stringify(x)}</div>)}</>;
}
export function Switch({ checked, onChange, label, tone = 'brand' }: { checked: boolean; onChange(v: boolean): void; label: string; tone?: 'brand' | 'women' }) {
  return (
    <button type="button" role="switch" aria-checked={checked} aria-label={label} onClick={() => onChange(!checked)} className={cx('relative w-11 h-6 rounded-full shrink-0 transition-colors', checked ? (tone === 'women' ? 'bg-women' : 'bg-brand') : 'bg-bordercol')}>
      <span className={cx('absolute top-0.5 left-0.5 w-5 h-5 rounded-full bg-white shadow transition-transform', checked && 'translate-x-5')} />
    </button>
  );
}

// ------------------------------------------------------------------ состояния
export function ErrorBox({ error, onRetry }: { error: ApiError; onRetry?: () => void }) {
  const { t, errorText } = useI18n();
  const left = useRemaining(error.retryAt);
  return (
    <div role="alert" className="p-3 rounded-btn bg-danger/10 border border-danger/30 flex items-start gap-2.5 text-danger text-xs">
      <AlertTriangle className="w-4 h-4 mt-px shrink-0" />
      <div className="min-w-0 flex-1">
        <div className="font-semibold">{specificText(t.fieldCodes, error.message, ...error.fieldErrors.map((f) => f.code)) ?? errorText(error.code)}</div>
        {left > 0 && <div className="mt-0.5">{t.common.retryIn}: <strong className="tabular-mono">{formatMMSS(left)}</strong></div>}
        {error.traceId && (error.status >= 500 || error.code === 'UNKNOWN') && <div className="text-[10px] opacity-80 break-all">{t.common.requestId}: <span className="tabular-mono">{error.traceId}</span></div>}
      </div>
      {onRetry && <button type="button" disabled={left > 0} onClick={onRetry} className="font-bold underline flex items-center gap-1 shrink-0 disabled:opacity-50"><RotateCw className="w-3 h-3" />{t.common.retry}</button>}
    </div>
  );
}
export function Empty({ title, hint }: { title: string; hint?: string }) {
  return <div className="p-10 text-center space-y-2"><div className="w-11 h-11 mx-auto rounded-full bg-elevated border border-bordercol flex items-center justify-center text-muted"><Inbox className="w-5 h-5" /></div><div className="text-sm font-bold">{title}</div>{hint && <p className="text-xs text-muted">{hint}</p>}</div>;
}
export function Forbidden({ action }: { action?: ReactNode }) {
  const { t } = useI18n();
  return <div className="card p-10 text-center space-y-3 max-w-lg mx-auto mt-10"><div className="w-12 h-12 mx-auto rounded-full bg-danger/10 border border-danger/30 flex items-center justify-center text-danger"><ShieldX className="w-6 h-6" /></div><h1 className="text-lg font-bold">{t.forbidden.title}</h1><p className="text-xs text-muted">{t.forbidden.desc}</p>{action}</div>;
}

// ------------------------------------------------------------------ таблица
export interface Col<T> { head: string; cell(row: T): ReactNode; right?: boolean }
export function DataTable<T>({ cols, rows, rowKey, onRow, extra }: { cols: Col<T>[]; rows: T[]; rowKey(r: T, i: number): string; onRow?(r: NoInfer<T>): void; extra?(r: T): ReactNode }) {
  return (
    <table className="w-full text-left border-collapse text-xs">
      <thead><tr className="border-b border-bordercol bg-elevated/60 text-muted uppercase tracking-wider">{cols.map((c) => <th key={c.head} className={cx('p-3 font-semibold whitespace-nowrap', c.right && 'text-right')}>{c.head}</th>)}</tr></thead>
      <tbody className="divide-y divide-bordercol">
        {rows.flatMap((r, i) => {
          const more = extra?.(r), key = rowKey(r, i);
          return [
            <tr key={key} data-row onClick={onRow && (() => onRow(r))} className={cx('transition-colors', onRow && 'hover:bg-elevated/50 cursor-pointer')}>{cols.map((c) => <td key={c.head} className={cx('p-3', c.right && 'text-right')}>{c.cell(r)}</td>)}</tr>,
            more ? <tr key={key + '+'} className="bg-elevated/40"><td colSpan={cols.length} className="p-3">{more}</td></tr> : null,
          ];
        })}
      </tbody>
    </table>
  );
}
export const TableSkeleton = () => <div className="p-3 space-y-3" role="status" aria-label="Loading">{Array.from({ length: 6 }, (_, i) => <Skeleton key={i} className="h-9" />)}</div>;

/** Все состояния списка в одном месте: загрузка, ошибка, нет прав, пусто, данные, следующая страница. */
export function PagedTable<T>({ pages, empty, filtered, ...table }: { pages: Pages<T>; empty: string; filtered?: boolean; cols: Col<T>[]; rowKey(r: T, i: number): string; onRow?(r: NoInfer<T>): void; extra?(r: T): ReactNode }) {
  const { t } = useI18n();
  const { items, error } = pages;
  return (
    <div className="space-y-3">
      {error && <ErrorBox error={error} onRetry={() => void (pages.isFetchNextPageError ? pages.fetchNextPage() : pages.refetch())} />}
      {(items || !error) && (
        // Пока грузится новый фильтр, видны старые строки: нажимать на них нельзя, чтобы не открыть не ту запись.
        <div aria-busy={pages.isPlaceholderData} className={cx('card overflow-x-auto', pages.isPlaceholderData && 'opacity-50 pointer-events-none')}>
          {!items ? <TableSkeleton /> : items.length === 0 ? <Empty title={empty} hint={filtered ? t.common.emptyHint : undefined} /> : <DataTable rows={items} {...table} />}
        </div>
      )}
      <LoadMore pages={pages} />
    </div>
  );
}
export function LoadMore<T>({ pages }: { pages: Pages<T> }) {
  const { t } = useI18n();
  if (!pages.hasNextPage) return null;
  return <div className="text-center"><button type="button" className="btn-tool" disabled={pages.isFetchingNextPage} onClick={() => void pages.fetchNextPage()}>{pages.isFetchingNextPage && <Spinner className="w-3.5 h-3.5" />}{t.common.loadMore}</button></div>;
}
export function RefreshButton({ busy, onClick }: { busy: boolean; onClick(): void }) {
  const { t } = useI18n();
  return <button type="button" className="btn-tool" onClick={onClick} disabled={busy} title={t.common.refresh} aria-label={t.common.refresh}><RotateCw className={cx('w-3.5 h-3.5', busy && 'animate-spin')} /></button>;
}

// ------------------------------------------------------------------ поля форм
/** Уточняющий код сервера (например, ALREADY_MEMBER) может прийти в fieldErrors или внутри текста ошибки. */
function specificText(codes: Record<string, string>, ...texts: string[]): string | undefined {
  const key = Object.keys(codes).find((k) => texts.some((x) => x.includes(k)));
  return key && codes[key];
}
/** Стандартные проверки сервер всегда описывает по-английски. Переводим те, что встречаются в админке. */
function ruleText(t: Dict, message = ''): string | undefined {
  if (/must not be (blank|null|empty)/.test(message)) return t.common.required;
  if (/well-formed email/.test(message)) return t.login.badEmail;
  const m = /size must be between (\d+) and (\d+)/.exec(message);
  return m ? t.common.length.replace('{a}', m[1]!).replace('{b}', m[2]!) : undefined;
}
/** Текст ошибки сервера для поля. Знакомый код переводим, иначе показываем сообщение сервера. */
export function useFieldError(error: ApiError | null) {
  const { t } = useI18n();
  return (field: string): string | undefined => {
    const f = error?.fieldErrors.find((x) => x.field === field || x.field.endsWith(`.${field}`));
    if (!f) return undefined;
    return specificText(t.fieldCodes, f.code, f.message) ?? ruleText(t, f.message) ?? ((f.code !== 'VALIDATION_ERROR' && t.errors[f.code as keyof typeof t.errors]) || f.message || t.errors.VALIDATION_ERROR);
  };
}
/** Ошибки полей, для которых на форме нет места, показываем списком: молча терять их нельзя. */
export function FormError({ error, known }: { error: ApiError | null; known: string[] }) {
  if (!error) return null;
  const rest = error.fieldErrors.filter((f) => !known.some((k) => f.field === k || f.field.endsWith(`.${k}`)));
  return <div className="space-y-1.5"><ErrorBox error={error} />{rest.map((f) => <p key={f.field + f.code} className="text-[11px] text-danger"><b>{f.field}:</b> {f.message}</p>)}</div>;
}
export function Field({ label, error, hint, multiline, className, ...p }: { label: string; error?: string; hint?: string; multiline?: boolean } & InputHTMLAttributes<HTMLInputElement>) {
  const id = useId();
  const shared = { id, 'aria-invalid': !!error, 'aria-describedby': error || hint ? `${id}-d` : undefined, className: cx('field', className) };
  return (
    <div>
      <label htmlFor={id} className="label">{label}</label>
      {multiline ? <textarea rows={3} {...(p as object)} {...shared} /> : <input {...p} {...shared} />}
      {(error || hint) && <p id={`${id}-d`} className={cx('mt-1 text-[11px]', error ? 'text-danger' : 'text-muted')}>{error ?? hint}</p>}
    </div>
  );
}

// ------------------------------------------------------------------ окна: выезжающая панель и окно по центру
export function Dialog({ title, over, onClose, children, side }: { title: ReactNode; over?: ReactNode; onClose(): void; children: ReactNode; side?: boolean }) {
  const { t } = useI18n();
  const ref = useRef<HTMLDialogElement>(null);
  const id = useId();
  useEffect(() => { const d = ref.current!; if (!d.open) d.showModal(); return () => d.close(); }, []);
  return (
    <dialog ref={ref} aria-labelledby={id} onClick={(e) => e.stopPropagation()} onCancel={(e) => { e.preventDefault(); onClose(); }} onMouseDown={(e) => { if (e.target === e.currentTarget) onClose(); }}
      className={cx('text-txt text-left bg-surface border-bordercol shadow-2xl p-0', side ? '!ml-auto !mr-0 !my-0 h-dvh max-h-none w-full max-w-md border-l backdrop:bg-black/45 backdrop:backdrop-blur-[2px]' : '!m-auto w-[calc(100%-2rem)] max-w-sm border rounded-modal backdrop:bg-black/55 backdrop:backdrop-blur-sm')}>
      <div className={cx('p-5', side ? 'space-y-5 min-h-full' : 'space-y-3')}>
        <div className="flex items-start justify-between gap-3">
          <div className="min-w-0">{over && <div className="tabular-mono text-xs font-bold text-muted">{over}</div>}<h2 id={id} className={cx('font-bold break-words', side ? 'text-lg' : 'text-base')}>{title}</h2></div>
          <button type="button" onClick={onClose} aria-label={t.common.close} className="w-8 h-8 rounded-full bg-elevated flex items-center justify-center shrink-0"><X className="w-4 h-4" /></button>
        </div>
        {children}
      </div>
    </dialog>
  );
}
export function DialogButtons({ onCancel, busy, disabled, label, kind = 'brand', retryAt }: { onCancel(): void; busy: boolean; disabled?: boolean; label: string; kind?: 'brand' | 'danger' | 'success'; retryAt?: number | null }) {
  const { t } = useI18n();
  const left = useRemaining(retryAt);
  return (
    <div className="flex justify-end gap-2 pt-1">
      <button type="button" onClick={onCancel} className="btn-line px-3">{t.common.cancel}</button>
      <button type="submit" disabled={busy || disabled || left > 0} className={{ brand: 'btn-brand', danger: 'btn-danger', success: 'btn-success' }[kind]}>{busy && <Spinner className="w-3.5 h-3.5" />}{label}</button>
    </div>
  );
}
