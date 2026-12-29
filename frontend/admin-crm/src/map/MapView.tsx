import L from 'leaflet';
import 'leaflet/dist/leaflet.css';
import { useEffect, useRef, useState } from 'react';
import type { LatLng } from '../api/types';
import { config } from '../config';
import { useI18n } from '../i18n';
import { BBOX } from '../lib/util';
import { schematicLayer } from './schematic';

export interface MapPin extends LatLng { kind?: 'end' | 'car' }
interface Props { pins: MapPin[]; route?: LatLng[] | null; onPick?(p: LatLng): void }

/** Тема переключается классом на <html>. */
function useDark() {
  const read = () => document.documentElement.classList.contains('dark');
  const [dark, setDark] = useState(read);
  useEffect(() => { const o = new MutationObserver(() => setDark(read())); o.observe(document.documentElement, { attributeFilter: ['class'] }); return () => o.disconnect(); }, []);
  return dark;
}
const esc = (s: string) => s.replace(/[&<>"']/g, (c) => `&#${c.charCodeAt(0)};`);
const BOUNDS = L.latLngBounds([BBOX.latMin, BBOX.lngMin], [BBOX.latMax, BBOX.lngMax]);
const validPoint = (p: LatLng) => Number.isFinite(p.lat) && Number.isFinite(p.lng);

export function MapView({ pins, route, onPick }: Props) {
  const { lang, t } = useI18n();
  const dark = useDark();
  const box = useRef<HTMLDivElement>(null);
  const map = useRef<L.Map>(null);
  const pick = useRef(onPick); pick.current = onPick;

  useEffect(() => {
    const m = L.map(box.current!, { center: [42.862, 74.604], zoom: 12, minZoom: 10, maxZoom: 18, zoomControl: false, maxBounds: BOUNDS.pad(0.3), scrollWheelZoom: !!pick.current });
    m.createPane('schematic').style.zIndex = '250';
    L.control.zoom({ position: 'topleft' }).addTo(m);
    m.attributionControl.setPrefix(false);
    m.on('click', (e) => pick.current?.({ lat: +e.latlng.lat.toFixed(6), lng: +e.latlng.lng.toFixed(6) }));
    map.current = m;
    const ro = new ResizeObserver(() => m.invalidateSize({ animate: false }));
    ro.observe(box.current!);
    return () => { ro.disconnect(); m.remove(); map.current = null; };
  }, []);

  // Основа: настоящая карта. Если она не загрузилась за 4 секунды или недоступна, показываем схему.
  const [attempt, setAttempt] = useState(0);
  useEffect(() => { const again = () => setAttempt((n) => n + 1); window.addEventListener('online', again); return () => window.removeEventListener('online', again); }, []);
  useEffect(() => {
    const m = map.current!, stop = new AbortController();
    let real: L.Layer | null = null, plan: L.Layer | null = null;
    const showPlan = () => { if (!stop.signal.aborted) plan ??= schematicLayer(lang, esc(t.ep.schematic)).addTo(m); };
    const timer = setTimeout(showPlan, config.mapUrl ? 4000 : 0);
    if (config.mapUrl) {
      import('./vector')
        .then(({ vectorLayer }) => vectorLayer(config.mapUrl, dark, lang, stop.signal, () => { clearTimeout(timer); plan?.remove(); plan = null; }))
        .then((layer) => { if (!stop.signal.aborted) real = layer.addTo(m); })
        .catch(() => { real = null; showPlan(); });
    }
    return () => { stop.abort(); clearTimeout(timer); real?.remove(); plan?.remove(); };
  }, [lang, t, dark, attempt]);

  const key = JSON.stringify([pins, route?.length, route?.[0], route?.at(-1)]);
  useEffect(() => {
    const m = map.current!, group = L.layerGroup().addTo(m), ok = pins.filter(validPoint);
    const stops = ok.filter((p) => p.kind !== 'car');
    const line = route ?? (stops.length > 1 ? stops : null);
    if (line) L.polyline(line, { className: 'map-route', weight: 5, dashArray: '10 6', interactive: false }).addTo(group);
    for (const p of ok) {
      L.marker(p, { interactive: false, keyboard: false, icon: L.divIcon({ className: '', iconSize: [0, 0], html: `<div class="map-pin ${p.kind ?? ''}"><i class="ring"></i><i></i></div>` }) }).addTo(group);
    }
    if (line) m.fitBounds(L.latLngBounds(line.map((p) => [p.lat, p.lng])), { padding: [28, 28], maxZoom: 16, animate: false });
    // При выборе точки щелчком карту не двигаем, если точка и так видна.
    else if (ok[0] && !(pick.current && m.getZoom() >= 14 && m.getBounds().contains(ok[0]))) m.setView(ok[0], 15, { animate: false });
    return () => { group.remove(); };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key]);

  // Классы самой карты меняет Leaflet, поэтому свой класс вешаем на обёртку.
  return <div className={`w-full h-full ${onPick ? 'picking' : ''}`}><div ref={box} /></div>;
}
