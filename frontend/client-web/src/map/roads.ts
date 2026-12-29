import type { LatLng, Locale } from '../api/types';
import { decodePolyline } from '../lib/util';
import raw from './bishkek.json';

/**
 * Главные улицы, парки и вода Бишкека из OpenStreetMap (© OpenStreetMap contributors, ODbL).
 * Нужны запасной карте и тестовому серверу. Концы линий лежат на перекрёстках, поэтому это готовый граф дорог.
 */
export interface Road {
  /** 0 — магистраль, 1 — главная, 2 — крупная, 3 — районная. */
  rank: number;
  name: Record<Locale, string> | null;
  points: LatLng[];
}
const data = raw as unknown as { names: [en: string, ky: string][]; roads: [rank: number, name: number, line: string][]; areas: ['g' | 'w', string][] };
const line = (s: string) => decodePolyline(s) ?? [];

export const ROADS: Road[] = data.roads.map(([rank, n, s]) => {
  const name = data.names[n];
  return { rank, name: name ? { en: name[0], ky: name[1] } : null, points: line(s) };
});
export const AREAS = data.areas.map(([kind, s]) => ({ kind: kind === 'w' ? 'water' as const : 'green' as const, points: line(s) }));
