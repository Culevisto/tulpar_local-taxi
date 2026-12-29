import type { ExpressionSpecification, LayerSpecification, StyleSpecification } from 'maplibre-gl';
import type { Locale } from '../api/types';
import { config } from '../config';

/** Те же цвета, что у карты в макете (переменные --map-* в index.css). */
const PALETTE = {
  dark: { bg: '#0D131E', block: '#111824', park: '#112622', water: '#0F2436', building: '#151E2E', minor: '#1A2436', road: '#243148', main: '#2E3D57', rail: '#1F2A3C', label: '#8494AB', place: '#A5B3C7' },
  light: { bg: '#EAF0F6', block: '#E1E8F0', park: '#D6EADF', water: '#C3DBF0', building: '#D9E2EC', minor: '#F7FAFC', road: '#FFFFFF', main: '#FFFFFF', rail: '#CBD5E1', label: '#475569', place: '#334155' },
};
const SRC = 'openmaptiles';
const ROAD_FILTER = { minor: ['minor', 'service', 'track'], road: ['tertiary', 'secondary'], main: ['primary', 'trunk', 'motorway'] };
const isClass = (list: string[]): ExpressionSpecification => ['match', ['get', 'class'], list, true, false];
const isLine: ExpressionSpecification = ['match', ['geometry-type'], ['LineString', 'MultiLineString'], true, false];
/** Ширина растёт вместе с масштабом: значения для масштабов 11 и 18. */
const width = (from: number, to: number): ExpressionSpecification => ['interpolate', ['exponential', 1.5], ['zoom'], 11, from, 18, to];

/**
 * Стиль карты для MapLibre: данные OpenStreetMap в схеме OpenMapTiles.
 * Отдельных кыргызских названий в плитках нет. Поле name хранит местное имя, в Бишкеке почти всегда кыргызское.
 */
export function mapStyle(theme: 'dark' | 'light', lang: Locale): StyleSpecification {
  const c = PALETTE[theme];
  const name: ExpressionSpecification = lang === 'en' ? ['coalesce', ['get', 'name:en'], ['get', 'name:latin'], ['get', 'name']] : ['coalesce', ['get', 'name'], ['get', 'name:latin']];
  const fill = (id: string, layer: string, color: string, filter?: ExpressionSpecification, minzoom = 0): LayerSpecification =>
    ({ id, type: 'fill', source: SRC, 'source-layer': layer, minzoom, ...(filter && { filter }), paint: { 'fill-color': color } });
  const road = (id: keyof typeof ROAD_FILTER, w: ExpressionSpecification, minzoom: number): LayerSpecification =>
    ({ id, type: 'line', source: SRC, 'source-layer': 'transportation', minzoom, filter: ['all', isLine, isClass(ROAD_FILTER[id])], layout: { 'line-cap': 'round', 'line-join': 'round' }, paint: { 'line-color': c[id], 'line-width': w } });
  const text = (color: string) => ({ 'text-color': color, 'text-halo-color': c.bg, 'text-halo-width': 1.4 });
  // Названия больших улиц сдвинуты вбок, чтобы их не закрывали пробки и маршрут.
  const streets = (id: string, classes: string[], minzoom: number, size: number, offset = 0): LayerSpecification =>
    ({ id, type: 'symbol', source: SRC, 'source-layer': 'transportation_name', minzoom, filter: isClass(classes), layout: { 'symbol-placement': 'line', 'symbol-spacing': 320, 'text-field': name, 'text-font': ['Noto Sans Regular'], 'text-size': size, 'text-offset': [0, offset] }, paint: text(c.label) });
  const places = (id: string, classes: string[], minzoom: number, maxzoom: number, size: number): LayerSpecification =>
    ({ id, type: 'symbol', source: SRC, 'source-layer': 'place', minzoom, maxzoom, filter: isClass(classes), layout: { 'text-field': name, 'text-font': ['Noto Sans Bold'], 'text-size': size, 'text-max-width': 8 }, paint: text(c.place) });

  return {
    version: 8,
    glyphs: config.mapGlyphsUrl,
    sources: { [SRC]: { type: 'vector', url: config.mapSourceUrl } },
    layers: [
      { id: 'background', type: 'background', paint: { 'background-color': c.bg } },
      fill('blocks', 'landuse', c.block, isClass(['residential', 'industrial', 'commercial', 'retail', 'school', 'university', 'college', 'hospital', 'military', 'garages'])),
      fill('green', 'landcover', c.park, isClass(['grass', 'wood'])),
      fill('parks', 'park', c.park),
      fill('grounds', 'landuse', c.park, isClass(['cemetery', 'pitch', 'stadium', 'playground', 'theme_park'])),
      fill('water', 'water', c.water, ['!=', ['get', 'brunnel'], 'tunnel']),
      { id: 'rivers', type: 'line', source: SRC, 'source-layer': 'waterway', filter: ['!=', ['get', 'brunnel'], 'tunnel'], paint: { 'line-color': c.water, 'line-width': width(0.6, 6) } },
      fill('buildings', 'building', c.building, undefined, 14),
      { id: 'paths', type: 'line', source: SRC, 'source-layer': 'transportation', minzoom: 14.5, filter: ['all', isLine, isClass(['path'])], paint: { 'line-color': c.road, 'line-width': 1, 'line-dasharray': [2, 2] } },
      { id: 'rails', type: 'line', source: SRC, 'source-layer': 'transportation', minzoom: 11, filter: ['all', isLine, isClass(['rail'])], paint: { 'line-color': c.rail, 'line-width': width(1, 4), 'line-dasharray': [3, 2] } },
      road('minor', width(0.5, 14), 11.5),
      road('road', width(1.6, 24), 9),
      road('main', width(2.6, 32), 6),
      streets('minor-names', ['minor', 'service'], 14.5, 10),
      streets('road-names', ROAD_FILTER.road, 13, 11, 0.9),
      streets('main-names', ROAD_FILTER.main, 11.5, 11.5, 1),
      {
        id: 'poi', type: 'symbol', source: SRC, 'source-layer': 'poi', minzoom: 15,
        filter: ['all', ['has', 'name'], isClass(['hospital', 'college', 'school', 'park', 'railway', 'shop', 'grocery', 'theatre', 'museum', 'monument', 'stadium', 'lodging', 'town_hall', 'library', 'attraction'])],
        layout: { 'text-field': name, 'text-font': ['Noto Sans Regular'], 'text-size': 10, 'text-max-width': 8, 'symbol-sort-key': ['get', 'rank'], 'text-padding': 12 }, paint: text(c.label),
      },
      places('quarters', ['quarter', 'neighbourhood', 'suburb', 'village', 'hamlet'], 11.5, 15, 11),
      places('towns', ['city', 'town'], 5, 12.5, 14),
    ],
  };
}
