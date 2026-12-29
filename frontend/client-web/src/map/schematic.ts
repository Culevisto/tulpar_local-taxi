import L from 'leaflet';
import type { Locale } from '../api/types';
import { pathLength } from '../lib/util';
import { AREAS, ROADS } from './roads';

const LABELS = 16;
const WIDTH = [6, 5, 3.5, 2];

/** Запасная карта: главные улицы Бишкека, вшитые в сайт. Показываем, когда настоящая карта недоступна. */
export function schematicLayer(lang: Locale, pane: string): L.LayerGroup {
  const group = L.layerGroup();
  const base = { interactive: false, pane } as const;
  for (const kind of ['green', 'water'] as const) {
    L.polygon(AREAS.filter((a) => a.kind === kind).map((a) => [a.points]), { ...base, className: `map-${kind}`, stroke: false, fillOpacity: 1 }).addTo(group);
  }
  const lines = WIDTH.map((_, rank) =>
    L.polyline(ROADS.filter((r) => r.rank === rank).map((r) => r.points), { ...base, className: rank < 3 ? 'map-road' : 'map-road-minor' }));
  for (const l of [...lines].reverse()) l.addTo(group);

  // Подписываем самые длинные улицы посередине их самого длинного куска.
  const streets = new Map<string, { total: number; best: number; at: L.LatLngExpression; text: string }>();
  for (const r of ROADS) {
    if (!r.name || r.rank === 3) continue;
    const d = pathLength(r.points), s = streets.get(r.name.ky) ?? { total: 0, best: 0, at: [0, 0], text: r.name[lang] };
    s.total += d;
    if (d > s.best) { s.best = d; s.at = r.points[r.points.length >> 1]!; }
    streets.set(r.name.ky, s);
  }
  for (const s of [...streets.values()].sort((a, b) => b.total - a.total).slice(0, LABELS)) {
    L.marker(s.at, { ...base, keyboard: false, icon: L.divIcon({ className: 'map-label', iconSize: [0, 0], html: `<span>${s.text}</span>` }) }).addTo(group);
  }

  const resize = (z: number) => lines.forEach((l, i) => l.setStyle({ weight: Math.max(1, WIDTH[i]! * 1.4 ** (z - 13)) }));
  const onZoom = (e: L.LeafletEvent) => resize((e.target as L.Map).getZoom());
  group.on('add', () => {
    const m = (group as unknown as { _map: L.Map })._map;
    resize(m.getZoom()); m.on('zoomend', onZoom);
    group.once('remove', () => m.off('zoomend', onZoom));
  });
  return group;
}
