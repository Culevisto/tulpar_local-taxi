import L from 'leaflet';
import 'leaflet/dist/leaflet.css';
import { useEffect, useRef } from 'react';
import { api } from '../api/endpoints';
import type { LatLng } from '../api/types';
import { useI18n } from '../i18n';
import { BBOX } from '../lib/util';
import { cx } from '../ui/ui';

export interface MapPin extends LatLng { label?: string; code?: string | null; end?: boolean }
/** none: сервер отвечает, но живых пробок у него нет. */
export type TrafficState = 'live' | 'none' | 'failed';
interface Props {
  pins: MapPin[];
  route?: LatLng[] | null;
  car?: (LatLng & { heading?: number | null }) | null;
  traffic?: boolean;
  onTraffic?(state: TrafficState): void;
  onPick?: ((p: LatLng) => void) | null;
  /** Держать в кадре и машину: пока водитель едет к пассажиру, он может быть далеко от маршрута. */
  fitCar?: boolean;
  /** Слева на широком экране лежит панель: маршрут центрируем в свободной части. */
  panel?: boolean;
}

const esc = (s: string) => s.replace(/[&<>"']/g, (c) => `&#${c.charCodeAt(0)};`);
const CENTER: L.LatLngExpression = [42.8620, 74.6040];
const BOUNDS = L.latLngBounds([BBOX.latMin, BBOX.lngMin], [BBOX.latMax, BBOX.lngMax]);

/** Подпись обязательна по условиям OpenStreetMap, скрывать её нельзя. Настоящая карта присылает свою. */
const OSM = '<a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noreferrer">© OpenStreetMap</a>';
/** Сколько ждать настоящую карту, прежде чем показать запасную, и через сколько пробовать снова. */
const PATIENCE = 8_000, RETRY = 30_000;

/** Плитки пробок требуют заголовок Authorization (раздел 4), поэтому обычный <img src> не подходит. */
class TrafficLayer extends L.GridLayer {
  onResult: (state: TrafficState) => void = () => {};
  private jobs = new Map<HTMLElement, AbortController>();
  override createTile(c: L.Coords, done: L.DoneCallback): HTMLElement {
    const img = document.createElement('img'); img.alt = '';
    const job = new AbortController(); this.jobs.set(img, job);
    api.trafficTile(c.z, c.x, c.y, job.signal).then(({ blob, noData }) => {
      const url = URL.createObjectURL(blob);
      const free = () => URL.revokeObjectURL(url);
      img.onload = () => { free(); this.onResult(noData ? 'none' : 'live'); done(undefined, img); };
      img.onerror = () => { free(); done(new Error('Bad tile'), img); };
      img.src = url;
    }).catch((e: Error) => { if (!job.signal.aborted) { this.onResult('failed'); done(e, img); } })
      .finally(() => this.jobs.delete(img));
    return img;
  }
  abort(tile: HTMLElement) { this.jobs.get(tile)?.abort(); }
}

export function MapView({ pins, route, car, traffic, onTraffic, onPick, fitCar, panel }: Props) {
  const { lang, t } = useI18n();
  const box = useRef<HTMLDivElement>(null);
  const map = useRef<L.Map>(null);
  const carMarker = useRef<L.Marker>(null);
  const lastCar = useRef(car); lastCar.current = car;
  const withCar = !!fitCar && !!car;
  const cb = useRef({ onPick, onTraffic }); cb.current = { onPick, onTraffic };

  useEffect(() => {
    const m = L.map(box.current!, { center: CENTER, zoom: 13, minZoom: 11, maxZoom: 18, zoomControl: false, maxBounds: BOUNDS.pad(0.3) });
    // Карта лежит ниже плиток (200), чтобы пробки были видны поверх улиц.
    m.createPane('base').style.zIndex = '150';
    L.control.zoom({ position: 'bottomright' }).addTo(m);
    m.attributionControl.setPrefix(false);
    m.on('click', (e) => cb.current.onPick?.({ lat: +e.latlng.lat.toFixed(6), lng: +e.latlng.lng.toFixed(6) }));
    m.on('zoomstart', () => box.current?.classList.add('zooming'));
    m.on('zoomend', () => box.current?.classList.remove('zooming'));
    map.current = m;
    const ro = new ResizeObserver(() => m.invalidateSize({ animate: false }));
    ro.observe(box.current!);
    return () => {
      ro.disconnect();
      // Leaflet заканчивает анимацию масштаба по таймеру и падает, если карту закрыли раньше.
      (m as unknown as { _animatingZoom: boolean })._animatingZoom = false;
      m.remove(); map.current = null; carMarker.current = null;
    };
  }, []);

  // Основа: настоящая карта. Если она недоступна, показываем вшитую схему и время от времени пробуем снова.
  useEffect(() => {
    const m = map.current!;
    let closed = false, schematic: L.LayerGroup | null = null, removeVector: (() => void) | null = null, credit = '';
    let patience: ReturnType<typeof setTimeout> | undefined, retry: ReturnType<typeof setTimeout> | undefined;
    const fallbackCredit = `${esc(t.booking.schematic)} · ${OSM}`;

    async function fallback() {
      clearTimeout(patience);
      const { schematicLayer } = await import('./schematic');
      if (closed || schematic) return;
      schematic = schematicLayer(lang, 'base').addTo(m);
      m.attributionControl.addAttribution(fallbackCredit);
    }
    function dropFallback() {
      schematic?.remove(); schematic = null;
      m.attributionControl.removeAttribution(fallbackCredit);
    }
    async function vector() {
      patience = setTimeout(() => void fallback(), PATIENCE);
      try {
        const { addVectorMap } = await import('./vector');
        if (closed) return;
        let failed = false;
        removeVector = addVectorMap(m, 'base', lang, (text) => {
          clearTimeout(patience); dropFallback();
          credit = text; m.attributionControl.addAttribution(credit);
        }, () => {
          if (failed || closed) return;
          failed = true;
          void fallback();
          retry = setTimeout(() => { removeVector?.(); removeVector = null; void vector(); }, RETRY);
        });
      } catch (e) {
        // Нет WebGL или код карты не загрузился: остаёмся на схеме.
        console.warn('Vector map is unavailable', e);
        void fallback();
      }
    }
    void vector();
    return () => {
      closed = true; clearTimeout(patience); clearTimeout(retry);
      removeVector?.(); dropFallback(); m.attributionControl.removeAttribution(credit);
    };
  }, [lang, t]);

  useEffect(() => {
    if (!traffic) return;
    const layer = new TrafficLayer({ maxZoom: 18, zIndex: 5, className: 'traffic-tiles' });
    layer.onResult = (state) => cb.current.onTraffic?.(state);
    layer.on('tileunload', (e) => layer.abort((e as L.TileEvent).tile));
    layer.addTo(map.current!);
    const i = setInterval(() => layer.redraw(), 60_000); // Cache-Control: max-age=60
    return () => { clearInterval(i); layer.remove(); };
  }, [traffic]);

  const pinsKey = JSON.stringify(pins);
  const routeKey = route ? `${route.length}:${JSON.stringify(route[0])}:${JSON.stringify(route[route.length - 1])}:${JSON.stringify(route[route.length >> 1])}` : '';
  useEffect(() => {
    const m = map.current!;
    const group = L.layerGroup().addTo(m);
    const line = route ?? (pins.length > 1 ? pins : null);
    if (line) L.polyline(line, { className: 'map-route-case', weight: 9, interactive: false }).addTo(group);
    if (line) L.polyline(line, { className: 'map-route', weight: 5, dashArray: '10 8', opacity: 0.95, interactive: false }).addTo(group);
    for (const p of pins) {
      L.marker(p, {
        interactive: false, keyboard: false,
        icon: L.divIcon({ className: '', iconSize: [0, 0], html: `<div class="map-pin${p.end ? ' end' : ''}"><i class="ring pulse-ring"></i><i></i>${p.label ? `<span><em>${esc(p.label)}</em>${p.code ? `<b>${esc(p.code)}</b>` : ''}</span>` : ''}</div>` }),
      }).addTo(group);
    }
    const wide = panel && m.getSize().x >= 640;
    const pad = { paddingTopLeft: [wide ? 450 : 30, wide ? 60 : 90] as [number, number], paddingBottomRight: [120, 50] as [number, number] };
    const seen = [...(line ?? []), ...(withCar ? [lastCar.current!] : [])];
    if (seen.length > 1) m.fitBounds(L.latLngBounds(seen.map((p) => [p.lat, p.lng])), { ...pad, maxZoom: 16 });
    else if (pins[0]) m.fitBounds(L.latLngBounds([pins[0], pins[0]]), { ...pad, maxZoom: 15 });
    return () => { group.remove(); };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [pinsKey, routeKey, panel, withCar]);

  const { lat, lng, heading } = car ?? {};
  useEffect(() => {
    if (lat === undefined || lng === undefined) { carMarker.current?.remove(); carMarker.current = null; return; }
    if (!carMarker.current) {
      carMarker.current = L.marker([lat, lng], {
        interactive: false, keyboard: false, zIndexOffset: 1000,
        icon: L.divIcon({ className: 'map-car', iconSize: [0, 0], html: '<i class="ring pulse-ring"></i><i><svg width="14" height="14" viewBox="-7 -8 14 15"><polygon points="0,-7 6,6 0,3 -6,6" fill="#fff"/></svg></i>' }),
      }).addTo(map.current!);
    }
    carMarker.current.setLatLng([lat, lng]);
    const svg = carMarker.current.getElement()?.querySelector('svg');
    if (svg) svg.style.transform = `rotate(${heading ?? 0}deg)`;
  }, [lat, lng, heading]);

  // Классы самой карты меняет Leaflet, поэтому свой класс вешаем на обёртку.
  return <div className={cx('w-full h-full', onPick && 'picking', panel && 'with-panel')}><div ref={box} /></div>;
}
