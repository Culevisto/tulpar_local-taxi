import { MaplibreGL } from '@maplibre/maplibre-gl-leaflet';
import L from 'leaflet';
import { setWorkerUrl, type Map as GlMap, type MapOptions } from 'maplibre-gl';
import 'maplibre-gl/dist/maplibre-gl.css';
import worker from 'maplibre-gl/dist/maplibre-gl-worker.mjs?raw';
import type { Locale } from '../api/types';
import { mapStyle } from './style';

// Рабочий поток MapLibre — отдельный файл. Берём его из сборки, чтобы карта работала и в одном файле preview.html.
setWorkerUrl(URL.createObjectURL(new Blob([worker], { type: 'text/javascript' })));

/**
 * В модуле ошибка: после изменения размера он ждёт следующего кадра и падает, если карту за это время закрыли.
 * Здесь то же самое действие, но с проверкой, что карта ещё открыта.
 */
interface Internals { _map: L.Map | null; _glMap: GlMap & { _actualCanvas: HTMLCanvasElement }; _resizeContainer(): void; _zoomEnd(): void }
const SafeMaplibreGL = (MaplibreGL as unknown as typeof L.Layer).extend({
  _transitionEnd(this: Internals) {
    requestAnimationFrame(() => {
      const map = this._map, gl = this._glMap;
      if (!map) return;
      this._resizeContainer();
      L.DomUtil.setTransform(gl._actualCanvas, map.latLngToContainerPoint(map.getBounds().getNorthWest()), 1);
      gl.once('moveend', () => { if (this._map) this._zoomEnd(); });
      gl.jumpTo({ center: map.getCenter(), zoom: map.getZoom() - 1 });
    });
  },
}) as unknown as new (options: Omit<MapOptions, 'container'> & L.LayerOptions) => L.Layer & { getMaplibreMap(): GlMap };

const theme = () => (document.documentElement.classList.contains('dark') ? 'dark' : 'light');

/** Настоящая карта. onReady — пришла первая плитка, передаёт подпись источника; onFail — источник карты недоступен. Возвращает функцию удаления. */
export function addVectorMap(map: L.Map, pane: string, lang: Locale, onReady: (credit: string) => void, onFail: () => void): () => void {
  const layer = new SafeMaplibreGL({ style: mapStyle(theme(), lang), pane, attributionControl: false });
  layer.addTo(map);
  const gl = layer.getMaplibreMap();
  let ready = false;
  gl.on('sourcedata', (e) => {
    if (ready || !e.tile) return;
    ready = true;
    onReady(gl.getSource(e.sourceId)?.attribution ?? '');
  });
  // После первой плитки отдельные сбои не страшны: MapLibre сам запросит недостающее.
  gl.on('error', () => { if (!ready) onFail(); });
  const watch = new MutationObserver(() => gl.setStyle(mapStyle(theme(), lang)));
  watch.observe(document.documentElement, { attributeFilter: ['class'] });
  return () => { watch.disconnect(); layer.remove(); };
}
