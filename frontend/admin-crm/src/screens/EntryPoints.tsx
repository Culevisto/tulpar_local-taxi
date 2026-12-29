import { MapPin, Plus, Trash2 } from 'lucide-react';
import { useState } from 'react';
import { api } from '../api/endpoints';
import { LIMITS, type EntryPoint, type EntryPointBody } from '../api/types';
import { useI18n } from '../i18n';
import { useAction, useDebounced, usePages } from '../lib/hooks';
import { inServiceArea } from '../lib/util';
import { MapView } from '../map/MapView';
import { ConfirmDialog } from '../ui/dialogs';
import { cx, Empty, ErrorBox, Field, FormError, LoadMore, PageHead, RefreshButton, Spinner, TableSkeleton, useFieldError, useToast } from '../ui/ui';

const FIELDS = ['nameEn', 'nameKy', 'address', 'barrierCode', 'driverInstructionsEn', 'driverInstructionsKy', 'lat', 'lng'] as const;
type Form = Record<(typeof FIELDS)[number], string>;
const toForm = (p: EntryPoint | null) => Object.fromEntries(FIELDS.map((k) => [k, String(p?.[k] ?? '')])) as Form;
const num = (s: string) => (s.trim() === '' ? NaN : Number(s.replace(',', '.')));

export function EntryPoints() {
  const { t, lang } = useI18n();
  const [text, setText] = useState(''), [selected, setSelected] = useState<string | 'new' | null>(null), [dirty, setDirty] = useState(false);
  const search = useDebounced(text.trim());
  const pages = usePages(['entry-points', search], (cursor, s) => api.entryPoints({ search, cursor }, s));
  const list = pages.items;
  // Открытую точку помним целиком: новый поиск может убрать её из списка, а правку терять нельзя.
  const [kept, setKept] = useState<EntryPoint | null>(null);
  const current = selected === 'new' ? null : selected ? list?.find((p) => p.id === selected) ?? kept : list?.[0] ?? null;
  const choose = (p: EntryPoint | 'new') => { if (dirty && !window.confirm(t.ep.discard)) return; setDirty(false); setSelected(p === 'new' ? p : p.id); setKept(p === 'new' ? null : p); };
  return (
    <div className="space-y-4">
      <PageHead title={t.ep.title} sub={t.ep.sub}><RefreshButton busy={pages.isFetching} onClick={() => void pages.refetch()} /><button type="button" className="btn-brand" onClick={() => choose('new')}><Plus className="w-4 h-4" />{t.ep.create}</button></PageHead>
      <div className="grid grid-cols-1 lg:grid-cols-2 gap-4 items-start">
        <div className="card p-4 space-y-3">
          <input type="search" className="field rounded-btn" placeholder={t.ep.search} aria-label={t.ep.search} value={text} onChange={(e) => setText(e.target.value)} />
          {pages.error && <ErrorBox error={pages.error} onRetry={() => void (pages.isFetchNextPageError ? pages.fetchNextPage() : pages.refetch())} />}
          {!list ? !pages.error && <TableSkeleton /> : list.length === 0 ? <Empty title={t.ep.empty} hint={search ? t.common.emptyHint : undefined} /> : (
            <div aria-busy={pages.isPlaceholderData} className={cx('divide-y divide-bordercol border border-bordercol rounded-btn overflow-hidden', pages.isPlaceholderData && 'opacity-50 pointer-events-none')}>
              {list.map((p) => { const on = p.id === current?.id; return (
                <button key={p.id} type="button" aria-pressed={on} onClick={() => choose(p)} className={cx('w-full p-3 text-left flex items-center justify-between gap-2 transition-colors', on ? 'bg-brand/10' : 'hover:bg-elevated/60')}>
                  <span><span className="block text-xs font-bold">{lang === 'ky' ? p.nameKy : p.nameEn}</span><span className="block text-[11px] text-muted">{p.address}</span></span>
                  {p.barrierCode && <span className="tabular-mono text-xs font-bold text-accent bg-accent/10 px-2 py-0.5 rounded shrink-0">{p.barrierCode}</span>}
                </button>); })}
            </div>
          )}
          <LoadMore pages={pages} />
        </div>
        {(current || selected === 'new') && <Editor key={current?.id ?? 'new'} point={current} onDirty={(d) => { setDirty(d); if (d && current) { setSelected(current.id); setKept(current); } }} onSaved={(p) => { setDirty(false); setSelected(p.id); setKept(p); }} onGone={() => { setDirty(false); setSelected(null); setKept(null); }} />}
      </div>
    </div>
  );
}

