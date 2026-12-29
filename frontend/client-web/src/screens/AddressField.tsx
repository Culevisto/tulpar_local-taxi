import { Crosshair, LoaderCircle, MapPin, MapPinned, Search, X } from 'lucide-react';
import { useEffect, useId, useRef, useState, type ReactNode } from 'react';
import { api } from '../api/endpoints';
import { toApiError, type ApiError } from '../api/http';
import type { GeoPlace, LatLng, NearbyEntryPoint } from '../api/types';
import { useI18n } from '../i18n';
import { cx, ErrorBox } from '../ui/ui';

export interface Place extends LatLng { address: string; entryPointId: string | null; barrierCode: string | null }

interface Props {
  label: string; value: Place | null; near: LatLng | null; badge?: ReactNode; extra?: ReactNode;
  onChange(p: Place | null): void; picking: boolean; onTogglePick(): void; onLocate?: () => void; locating?: boolean; showGates?: boolean;
}

export const barrier = (code: string) => (/^\d/.test(code) ? `#${code}` : code);

export function AddressField({ label, value, near, badge, extra, onChange, picking, onTogglePick, onLocate, locating, showGates }: Props) {
  const { t, lang } = useI18n();
  const id = useId();
  const [q, setQ] = useState('');
  const [open, setOpen] = useState(false);
  const [items, setItems] = useState<GeoPlace[] | null>(null);
  const [error, setError] = useState<ApiError | null>(null);
  const [gates, setGates] = useState<NearbyEntryPoint[]>([]);
  const [attempt, setAttempt] = useState(0);
  const root = useRef<HTMLDivElement>(null);
  const query = q.trim();

  useEffect(() => {
    setItems(null); setError(null);
    if (query.length < 2) return;
    const ctl = new AbortController();
    const timer = setTimeout(() => {
      // Сервер спрашивает карту не чаще раза в секунду, а лишний запрос молча отвечает «ничего».
      // Поэтому пустой ответ перепроверяем один раз через секунду.
      const find = () => api.geoSearch(query, near, ctl.signal);
      const recheck = async () => { await new Promise((r) => setTimeout(r, 1_100)); ctl.signal.throwIfAborted(); return find(); };
      find().then((r) => (r.items.length ? r : recheck())).then((r) => setItems(r.items)).catch((e) => { if (!ctl.signal.aborted) setError(toApiError(e)); });
    }, 300);
    return () => { clearTimeout(timer); ctl.abort(); };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [query, lang, attempt]);

  // Въезды рядом с выбранной точкой: водителю пригодится код шлагбаума.
  const vLat = value?.lat, vLng = value?.lng;
  useEffect(() => {
    setGates([]);
    if (!showGates || vLat === undefined || vLng === undefined) return;
    const ctl = new AbortController();
    api.entryPointsNearby({ lat: vLat, lng: vLng }, ctl.signal).then((r) => setGates(r.items)).catch(() => undefined);
    return () => ctl.abort();
  }, [showGates, vLat, vLng, lang]);

  const choose = (p: Place) => { onChange(p); setQ(''); setOpen(false); };
  const Option = ({ p, title, sub, code, gate }: { p: Place; title: string; sub?: string; code?: string | null; gate?: boolean }) => (
    <li>
      <button type="button" onClick={() => choose(p)} className={cx('w-full text-left px-3 py-2 hover:bg-elevated focus:bg-elevated flex items-center gap-2', gate && 'pl-8')}>
        {!gate && <MapPin className="w-3.5 h-3.5 text-muted shrink-0" />}
        <span className="min-w-0 flex-1"><span className="block text-xs font-semibold truncate">{title}</span>{sub && <span className="block text-[11px] text-muted truncate">{sub}</span>}</span>
        {code && <span className="tabular-mono text-[11px] font-bold text-accent bg-accent/10 px-1.5 py-0.5 rounded shrink-0">{barrier(code)}</span>}
      </button>
    </li>
  );
  const current = gates.find((g) => g.id === value?.entryPointId);
  const other = gates.filter((g) => g.id !== value?.entryPointId).slice(0, 3);

  return (
    <div ref={root} className="space-y-1.5" onBlur={(e) => { if (!root.current?.contains(e.relatedTarget)) setOpen(false); }} onKeyDown={(e) => { if (e.key === 'Escape') setOpen(false); }}>
      <div className="flex items-center justify-between gap-2"><label htmlFor={id} className="text-xs font-semibold text-muted">{label}</label>{extra}</div>
      {value ? (
        <div className="flex items-center gap-2 min-h-10 pl-3 pr-1 rounded-btn bg-elevated border border-bordercol text-xs font-medium">
          {badge ?? <span className="w-2 h-2 rounded-full bg-brand shrink-0" />}
          <span className="truncate flex-1" title={value.address}>{value.address}</span>
          {value.barrierCode && <span className="tabular-mono font-bold text-accent bg-accent/10 px-1.5 py-0.5 rounded shrink-0">{barrier(value.barrierCode)}</span>}
          <button type="button" id={id} aria-label={`${t.booking.clear}: ${label}`} onClick={() => { onChange(null); }} className="w-8 h-8 flex items-center justify-center text-muted hover:text-txt shrink-0"><X className="w-3.5 h-3.5" /></button>
        </div>
      ) : (
        <div className="relative">
          <Search className="w-4 h-4 text-muted absolute left-3 top-3 pointer-events-none" />
          <input id={id} value={q} autoComplete="off" placeholder={picking ? t.booking.pickHint : t.booking.searchPlaceholder} onFocus={() => setOpen(true)} onChange={(e) => { setQ(e.target.value); setOpen(true); }} className={cx('field h-10 pl-9 pr-20', picking && '!border-brand')} />
          <div className="absolute right-1 top-1 flex">
            {onLocate && <button type="button" onClick={onLocate} disabled={locating} aria-label={t.booking.myLocation} title={t.booking.myLocation} className="w-8 h-8 flex items-center justify-center text-muted hover:text-brand">{locating ? <LoaderCircle className="w-4 h-4 animate-spin" /> : <Crosshair className="w-4 h-4" />}</button>}
            <button type="button" onClick={onTogglePick} aria-pressed={picking} aria-label={`${picking ? t.booking.stopPicking : t.booking.pickOnMap}: ${label}`} title={picking ? t.booking.stopPicking : t.booking.pickOnMap} className={cx('w-8 h-8 flex items-center justify-center hover:text-brand', picking ? 'text-brand' : 'text-muted')}><MapPinned className="w-4 h-4" /></button>
          </div>
          {open && q && (
            <div className="mt-1 rounded-btn border border-bordercol bg-surface shadow-lg overflow-hidden">
              {query.length < 2 ? <p className="p-3 text-[11px] text-muted">{t.booking.minChars}</p>
                : error ? <div className="p-2"><ErrorBox error={error} onRetry={() => setAttempt((n) => n + 1)} /></div>
                : !items ? <p className="p-3 text-[11px] text-muted flex items-center gap-2"><LoaderCircle className="w-3.5 h-3.5 animate-spin" />{t.common.loading}</p>
                : !items.length ? <p className="p-3 text-[11px] text-muted">{t.booking.searchEmpty}</p>
                : <ul className="max-h-60 overflow-y-auto divide-y divide-bordercol/60">{items.flatMap((it) => [
                    // Если место и есть въезд из базы Tulpar, показываем его одной строкой, вместе с кодом шлагбаума.
                    ...(it.matchedEntryPoints.some((e) => e.name === it.title) ? [] : [<Option key={it.placeId} title={it.title} sub={it.subtitle} p={{ lat: it.lat, lng: it.lng, address: it.title, entryPointId: null, barrierCode: null }} />]),
                    ...it.matchedEntryPoints.map((e) => <Option key={`${it.placeId}-${e.id}`} gate={e.name !== it.title} sub={e.name === it.title ? it.subtitle : undefined} title={e.name} code={e.barrierCode} p={{ lat: e.lat, lng: e.lng, address: e.name, entryPointId: e.id, barrierCode: e.barrierCode }} />),
                  ])}</ul>}
            </div>
          )}
        </div>
      )}
      {current?.driverInstructions && <p className="text-[11px] text-muted pl-1">{current.driverInstructions}</p>}
      {!!other.length && (
        <div className="flex flex-wrap items-center gap-1.5">
          <span className="text-[11px] text-muted">{t.booking.gatesNearby}:</span>
          {other.map((g) => (
            <button key={g.id} type="button" onClick={() => onChange({ lat: g.lat, lng: g.lng, address: g.name, entryPointId: g.id, barrierCode: g.barrierCode })}
              className="px-2 py-1 rounded-full bg-accent/10 text-accent text-[11px] font-semibold text-left hover:bg-accent/20">{g.name} · {g.distanceMeters} m</button>
          ))}
        </div>
      )}
    </div>
  );
}
