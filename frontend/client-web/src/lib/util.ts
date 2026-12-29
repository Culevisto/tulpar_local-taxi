import type { LatLng } from '../api/types';

export function uuid(): string {
  if (typeof crypto.randomUUID === 'function') return crypto.randomUUID();
  // randomUUID недоступен на http-адресах, поэтому собираем UUID v4 сами.
  const b = crypto.getRandomValues(new Uint8Array(16));
  b[6] = (b[6]! & 0x0f) | 0x40;
  b[8] = (b[8]! & 0x3f) | 0x80;
  const h = [...b].map((x) => x.toString(16).padStart(2, '0')).join('');
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`;
}

/** Деньги приходят целым числом тыйынов: 24500 → «245 KGS», 24550 → «245.50 KGS». Дробей в расчётах нет. */
export function formatMoney(minor: number, currency = 'KGS'): string {
  const abs = Math.abs(minor);
  const tyiyn = abs % 100;
  const som = ((abs - tyiyn) / 100).toString().replace(/\B(?=(\d{3})+$)/g, ' ');
  return `${minor < 0 ? '−' : ''}${som}${tyiyn ? '.' + String(tyiyn).padStart(2, '0') : ''} ${currency}`;
}

/** Раздел 1.3: +996XXXXXXXXX, 996XXXXXXXXX, 0XXXXXXXXX с пробелами, дефисами, скобками. null — формат неверный. */
export function normalizePhone(input: string): string | null {
  const s = input.replace(/[\s\-()]/g, '');
  const m = /^(?:\+?996|0)(\d{9})$/.exec(s);
  return m ? `+996${m[1]}` : null;
}
export const prettyPhone = (e164: string) => e164.replace(/^(\+996)(\d{3})(\d{3})(\d{3})$/, '$1 $2 $3 $4');

export function formatMMSS(totalSec: number): string {
  const s = Math.max(0, Math.round(totalSec));
  return `${String(Math.floor(s / 60)).padStart(2, '0')}:${String(s % 60).padStart(2, '0')}`;
}

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
/** Сервер отдаёт UTC, показываем время Бишкека (UTC+6 круглый год). */
export function formatDateTime(iso: string, locale: 'en' | 'ky'): string {
  const d = new Date(Date.parse(iso) + 6 * 3600_000);
  if (Number.isNaN(d.getTime())) return '';
  const p = (n: number) => String(n).padStart(2, '0');
  const time = `${p(d.getUTCHours())}:${p(d.getUTCMinutes())}`;
  return locale === 'ky'
    ? `${p(d.getUTCDate())}.${p(d.getUTCMonth() + 1)}.${d.getUTCFullYear()} · ${time}`
    : `${d.getUTCDate()} ${MONTHS[d.getUTCMonth()]} ${d.getUTCFullYear()} · ${time}`;
}
export const formatTime = (iso: string) => formatDateTime(iso, 'ky').slice(-5);

// --- Гео
export const BBOX = { latMin: 42.75, latMax: 42.98, lngMin: 74.4, lngMax: 74.75 };
export const inServiceArea = (p: LatLng) =>
  p.lat >= BBOX.latMin && p.lat <= BBOX.latMax && p.lng >= BBOX.lngMin && p.lng <= BBOX.lngMax;

export function distanceMeters(a: LatLng, b: LatLng): number {
  const r = Math.PI / 180;
  const h = Math.sin(((b.lat - a.lat) * r) / 2) ** 2
    + Math.cos(a.lat * r) * Math.cos(b.lat * r) * Math.sin(((b.lng - a.lng) * r) / 2) ** 2;
  return 2 * 6371000 * Math.asin(Math.sqrt(h));
}

/**
 * Через сколько секунд водитель подъедет к пассажиру. До начала поездки сервер присылает в etaSeconds длительность
 * всей поездки, а не время подачи, поэтому считаем сами. Формула как на бэкенде для предложения водителю
 * (DispatchOfferDispatcher): расстояние по прямой при 8 м/с, не меньше минуты. Это оценка, на экране она со знаком «≈».
 */
export const pickupEtaSeconds = (car: LatLng, pickup: LatLng) => Math.max(60, Math.round(distanceMeters(car, pickup) / 8));

/** Без сервиса маршрутов (OSRM) сервер соединяет остановки прямыми: точек в линии не больше, чем остановок. */
export const isStraightLine = (route: LatLng[] | null, stops: number) => !!route && route.length <= stops;

export function pathLength(p: LatLng[]): number {
  let d = 0;
  for (let i = 1; i < p.length; i++) d += distanceMeters(p[i - 1]!, p[i]!);
  return d;
}

export function encodePolyline(points: LatLng[]): string {
  let out = '', pLat = 0, pLng = 0;
  const enc = (v: number) => {
    let x = v < 0 ? ~(v << 1) : v << 1;
    while (x >= 0x20) { out += String.fromCharCode((0x20 | (x & 0x1f)) + 63); x >>= 5; }
    out += String.fromCharCode(x + 63);
  };
  for (const p of points) {
    const la = Math.round(p.lat * 1e5), ln = Math.round(p.lng * 1e5);
    enc(la - pLat); enc(ln - pLng); pLat = la; pLng = ln;
  }
  return out;
}

function decode(str: string): LatLng[] {
  const out: LatLng[] = [];
  let i = 0, lat = 0, lng = 0;
  const next = () => {
    let shift = 0, result = 0, byte: number;
    do {
      byte = str.charCodeAt(i++) - 63;
      if (Number.isNaN(byte) || byte < 0) throw new Error('bad polyline');
      result |= (byte & 0x1f) << shift; shift += 5;
    } while (byte >= 0x20);
    return result & 1 ? ~(result >> 1) : result >> 1;
  };
  while (i < str.length) { lat += next(); lng += next(); out.push({ lat: lat / 1e5, lng: lng / 1e5 }); }
  return out;
}
/** routePolyline: Google Encoded Polyline, точность 5. Для пустой или испорченной строки null, тогда рисуем прямые линии. */
export function decodePolyline(str: string | null | undefined): LatLng[] | null {
  if (!str) return null;
  try {
    const pts = decode(str);
    return pts.length > 1 && pts.every((p) => Math.abs(p.lat) <= 90 && Math.abs(p.lng) <= 180) ? pts : null;
  } catch { return null; }
}

// --- Часы сервера (раздел 1.2)
// Сдвиг узнаём по заголовку Date, а если браузер его не видит, по времени выпуска токена (iat). Оба округлены до секунды.
let clockOffsetMs = 0;
export function syncClock(serverMs: number, sentAt: number, receivedAt = Date.now()) {
  if (Number.isNaN(serverMs)) return;
  // Метка поставлена где-то между отправкой и получением. Если она туда попадает, часы верны.
  clockOffsetMs = serverMs >= sentAt - 1000 && serverMs <= receivedAt ? 0 : serverMs + 500 - (sentAt + receivedAt) / 2;
}
/** Время выпуска JWT в миллисекундах или NaN. Подпись не проверяем: это дело сервера. */
export function jwtIssuedAt(token: string): number {
  try {
    const iat: unknown = JSON.parse(atob(token.split('.')[1]!.replace(/-/g, '+').replace(/_/g, '/'))).iat;
    return typeof iat === 'number' ? iat * 1000 : NaN;
  } catch { return NaN; }
}
export const serverNow = () => Date.now() + clockOffsetMs;

/** В режиме file:// или в приватном окне хранилище может быть запрещено. */
const memory = new Map<string, string>();
export const storage = {
  get(k: string): string | null { try { return localStorage.getItem(k); } catch { return memory.get(k) ?? null; } },
  set(k: string, v: string) { try { localStorage.setItem(k, v); } catch { memory.set(k, v); } },
  remove(k: string) { try { localStorage.removeItem(k); } catch { memory.delete(k); } },
};