function Editor({ point, onDirty, onSaved, onGone }: { point: EntryPoint | null; onDirty(d: boolean): void; onSaved(p: EntryPoint): void; onGone(): void }) {
  const { t } = useI18n();
  const toast = useToast();
  const [base, setBase] = useState(() => toForm(point)), [f, setF] = useState(base), [touched, setTouched] = useState(false), [del, setDel] = useState(false);
  const change = (p: Partial<Form>) => { const n = { ...f, ...p }; setF(n); onDirty(FIELDS.some((k) => n[k] !== base[k])); };
  const at = { lat: num(f.lat), lng: num(f.lng) }, placed = Number.isFinite(at.lat) && Number.isFinite(at.lng);
  const body: EntryPointBody = { nameEn: f.nameEn.trim(), nameKy: f.nameKy.trim(), address: f.address.trim(), ...at, barrierCode: f.barrierCode.trim() || null, driverInstructionsEn: f.driverInstructionsEn.trim() || null, driverInstructionsKy: f.driverInstructionsKy.trim() || null };
  // Сервер ждёт в PATCH точку целиком, а не только изменённые поля.
  const act = useAction(() => (point ? api.updateEntryPoint(point.id, body) : api.createEntryPoint(body)), (r) => {
    toast(point ? t.ep.saved : t.ep.created); setBase(f); onSaved(r as EntryPoint);
  });
  const fe = useFieldError(act.error);
  const err = (k: keyof Form, required = false) => (touched && required && !f[k].trim() ? t.common.required : undefined) ?? fe(k);
  const outside = placed && !inServiceArea(at) ? t.errors.OUTSIDE_SERVICE_AREA : undefined;
  const valid = body.nameEn && body.nameKy && body.address && placed && !outside, dirty = FIELDS.some((k) => f[k] !== base[k]);
  return (
    <div className="card p-4 space-y-3">
      <div className="h-56 rounded-btn overflow-hidden border border-bordercol relative">
        <MapView pins={placed ? [at] : []} onPick={(p) => change({ lat: String(p.lat), lng: String(p.lng) })} />
        <span className="absolute bottom-6 left-2 z-[5] px-2.5 py-1 rounded-full bg-surface/90 border border-bordercol text-[10px] font-semibold pointer-events-none flex items-center gap-1"><MapPin className="w-3 h-3" />{t.ep.mapHint}</span>
        {placed && <span className="absolute top-2 right-2 z-[5] px-2 py-0.5 rounded bg-surface/90 border border-bordercol tabular-mono text-[10px] font-bold pointer-events-none">{at.lat.toFixed(5)}, {at.lng.toFixed(5)}</span>}
      </div>
      <form noValidate className="space-y-3" onSubmit={(e) => { e.preventDefault(); setTouched(true); if (valid && dirty) void act.run(); }}>
        <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
          <Field label={t.ep.nameEn} maxLength={LIMITS.entryPointName} value={f.nameEn} onChange={(e) => change({ nameEn: e.target.value })} error={err('nameEn', true)} />
          <Field label={t.ep.nameKy} maxLength={LIMITS.entryPointName} value={f.nameKy} onChange={(e) => change({ nameKy: e.target.value })} error={err('nameKy', true)} />
          <Field label={t.ep.address} maxLength={LIMITS.address} value={f.address} onChange={(e) => change({ address: e.target.value })} error={err('address', true)} />
          <Field label={t.ep.code} maxLength={LIMITS.barrierCode} value={f.barrierCode} onChange={(e) => change({ barrierCode: e.target.value })} error={err('barrierCode')} className="tabular-mono font-bold text-accent" />
          <Field label={t.ep.lat} inputMode="decimal" value={f.lat} onChange={(e) => change({ lat: e.target.value })} error={err('lat', true) ?? outside} className="tabular-mono" />
          <Field label={t.ep.lng} inputMode="decimal" value={f.lng} onChange={(e) => change({ lng: e.target.value })} error={err('lng', true)} className="tabular-mono" />
        </div>
        <Field multiline label={t.ep.notesEn} value={f.driverInstructionsEn} onChange={(e) => change({ driverInstructionsEn: e.target.value })} error={err('driverInstructionsEn')} />
        <Field multiline label={t.ep.notesKy} value={f.driverInstructionsKy} onChange={(e) => change({ driverInstructionsKy: e.target.value })} error={err('driverInstructionsKy')} />
        <FormError error={act.error} known={[...FIELDS]} />
        <div className="flex gap-2">
          <button type="submit" disabled={act.busy || !dirty} title={dirty ? undefined : t.ep.nothing} className="btn-brand flex-1">{act.busy && <Spinner className="w-3.5 h-3.5" />}{point ? t.ep.save : t.ep.create}</button>
          {point && <button type="button" className="btn-danger-o" onClick={() => setDel(true)}><Trash2 className="w-3.5 h-3.5" />{t.ep.del}</button>}
        </div>
      </form>
      {del && point && <ConfirmDialog title={t.ep.delTitle} desc={`${f.nameEn}. ${t.ep.delDesc}`} label={t.ep.del} done={t.ep.deleted} action={async () => { await api.deleteEntryPoint(point.id); onGone(); }} onClose={() => setDel(false)} />}
    </div>
  );
}
