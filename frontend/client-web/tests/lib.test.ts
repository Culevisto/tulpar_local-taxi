import { describe, expect, it } from 'vitest';
import { ERROR_CODES, type TripDto } from '../src/api/types';
import { en } from '../src/i18n/en';
import { ky } from '../src/i18n/ky';
import { decodePolyline, distanceMeters, encodePolyline, formatDateTime, inServiceArea, isStraightLine, pathLength, pickupEtaSeconds, formatMoney, jwtIssuedAt, normalizePhone, serverNow, syncClock } from '../src/lib/util';
import { ENTRY_POINTS, PLACES, PREFIXES } from '../src/mock/data';
import { roadPath } from '../src/mock/routing';
import { statusChain } from '../src/mock/transport';
import { canCancel } from '../src/screens/Active';
import { applyEvent } from '../src/state/trip';

const trip = (p: Partial<TripDto> = {}): TripDto => ({
  id: '1', status: 'IN_PROGRESS', orderType: 'SINGLE', carClass: 'ECONOMY', womenOnly: false, paymentMethod: 'CASH', paymentStatus: 'PENDING', currency: 'KGS',
  lockedFareMinorUnits: 24500, plannedDistanceMeters: 1000, coveredDistanceMeters: 0, progressPercent: 0, cancellationAllowed: true, trafficSource: 'TOMTOM_LIVE',
  routePolyline: null, stops: [], commuter: { id: 'c', firstName: 'C', ratingAverage: 5, phone: null }, organization: null, shareTrip: null, myRatingSubmitted: false,
  driver: { id: 'd', firstName: 'A', ratingAverage: 5, womenVerified: false, phone: '+996', vehicle: null, currentLocation: { lat: 1, lng: 1, heading: 0, speedKmh: 0, updatedAt: '' } },
  timestamps: { createdAt: '', assignedAt: null, arrivedAt: null, startedAt: null, completedAt: null, cancelledAt: null }, ...p,
});

describe('деньги, телефоны, время', () => {
  it('тыйыны без дробей', () => {
    expect(formatMoney(24500)).toBe('245 KGS');
    expect(formatMoney(24505)).toBe('245.05 KGS');
    expect(formatMoney(123456700)).toBe('1 234 567 KGS');
  });
  it('все форматы телефона из раздела 1.3', () => {
    for (const p of ['+996700123456', '996700123456', '0700 12-34-56', '0 (700) 123 456']) expect(normalizePhone(p)).toBe('+996700123456');
    for (const p of ['700123456', '+7 700 123 45 67', '+99670012345']) expect(normalizePhone(p)).toBeNull();
  });
  it('время Бишкека', () => expect(formatDateTime('2026-12-18T20:30:00Z', 'en')).toBe('19 Dec 2026 · 02:30'));
  it('сдвиг часов по метке сервера', () => {
    const now = Date.now();
    syncClock(Math.floor(now / 1000) * 1000, now - 3000, now);
    expect(Math.abs(serverNow() - Date.now())).toBeLessThan(50);
    syncClock(now + 120_000, now - 100, now);
    expect(serverNow() - Date.now()).toBeGreaterThan(118_000);
    syncClock(NaN, now - 100, now); // заголовка нет: прежний сдвиг остаётся
    expect(serverNow() - Date.now()).toBeGreaterThan(118_000);
    syncClock(now, now - 100, now);
  });
  it('время выпуска токена', () => {
    expect(jwtIssuedAt(`x.${btoa(JSON.stringify({ sub: 'u', iat: 1798387200 }))}.y`)).toBe(1798387200_000);
    expect(jwtIssuedAt('not-a-jwt')).toBeNaN();
  });
  it('polyline с точностью 5, мусор не рисуем', () => {
    const pts = [{ lat: 42.81842, lng: 74.62891 }, { lat: 42.87592, lng: 74.60371 }];
    expect(decodePolyline(encodePolyline(pts))).toEqual(pts);
    expect(decodePolyline('not a polyline')).toBeNull();
    expect(decodePolyline(null)).toBeNull();
  });
});

