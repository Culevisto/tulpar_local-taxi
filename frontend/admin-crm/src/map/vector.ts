import 'maplibre-gl/dist/maplibre-gl.css';
import { maplibreGL } from '@maplibre/maplibre-gl-leaflet';
import type L from 'leaflet';
import { setWorkerUrl, type ExpressionSpecification, type StyleSpecification } from 'maplibre-gl';
import workerCode from 'maplibre-gl/dist/maplibre-gl-worker.mjs?raw';
import type { Locale } from '../api/types';

// Рабочий поток карты собираем из строки: тогда он есть и в preview.html, где отдельных файлов нет.
setWorkerUrl(URL.createObjectURL(new Blob([workerCode], { type: 'text/javascript' })));

/** Подписи на языке сайта. В OpenStreetMap не у всех улиц есть нужный перевод, тогда берём следующее имя. */
const NAMES: Record<Locale, ExpressionSpecification> = {
  en: ['coalesce', ['get', 'name:en'], ['get', 'name_en'], ['get', 'name:latin'], ['get', 'name']],
  ky: ['coalesce', ['get', 'name:ky'], ['get', 'name'], ['get', 'name:latin']],
};
export function localize(style: StyleSpecification, lang: Locale): StyleSpecification {
  return {
    ...style,
    layers: style.layers.map((l) => (l.type === 'symbol' && JSON.stringify(l.layout?.['text-field'] ?? '').includes('name') ? { ...l, layout: { ...l.layout, 'text-field': NAMES[lang] } } : l)),
  };
}

/** Настоящая карта. onReady срабатывает, когда на экране есть хотя бы один загруженный участок. */
export async function vectorLayer(baseUrl: string, dark: boolean, lang: Locale, signal: AbortSignal, onReady: () => void): Promise<L.Layer> {
  const res = await fetch(`${baseUrl}/styles/${dark ? 'dark' : 'liberty'}`, { credentials: 'omit', referrerPolicy: 'no-referrer', signal });
  if (!res.ok) throw new Error(`Map style: HTTP ${res.status}`);
  const layer = maplibreGL({
    style: localize((await res.json()) as StyleSpecification, lang),
    // Поставщик требует, чтобы эта подпись была видна всегда.
    attributionControl: { customAttribution: '<a href="https://openfreemap.org" target="_blank" rel="noreferrer">OpenFreeMap</a> © <a href="https://www.openmaptiles.org/" target="_blank" rel="noreferrer">OpenMapTiles</a> Data from <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noreferrer">OpenStreetMap</a>' },
  });
  layer.on('add', () => {
    let loaded = false;
    const gl = layer.getMaplibreMap();
    gl.on('sourcedata', (e) => { if (e.tile && e.sourceId === 'openmaptiles') loaded = true; });
    gl.on('idle', () => { if (loaded) onReady(); });
    gl.on('error', () => { /* сбой отдельных участков: остаётся запасная схема */ });
  });
  return layer;
}
