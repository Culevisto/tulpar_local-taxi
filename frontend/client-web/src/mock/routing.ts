import type { LatLng } from '../api/types';
import { distanceMeters, pathLength } from '../lib/util';
import { ROADS, type Road } from '../map/roads';

/** Кратчайший путь по настоящим улицам. Одностороннее движение и повороты не учтены: это только тестовые данные. */
const SLOWDOWN = [1, 1.1, 1.3, 1.6];
const key = (p: LatLng) => `${p.lat},${p.lng}`;

interface Edge { to: string; points: LatLng[]; cost: number }
let graph: Map<string, Edge[]> | null = null;
const costOf = (points: LatLng[], rank: number) => pathLength(points) * SLOWDOWN[rank]!;
function link(g: Map<string, Edge[]>, points: LatLng[], rank: number) {
  const a = key(points[0]!), b = key(points[points.length - 1]!), cost = costOf(points, rank);
  g.set(a, [...(g.get(a) ?? []), { to: b, points, cost }]);
  g.set(b, [...(g.get(b) ?? []), { to: a, points: [...points].reverse(), cost }]);
}
function build() {
  const g = new Map<string, Edge[]>();
  for (const r of ROADS) link(g, r.points, r.rank);
  return g;
}

interface Snap { road: Road; segment: number; point: LatLng; distance: number }
/** Ближайшая точка на улицах. */
export function nearestRoad(p: LatLng, filter: (r: Road) => boolean = () => true): Snap {
  const kx = Math.cos((p.lat * Math.PI) / 180);
  let best: Snap | null = null, min = Infinity;
  for (const road of ROADS) {
    if (!filter(road)) continue;
    for (let i = 1; i < road.points.length; i++) {
      const a = road.points[i - 1]!, b = road.points[i]!;
      const ax = (a.lng - p.lng) * kx, ay = a.lat - p.lat, dx = (b.lng - a.lng) * kx, dy = b.lat - a.lat;
      const k = Math.min(1, Math.max(0, -(ax * dx + ay * dy) / (dx * dx + dy * dy || 1)));
      const d = (ax + dx * k) ** 2 + (ay + dy * k) ** 2;
      if (d < min) { min = d; best = { road, segment: i, point: { lat: a.lat + (b.lat - a.lat) * k, lng: a.lng + (b.lng - a.lng) * k }, distance: 0 }; }
    }
  }
  return { ...best!, distance: distanceMeters(p, best!.point) };
}
/** Две части улицы: от найденной точки до начала и до конца. */
const halves = (s: Snap): [LatLng[], LatLng[]] => [
  [s.point, ...s.road.points.slice(0, s.segment).reverse()],
  [s.point, ...s.road.points.slice(s.segment)],
];

export function roadPath(from: LatLng, to: LatLng): LatLng[] {
  graph ??= build();
  const a = nearestRoad(from), b = nearestRoad(to);
  if (a.road === b.road) {
    const [first, last] = a.segment <= b.segment ? [a, b] : [b, a];
    const mid = a.road.points.slice(first.segment, last.segment);
    return [from, a.point, ...(first === a ? mid : mid.reverse()), b.point, to];
  }
  const finish = new Map(halves(b).map((half) => [key(half[half.length - 1]!), { points: [...half].reverse(), cost: costOf(half, b.road.rank) }]));
  const cost = new Map<string, number>(), back = new Map<string, { prev: string | null; points: LatLng[] }>(), open = new Set<string>();
  for (const half of halves(a)) {
    const k = key(half[half.length - 1]!), c = costOf(half, a.road.rank);
    if (c < (cost.get(k) ?? Infinity)) { cost.set(k, c); back.set(k, { prev: null, points: half }); open.add(k); }
  }
  let end: string | null = null, best = Infinity;
  while (open.size) {
    let at = '', c = Infinity;
    for (const k of open) if (cost.get(k)! < c) { at = k; c = cost.get(k)!; }
    if (c >= best) break;
    open.delete(at);
    const f = finish.get(at);
    if (f && c + f.cost < best) { best = c + f.cost; end = at; }
    for (const e of graph.get(at) ?? []) {
      if (c + e.cost < (cost.get(e.to) ?? Infinity)) { cost.set(e.to, c + e.cost); back.set(e.to, { prev: at, points: e.points }); open.add(e.to); }
    }
  }
  if (end === null) return [from, to];
  const parts = [finish.get(end)!.points];
  for (let k: string | null = end; k; k = back.get(k)!.prev) parts.unshift(back.get(k)!.points);
  return [from, ...parts.flat(), to].filter((p, i, all) => i === 0 || distanceMeters(all[i - 1]!, p) > 0.5);
}