describe('контракт', () => {
  it('25 кодов ошибок, у каждого текст на двух языках', () => {
    expect(ERROR_CODES).toHaveLength(25);
    for (const c of ERROR_CODES) { expect(en.errors[c]).toBeTruthy(); expect(ky.errors[c]).toBeTruthy(); }
  });
  it('53 телефонных кода из контракта', () => { expect(PREFIXES).toHaveLength(53); expect(new Set(PREFIXES).size).toBe(53); });
  it('отмену разрешает сервер', () => {
    expect(canCancel(trip())).toBe(true);
    expect(canCancel(trip({ cancellationAllowed: false }))).toBe(false);
    expect(canCancel(trip({ status: 'COMPLETED' }))).toBe(false);
  });
  it('событие завершения убирает телефон и координаты, чужое событие игнорируется', () => {
    const t = trip({ status: 'DRIVER_ASSIGNED' });
    const e = { eventType: 'TRIP_STATUS_CHANGED', tripId: '1', previousStatus: 'DRIVER_ASSIGNED', status: 'CANCELLED', cancellationAllowed: false, progressPercent: 0, timestamp: '' } as const;
    expect(applyEvent(t, e).driver).toMatchObject({ firstName: 'A', phone: null, currentLocation: null });
    expect(applyEvent(t, { ...e, tripId: '2' })).toBe(t);
  });
  it('координаты без данных о водителе не создают водителя', () => {
    const e = { eventType: 'DRIVER_LOCATION_UPDATED', tripId: '1', lat: 1, lng: 2, heading: 3, speedKmh: 40, etaSeconds: 60, coveredDistanceMeters: 500, progressPercent: 50, cancellationAllowed: false, timestamp: 'T' } as const;
    expect(applyEvent(trip({ driver: null }), e).driver).toBeNull();
    const t = applyEvent(trip(), e);
    expect(t.driver!.currentLocation).toEqual({ lat: 1, lng: 2, heading: 3, speedKmh: 40, updatedAt: 'T' });
    expect(canCancel(t)).toBe(false);
  });
  it('событие оплаты меняет paymentStatus', () => {
    expect(applyEvent(trip(), { eventType: 'PAYMENT_STATUS_CHANGED', tripId: '1', paymentId: 'p', paymentStatus: 'PAID', timestamp: '' }).paymentStatus).toBe('PAID');
  });
  it('пропущенные статусы достраиваются', () => expect(statusChain('SEARCHING_DRIVER', 'DRIVER_ARRIVED')).toEqual(['DRIVER_ASSIGNED', 'DRIVER_EN_ROUTE', 'DRIVER_ARRIVED']));
});

describe('тестовые маршруты', () => {
  it('идут по улицам: между любыми местами есть путь разумной длины', () => {
    const points = [...PLACES.filter(inServiceArea), ...ENTRY_POINTS];
    for (const a of points) for (const b of points) {
      const straight = distanceMeters(a, b);
      if (straight < 800) continue;
      const path = roadPath(a, b);
      expect(path[0]).toEqual(a); expect(path[path.length - 1]).toEqual(b);
      expect(path.length).toBeGreaterThan(4);
      expect(pathLength(path) / straight).toBeLessThan(2.2);
      for (let i = 2; i < path.length - 1; i++) expect(distanceMeters(path[i - 1]!, path[i]!)).toBeLessThan(6000);
    }
  });
});

describe('подключение к настоящему серверу', () => {
  it('время подачи считается от машины до пассажира, а не берётся из etaSeconds', () => {
    const pickup = { lat: 42.85595, lng: 74.58585 };
    expect(pickupEtaSeconds({ lat: 42.8451, lng: 74.6142 }, pickup)).toBeGreaterThan(280);
    expect(pickupEtaSeconds({ lat: 42.8451, lng: 74.6142 }, pickup)).toBeLessThan(360);
    expect(pickupEtaSeconds(pickup, pickup)).toBe(60);
  });
  it('ответ сервера без OSRM узнаём по линии из одних остановок', () => {
    expect(isStraightLine(decodePolyline('uhqdGqpffMy{BsnB'), 2)).toBe(true); // настоящий ответ POST /pricing/quote
    expect(isStraightLine([{ lat: 1, lng: 1 }, { lat: 1, lng: 2 }, { lat: 2, lng: 2 }], 2)).toBe(false);
    expect(isStraightLine(null, 2)).toBe(false);
  });
  it('координаты без heading и speedKmh не ломают поездку', () => {
    const t = applyEvent(trip({ status: 'DRIVER_EN_ROUTE' }), { eventType: 'DRIVER_LOCATION_UPDATED', tripId: '1', lat: 1, lng: 2, heading: null, speedKmh: null, etaSeconds: 60, coveredDistanceMeters: 0, progressPercent: 0, cancellationAllowed: true, timestamp: 'T' });
    expect(t.driver!.currentLocation!.heading).toBeNull();
  });
});
