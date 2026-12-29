import { getAccessToken, rawRequest, request, session } from './http';
import type {
  ComplaintCategory, ComplaintCreated, CreateTripBody, CursorPage, GeoPlace, LatLng, Locale, MockConfirmResult, NearbyEntryPoint,
  OtpRequestResult, OtpVerifyBody, QrIntent, QuoteRequest, QuoteResponse, RatingCreated, ReverseResult, ShareCreated,
  Tokens, TrackDto, TripDto, TripStatus, TripSummaryDto, UserDto,
} from './types';

const qs = (o: Record<string, string | number | null | undefined>) => {
  const p = new URLSearchParams();
  for (const [k, v] of Object.entries(o)) if (v !== undefined && v !== null && v !== '') p.set(k, String(v));
  const s = p.toString();
  return s ? `?${s}` : '';
};
const id = encodeURIComponent;

export const api = {
  // Раздел 3
  requestOtp: (phone: string) =>
    request<OtpRequestResult>('/auth/otp/request', { method: 'POST', auth: false, body: { phone, intendedRole: 'COMMUTER' } }),
  async verifyOtp(body: OtpVerifyBody): Promise<UserDto> {
    const sentAt = Date.now();
    const r = await request<Tokens & { user: UserDto }>('/auth/otp/verify', { method: 'POST', auth: false, body });
    session.save(r, sentAt);
    return r.user;
  },
  async logout(): Promise<void> {
    try {
      // Сначала убеждаемся, что токен свежий: обновление меняет и refreshToken, а отозвать нужно последний.
      await getAccessToken();
      const refreshToken = session.refreshToken();
      await request<void>('/auth/logout', { method: 'POST', body: refreshToken ? { refreshToken } : {} });
    } finally { session.clear(); }
  },
  me: () => request<UserDto>('/users/me'),
  updateMe: (body: { firstName?: string; lastName?: string; preferredLocale?: Locale }) =>
    request<UserDto>('/users/me', { method: 'PATCH', body }),

  // Раздел 4
  geoSearch: (q: string, near: LatLng | null, signal?: AbortSignal) =>
    request<{ items: GeoPlace[] }>(`/geo/search${qs({ q, lat: near?.lat, lng: near?.lng })}`, { signal }),
  geoReverse: (p: LatLng) => request<ReverseResult>(`/geo/reverse${qs({ lat: p.lat, lng: p.lng })}`),
  entryPointsNearby: (p: LatLng, signal?: AbortSignal) =>
    request<{ items: NearbyEntryPoint[] }>(`/entry-points/nearby${qs({ lat: p.lat, lng: p.lng })}`, { signal }),
  /** noData: у сервера нет живых пробок (не задан ключ TomTom), он отдаёт прозрачную плитку. */
  trafficTile: async (z: number, x: number, y: number, signal: AbortSignal) => {
    const res = await rawRequest(`/traffic/tiles/${z}/${x}/${y}.png`, { signal });
    return { blob: await res.blob(), noData: res.headers.get('X-Traffic-Source') === 'SYNTHETIC_FALLBACK' };
  },

  // Раздел 5
  quote: (body: QuoteRequest, signal?: AbortSignal) => request<QuoteResponse>('/pricing/quote', { method: 'POST', body, signal }),

  // Раздел 6
  createTrip: (body: CreateTripBody, idempotencyKey: string) =>
    request<TripDto>('/trips', { method: 'POST', body, idempotencyKey }),
  /** null — активной поездки нет (204). */
  activeTrip: async (): Promise<TripDto | null> => (await request<TripDto | undefined>('/trips/active')) ?? null,
  trips: (q: { status?: TripStatus; cursor?: string | null; limit?: number }) =>
    request<CursorPage<TripSummaryDto>>(`/trips${qs(q)}`),
  trip: (tripId: string) => request<TripDto>(`/trips/${id(tripId)}`),
  cancelTrip: (tripId: string, reason: string) =>
    request<TripDto>(`/trips/${id(tripId)}/cancel`, { method: 'POST', body: { reason } }),

  // Раздел 8
  qrIntent: (tripId: string, idempotencyKey: string) =>
    request<QrIntent>(`/trips/${id(tripId)}/payment/qr-intent`, { method: 'POST', idempotencyKey }),
  mockConfirm: (paymentId: string, outcome: 'SUCCESS' | 'FAILED', idempotencyKey: string) =>
    request<MockConfirmResult>(`/payments/${id(paymentId)}/mock-confirm`, { method: 'POST', body: { outcome }, idempotencyKey }),
  rate: (tripId: string, score: number, comment: string) =>
    request<RatingCreated>(`/trips/${id(tripId)}/ratings`, { method: 'POST', body: comment ? { score, comment } : { score } }),
  complain: (tripId: string, category: ComplaintCategory, description: string) =>
    request<ComplaintCreated>('/complaints', { method: 'POST', body: { tripId, category, description } }),
  share: (tripId: string) => request<ShareCreated>(`/trips/${id(tripId)}/share`, { method: 'POST' }),
  revokeShare: (tripId: string) => request<void>(`/trips/${id(tripId)}/share`, { method: 'DELETE' }),
  track: (token: string) => request<TrackDto>(`/trips/track/${id(token)}`, { auth: false }),
};
