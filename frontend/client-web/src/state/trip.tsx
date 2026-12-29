import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { api } from '../api/endpoints';
import { toApiError, type ApiError } from '../api/http';
import { isTerminal, type TripDto, type TripEvent, type TripStatus } from '../api/types';
import { config } from '../config';
import type { Realtime } from '../realtime/realtime';
import { useSession } from './session';

let realtime: Realtime;
export const setRealtime = (r: Realtime) => { realtime = r; };
export const getRealtime = () => realtime;

interface TripState {
  /** undefined — ещё не знаем, null — активной поездки нет. */
  trip: TripDto | null | undefined;
  /** Секунд до приезда. TripView этого поля не содержит, берём из последнего события о движении водителя. */
  eta: number | null;
  error: ApiError | null; online: boolean;
  setTrip(t: TripDto): void; reload(): Promise<void>; dismiss(): void;
}
const Ctx = createContext<TripState>(null!);
export const useTrip = () => useContext(Ctx);

/** Накладывает событие WebSocket на поездку. Чужие и опоздавшие события не меняют её. */
export function applyEvent(t: TripDto, e: TripEvent): TripDto {
  if (e.tripId !== t.id) return t;
  switch (e.eventType) {
    case 'TRIP_STATUS_CHANGED':
      if (isTerminal(t.status)) return t;
      return {
        ...t, status: e.status, cancellationAllowed: e.cancellationAllowed, progressPercent: e.progressPercent,
        // Раздел 6: после завершения телефона и координат водителя быть не должно. Убираем сразу, не дожидаясь REST.
        ...(isTerminal(e.status) ? { shareTrip: null, driver: t.driver && { ...t.driver, phone: null, currentLocation: null } } : {}),
      };
    case 'DRIVER_LOCATION_UPDATED':
      if (isTerminal(t.status)) return t;
      return {
        // Имя и машина приходят только через REST. Пока их нет, положение показывать не у кого.
        ...t, driver: t.driver && { ...t.driver, currentLocation: { lat: e.lat, lng: e.lng, heading: e.heading, speedKmh: e.speedKmh, updatedAt: e.timestamp } },
        coveredDistanceMeters: e.coveredDistanceMeters, progressPercent: e.progressPercent, cancellationAllowed: e.cancellationAllowed,
      };
    case 'PAYMENT_STATUS_CHANGED':
      return { ...t, paymentStatus: e.paymentStatus };
    default: return t;
  }
}

export function TripProvider({ children }: { children: ReactNode }) {
  const { user } = useSession();
  const [trip, setTripState] = useState<TripDto | null | undefined>(undefined);
  const [lastEta, setLastEta] = useState<{ tripId: string; status: TripStatus; seconds: number } | null>(null);
  const [error, setError] = useState<ApiError | null>(null);
  const [online, setOnline] = useState(true);
  const current = useRef(trip); current.current = trip;
  const seq = useRef(0);

  const setTrip = useCallback((t: TripDto) => { seq.current++; setTripState(t); }, []);

  /** Раздел 10: сверка через REST. Если активной поездки уже нет, узнаём, чем закончилась та, что была на экране. */
  const reload = useCallback(async () => {
    const mine = ++seq.current;
    try {
      let next = await api.activeTrip();
      const prev = current.current;
      if (!next && prev) next = await api.trip(prev.id);
      if (mine !== seq.current) return;
      setError(null); setTripState(next);
    } catch (e) { if (mine === seq.current) setError(toApiError(e)); }
  }, []);

  useEffect(() => {
    seq.current++; current.current = undefined;
    setTripState(undefined); setError(null); setOnline(true);
    if (user?.id) void reload();
  }, [user?.id, reload]);

  // Слушаем поездку до конца, а после COMPLETED — пока не придёт оплата.
  const listenId = trip && (!isTerminal(trip.status) || (trip.status === 'COMPLETED' && trip.paymentStatus === 'PENDING' && trip.paymentMethod !== 'ORGANIZATION_INVOICE')) ? trip.id : null;
  useEffect(() => {
    if (!listenId) { setOnline(true); return; }
    return realtime.trip(listenId, {
      onEvent(e) {
        setTripState((t) => (t ? applyEvent(t, e) : t));
        if (e.eventType === 'DRIVER_LOCATION_UPDATED' && current.current?.id === e.tripId) setLastEta({ tripId: e.tripId, status: current.current.status, seconds: e.etaSeconds });
        // Телефон водителя, машина и остальные поля приходят только через REST.
        if (e.eventType === 'TRIP_STATUS_CHANGED') void reload();
      },
      onOnline() { setOnline(true); void reload(); },
      onOffline() { setOnline(false); },
    });
  }, [listenId, reload]);

  // Пока сокет не подключён, спрашиваем REST. В B2B остановки отдельных событий не имеют (раздел 6), их тоже дочитываем.
  const b2bRiding = trip?.orderType === 'B2B_BATCH' && trip.status === 'IN_PROGRESS';
  useEffect(() => {
    if (!listenId || (online && !b2bRiding)) return;
    const i = setInterval(() => void reload(), config.isMock ? 5_000 : 10_000);
    return () => clearInterval(i);
  }, [listenId, online, b2bRiding, reload]);

  // Время до подачи и время до места назначения — разные величины, поэтому после смены статуса старое не показываем.
  const eta = lastEta && lastEta.tripId === trip?.id && lastEta.status === trip.status ? lastEta.seconds : null;
  const value = useMemo<TripState>(() => ({
    trip, eta, error, online, setTrip, reload, dismiss: () => { seq.current++; setTripState(null); },
  }), [trip, eta, error, online, setTrip, reload]);
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>;
}
