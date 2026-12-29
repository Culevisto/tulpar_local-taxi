import { config } from '../config';
import { getAccessToken } from '../api/http';
import type { PaymentStatus, TripStatus } from '../api/types';
import type { Realtime } from '../realtime/realtime';
import { checkAccess, getSettings, handle, snapshotTrack, snapshotTrip } from './server';

const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));

/** Замена fetch: тот же код приложения, но ответы даёт тестовый сервер. */
export const mockFetch: typeof fetch = async (input, init) => {
  const url = String(input);
  if (!url.startsWith(config.apiBaseUrl)) throw new TypeError(`Mock transport got an unexpected URL: ${url}`);
  const path = url.slice(config.apiBaseUrl.length);
  await wait(path.startsWith('/traffic') ? 30 : 250 + Math.random() * 250);
  if (init?.signal?.aborted) throw new DOMException('Aborted', 'AbortError');
  if (getSettings().offline) throw new TypeError('Failed to fetch');
  return handle(init?.method ?? 'GET', path, new Headers(init?.headers), (init?.body as string | undefined) ?? null);
};

const ORDER: TripStatus[] = ['SEARCHING_DRIVER', 'DRIVER_ASSIGNED', 'DRIVER_EN_ROUTE', 'DRIVER_ARRIVED', 'IN_PROGRESS', 'COMPLETED'];
/** Все статусы между двумя: чтобы на быстрой скорости ни одно событие не пропало. */
export function statusChain(from: TripStatus, to: TripStatus): TripStatus[] {
  const a = ORDER.indexOf(from), b = ORDER.indexOf(to);
  return a >= 0 && b > a ? ORDER.slice(a + 1, b + 1) : [to];
}
const now = () => new Date().toISOString();

/** Общий тик: раз в секунду сверяется с «сервером», а при выключенной сети рвёт связь. */
function channel(h: { onOnline(): void; onOffline(): void }, connect: () => Promise<boolean>, tick: () => boolean) {
  let online = false, closed = false, busy = false;
  const step = async () => {
    if (closed || busy) return;
    busy = true;
    try {
      if (getSettings().offline) { if (online) { online = false; h.onOffline(); } return; }
      if (!online) {
        if (!(await connect()) || closed) return;
        online = true; h.onOnline();
      }
      if (!tick()) { closed = true; clearInterval(timer); }
    } catch { /* нет входа или сети: попробуем на следующем тике */ } finally { busy = false; }
  };
  const timer = setInterval(() => void step(), 1000);
  void step();
  return () => { closed = true; clearInterval(timer); };
}

export const mockRealtime: Realtime = {
  trip(tripId, h) {
    let status: TripStatus | null = null, pay: PaymentStatus | undefined;
    return channel(h, async () => checkAccess(await getAccessToken()), () => {
      const s = snapshotTrip(tripId);
      if (!s) return false;
      const { trip: t, eta, paymentId } = s;
      if (status && status !== t.status) {
        for (const next of statusChain(status, t.status)) {
          h.onEvent({ eventType: 'TRIP_STATUS_CHANGED', tripId, previousStatus: status, status: next, cancellationAllowed: t.cancellationAllowed, progressPercent: t.progressPercent, timestamp: now() });
          status = next;
        }
      }
      status = t.status;
      const loc = t.driver?.currentLocation;
      if (loc) h.onEvent({ eventType: 'DRIVER_LOCATION_UPDATED', tripId, lat: loc.lat, lng: loc.lng, heading: loc.heading, speedKmh: loc.speedKmh, etaSeconds: eta ?? 0, coveredDistanceMeters: t.coveredDistanceMeters, progressPercent: t.progressPercent, cancellationAllowed: t.cancellationAllowed, timestamp: now() });
      if (pay && pay !== t.paymentStatus) h.onEvent({ eventType: 'PAYMENT_STATUS_CHANGED', tripId, paymentId, paymentStatus: t.paymentStatus, timestamp: now() });
      pay = t.paymentStatus;
      return true;
    });
  },
  track(token, h) {
    return channel(h, async () => true, () => {
      const s = snapshotTrack(token);
      if (!s) return false;
      const { track: t, revoked } = s;
      const end = t.status === 'COMPLETED' || t.status === 'CANCELLED' || t.status === 'NO_DRIVER_FOUND' ? t.status : revoked ? 'REVOKED' : null;
      if (end) { h.onEvent({ eventType: 'TRACK_TERMINATED', status: end, completedAt: t.completedAt }); return false; }
      const loc = t.driverLocation;
      if (loc) h.onEvent({ eventType: 'TRACK_UPDATE', status: t.status, lat: loc.lat, lng: loc.lng, heading: loc.heading, etaSeconds: t.etaSeconds ?? 0, progressPercent: t.progressPercent, timestamp: now() });
      return true;
    });
  },
};
