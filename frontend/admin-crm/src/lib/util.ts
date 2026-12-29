import type { Granularity, LatLng, TimeseriesPoint } from '../api/types';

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
export function formatMoney(minor: number | null | undefined, currency = 'KGS'): string {
  if (typeof minor !== 'number' || !Number.isInteger(minor)) return '—'; // деньги бывают только целыми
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
/**
 * Сервер ищет текст буква в букву, а телефоны хранит как +996555987654. Чтобы «0555 98-76» тоже нашлось, приводим
 * начало номера к виду сервера. Всё, что не похоже на номер, остаётся как есть.
 */
export function searchText(input: string): string {
  const s = input.trim(), d = s.replace(/[\s\-()]/g, '');
  if (!/^\+?\d{4,}$/.test(d)) return s;
  return d.replace(/^\+?996(?=\d)/, '+996').replace(/^0(?=\d{3})/, '+996');
}
export const prettyPhone = (e164: string | null | undefined) => (e164 ?? '').replace(/^(\+996)(\d{3})(\d{3})(\d{3})$/, '$1 $2 $3 $4');

export const fullName = (p: { firstName: string; lastName: string }) => `${p.firstName} ${p.lastName}`.trim();

export function formatMMSS(totalSec: number): string {
  const s = Math.max(0, Math.round(totalSec));
  return `${String(Math.floor(s / 60)).padStart(2, '0')}:${String(s % 60).padStart(2, '0')}`;
}

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
/** Сервер отдаёт UTC, показываем время Бишкека (UTC+6 круглый год). */
export function formatDateTime(iso: string | null | undefined, locale: 'en' | 'ky'): string {
  if (!iso) return '—';
  const d = new Date(Date.parse(iso) + 6 * 3600_000);
  if (Number.isNaN(d.getTime())) return '—';
  const p = (n: number) => String(n).padStart(2, '0');
  const time = `${p(d.getUTCHours())}:${p(d.getUTCMinutes())}`;
  return locale === 'ky'
    ? `${p(d.getUTCDate())}.${p(d.getUTCMonth() + 1)}.${d.getUTCFullYear()} · ${time}`
    : `${d.getUTCDate()} ${MONTHS[d.getUTCMonth()]} ${d.getUTCFullYear()} · ${time}`;
}

// --- Сутки по Бишкеку. Для from/to сервер получает моменты в UTC (раздел 1.3).
const DAY = 86_400_000, TZ = 6 * 3600_000;
export const bishkekDate = (ms: number) => new Date(ms + TZ).toISOString().slice(0, 10);
export const addDays = (date: string, n: number) => new Date(Date.parse(`${date}T00:00:00Z`) + n * DAY).toISOString().slice(0, 10);
export const dayStart = (date: string) => (date ? new Date(`${date}T00:00:00+06:00`).toISOString() : '');
export const dayEnd = (date: string) => (date ? new Date(`${date}T23:59:59.999+06:00`).toISOString() : '');

/** Часы и дни без поездок сервер пропускает. Без них график сжал бы время, поэтому возвращаем их нулями. */
export function fillBuckets(points: TimeseriesPoint[], from: string, to: string, granularity: Granularity): TimeseriesPoint[] {
  const step = granularity === 'HOUR' ? 3600_000 : DAY, known = new Map(points.map((p) => [Date.parse(p.bucketStart), p])), out: TimeseriesPoint[] = [];
  for (let at = Math.floor((Date.parse(from) + TZ) / step) * step - TZ; at <= Date.parse(to); at += step) {
    out.push(known.get(at) ?? { bucketStart: new Date(at).toISOString(), tripsCompleted: 0, tripsCancelled: 0, revenueMinorUnits: 0, avgCongestionRatio: null, avgEtaErrorSeconds: null });
  }
  return out;
}

export const shortId = (id: string | null | undefined) => (id ? (id.length > 12 ? id.slice(-8) : id) : '—');
export const isUuid = (s: string) => /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(s);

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

function decode(str: string, factor: number): LatLng[] {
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
  while (i < str.length) { lat += next(); lng += next(); out.push({ lat: lat / factor, lng: lng / factor }); }
  return out;
}
/** routePolyline: Google Encoded Polyline, точность 5 знаков. Испорченную строку не рисуем. */
export function decodePolyline(str: string | null | undefined): LatLng[] | null {
  if (!str) return null;
  try { const pts = decode(str, 1e5); return pts.length > 1 ? pts : null; } catch { return null; }
}

/** JSON, который сервер прислал строкой. Если это не JSON, возвращаем как есть. */
export function parseJsonString(s: string | null | undefined): unknown {
  if (!s) return null;
  try { return JSON.parse(s) as unknown; } catch { return s; }
}

// --- Часы сервера: сдвиг по заголовку Date (раздел 1.2)
let clockOffsetMs = 0;
export function syncClock(dateHeader: string | null, sentAt: number, receivedAt = Date.now()) {
  const t = dateHeader ? Date.parse(dateHeader) : NaN;
  if (Number.isNaN(t)) return;
  // Date округлён до секунды и поставлен где-то между отправкой и получением. Если он туда попадает, часы верны.
  clockOffsetMs = t >= sentAt - 1000 && t <= receivedAt ? 0 : t + 500 - (sentAt + receivedAt) / 2;
}
export const serverNow = () => Date.now() + clockOffsetMs;

/** В режиме file:// или в приватном окне хранилище может быть запрещено. */
const memory = new Map<string, string>();
export const storage = {
  get(k: string): string | null { try { return localStorage.getItem(k); } catch { return memory.get(k) ?? null; } },
  set(k: string, v: string) { try { localStorage.setItem(k, v); } catch { memory.set(k, v); } },
  remove(k: string) { try { localStorage.removeItem(k); } catch { memory.delete(k); } },
};
/** То же, но данные исчезают вместе с вкладкой. */
export const tabStorage = {
  get(k: string): string | null { try { return sessionStorage.getItem(k); } catch { return memory.get(k) ?? null; } },
  set(k: string, v: string) { try { sessionStorage.setItem(k, v); } catch { memory.set(k, v); } },
  remove(k: string) { try { sessionStorage.removeItem(k); } catch { memory.delete(k); } },
};
export function saveFile(blob: Blob, filename: string) {
  const a = document.createElement('a'), url = URL.createObjectURL(blob);
  a.href = url; a.download = filename;
  document.body.append(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 10_000);
}
