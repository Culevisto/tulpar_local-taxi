import { useEffect, useId, useRef, useState } from 'react';
import { useI18n } from '../i18n';
import { cx } from './ui';

export interface Point { label: string; full: string; value: number | null; note?: string }
interface Props { title: string; points: Point[]; kind: 'line' | 'area' | 'bar'; color: string; format(v: number): string; axis?(v: number): string; height: number; className?: string; minMax?: number }

/** Круглая верхняя граница оси: 1, 2, 2.5, 5 × 10^n. */
export function niceMax(v: number): number {
  if (v <= 0) return 1;
  const p = 10 ** Math.floor(Math.log10(v));
  return ([1, 2, 2.5, 5, 10].find((k) => k * p >= v) ?? 10) * p;
}

export function ChartCard({ title, points, kind, color, format, axis = format, height, className, minMax = 0 }: Props) {
  const { t } = useI18n();
  const box = useRef<HTMLDivElement>(null);
  const [w, setW] = useState(600);
  const [hover, setHover] = useState<number | null>(null);
  const [table, setTable] = useState(false);
  const titleId = useId();
  useEffect(() => {
    if (!box.current) return;
    const ro = new ResizeObserver(([e]) => setW(Math.max(200, e!.contentRect.width)));
    ro.observe(box.current);
    return () => ro.disconnect();
  }, [table]);

  const L = 52, R = 8, T = 8, B = 22, iw = w - L - R, ih = height - T - B, n = points.length;
  const nice = niceMax(Math.max(minMax, ...points.map((p) => p.value ?? 0)));
  // Для количества (minMax) граница делится на 4, чтобы подписи оси были целыми.
  const max = minMax ? Math.ceil(nice / 4) * 4 : nice;
  const step = iw / Math.max(1, n);
  const x = (i: number) => (kind === 'bar' || n === 1 ? L + step * (i + 0.5) : L + (iw * i) / (n - 1));
  const y = (v: number) => T + ih - (v / max) * ih;
  // Разрывы: где сервер не прислал значение, линию не рисуем.
  const runs: [number, number][][] = [];
  points.forEach((p, i) => { if (p.value === null) runs.push([]); else { if (!runs.length) runs.push([]); runs.at(-1)!.push([x(i), y(p.value)]); } });
  const line = (r: [number, number][]) => 'M' + r.map((p) => p.map((c) => c.toFixed(1)).join(',')).join('L');
  const every = Math.max(1, Math.ceil(n / Math.max(2, Math.floor(iw / Math.max(58, (points[0]?.label.length ?? 0) * 9)))));
  const cur = hover === null ? null : points[Math.min(hover, n - 1)];
  const empty = points.every((p) => p.value === null);
  const bw = Math.min(24, Math.max(1, step - 2));

  return (
    <section className={cx('card p-4', className)} aria-labelledby={titleId}>
      <div className="flex items-center justify-between mb-3 gap-2"><h2 id={titleId} className="text-sm font-bold">{title}</h2>{!empty && <button type="button" className="text-[11px] font-semibold text-muted hover:text-txt" onClick={() => setTable(!table)}>{table ? t.dash.chart : t.dash.table}</button>}</div>
      {empty ? <div className="flex items-center justify-center text-xs text-muted" style={{ height }}>{t.dash.noData}</div>
        : table ? (
          <div className="overflow-y-auto" style={{ height }}><table className="w-full text-xs"><tbody className="divide-y divide-bordercol">{points.map((p, i) => <tr key={i}><td className="py-1.5 text-muted">{p.full}</td><td className="py-1.5 pr-2 text-right tabular-mono font-semibold">{p.value === null ? '—' : format(p.value)}{p.note && <span className="block font-normal text-[10px] text-muted">{p.note}</span>}</td></tr>)}</tbody></table></div>
        ) : (
          <div ref={box} className="relative" style={{ height }}
            onPointerMove={(e) => { const px = e.clientX - e.currentTarget.getBoundingClientRect().left; const i = kind === 'bar' || n === 1 ? Math.floor((px - L) / step) : Math.round(((px - L) / iw) * (n - 1)); setHover(Math.max(0, Math.min(n - 1, i))); }} onPointerLeave={() => setHover(null)}>
            <svg width={w} height={height} role="img" aria-labelledby={titleId} className="block">
              {[0, 0.25, 0.5, 0.75, 1].map((k) => <g key={k}><line x1={L} x2={w - R} y1={y(max * k)} y2={y(max * k)} stroke="var(--border-col)" strokeWidth={1} /><text x={L - 8} y={y(max * k) + 3.5} textAnchor="end" fontSize={10} fill="var(--text-secondary)">{axis(max * k)}</text></g>)}
              {points.map((p, i) => i % every === 0 && <text key={i} x={x(i)} y={height - 5} textAnchor={kind === 'bar' ? 'middle' : i === 0 ? 'start' : i === n - 1 ? 'end' : 'middle'} fontSize={10} fill="var(--text-secondary)">{p.label}</text>)}
              {kind === 'bar'
                ? points.map((p, i) => p.value !== null && p.value > 0 && <path key={i} fill={color} opacity={hover === null || hover === i ? 1 : 0.55} d={bar(x(i) - bw / 2, y(p.value), bw, T + ih)} />)
                : <>
                  {kind === 'area' && runs.map((r, i) => r.length > 1 && <path key={`a${i}`} d={`${line(r)}L${r.at(-1)![0]},${T + ih}L${r[0]![0]},${T + ih}Z`} fill={color} opacity={0.12} />)}
                  {runs.map((r, i) => (r.length > 1 ? <path key={i} d={line(r)} fill="none" stroke={color} strokeWidth={2} strokeLinejoin="round" strokeLinecap="round" /> : r.length === 1 && <circle key={i} cx={r[0]![0]} cy={r[0]![1]} r={3} fill={color} />))}
                  {cur && hover !== null && <line x1={x(hover)} x2={x(hover)} y1={T} y2={T + ih} stroke="var(--text-secondary)" strokeWidth={1} opacity={0.5} />}
                  {cur && hover !== null && cur.value !== null && <circle cx={x(hover)} cy={y(cur.value)} r={4.5} fill={color} stroke="var(--bg-surface)" strokeWidth={2} />}
                </>}
            </svg>
            {cur && hover !== null && <div className="absolute top-0 pointer-events-none px-2.5 py-1.5 rounded-[8px] bg-surface border border-bordercol shadow-lg text-[11px] whitespace-nowrap" style={x(hover) > w / 2 ? { right: w - x(hover) + 10 } : { left: x(hover) + 10 }}><div className="font-bold tabular-mono">{cur.value === null ? '—' : format(cur.value)}</div>{cur.note && <div>{cur.note}</div>}<div className="text-muted">{cur.full}</div></div>}
          </div>
        )}
    </section>
  );
}
function bar(x: number, top: number, w: number, bottom: number) {
  const r = Math.min(4, w / 2, bottom - top);
  return `M${x},${bottom}V${top + r}Q${x},${top} ${x + r},${top}H${x + w - r}Q${x + w},${top} ${x + w},${top + r}V${bottom}Z`;
}
