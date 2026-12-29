import L from 'leaflet';
import type { Locale } from '../api/types';
import { BBOX } from '../lib/util';
import { AVENUES_H, AVENUES_V, PARKS } from './streets';

/**
 * Схематичная карта в стиле макета: главные улицы и парки по примерным координатам.
 * Запасная: её видно, когда настоящая карта недоступна.
 */
export function schematicLayer(lang: Locale, attribution: string): L.LayerGroup {
  const group = L.layerGroup([], { attribution });
  const roads: { line: L.Polyline; major: boolean }[] = [];
  const base = { interactive: false, pane: 'schematic' } as const;

  L.rectangle([[BBOX.latMin, BBOX.lngMin], [BBOX.latMax, BBOX.lngMax]], { ...base, className: 'map-area', fill: false, weight: 1, dashArray: '4 6' }).addTo(group);
  for (const p of PARKS) L.rectangle(p.bounds, { ...base, className: 'map-park', stroke: false, fillOpacity: 1 }).addTo(group);

  // Мелкая сетка кварталов — фон, а не конкретные улицы.
  for (let lat = BBOX.latMin; lat < BBOX.latMax; lat += 0.0045) roads.push({ major: false, line: L.polyline([[lat, BBOX.lngMin], [lat, BBOX.lngMax]], { ...base, className: 'map-road-minor' }) });
  for (let lng = BBOX.lngMin; lng < BBOX.lngMax; lng += 0.0075) roads.push({ major: false, line: L.polyline([[BBOX.latMin, lng], [BBOX.latMax, lng]], { ...base, className: 'map-road-minor' }) });
  for (const a of AVENUES_H) roads.push({ major: !!a.major, line: L.polyline([[a.lat, a.from], [a.lat, a.to]], { ...base, className: 'map-road' }) });
  for (const a of AVENUES_V) roads.push({ major: !!a.major, line: L.polyline([[a.from, a.lng], [a.to, a.lng]], { ...base, className: 'map-road' }) });
  for (const r of roads) r.line.addTo(group);

  // На мелком масштабе подписи наезжают друг на друга, поэтому прячем их.
  const labels = L.layerGroup().addTo(group);
  const label = (lat: number, lng: number, text: string) =>
    L.marker([lat, lng], { interactive: false, keyboard: false, icon: L.divIcon({ className: '', iconSize: [0, 0], html: `<div class="map-label" style="transform:translate(6px,-18px)">${text}</div>` }) }).addTo(labels);
  for (const a of AVENUES_H) if (a.major) { label(a.lat, 74.6540, a.name[lang]); label(a.lat, 74.5420, a.name[lang]); }
  for (const a of AVENUES_V) if (a.major) { label(42.8655, a.lng, a.name[lang]); label(42.8330, a.lng, a.name[lang]); }

  const resize = (z: number) => {
    if (z >= 13) labels.addTo(group); else group.removeLayer(labels);
    const k = 1.4 ** (z - 13);
    for (const r of roads) r.line.setStyle({ weight: Math.max(1, (r.line.options.className === 'map-road-minor' ? 3 : r.major ? 9 : 6) * k) });
  };
  const onZoom = (e: L.LeafletEvent) => resize((e.target as L.Map).getZoom());
  group.on('add', () => { const m = (group as unknown as { _map: L.Map })._map; resize(m.getZoom()); m.on('zoomend', onZoom); group.once('remove', () => m.off('zoomend', onZoom)); });
  return group;
}
