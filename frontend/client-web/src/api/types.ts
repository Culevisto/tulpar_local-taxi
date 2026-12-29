/**
 * Типы строго по схеме бэкенда (docs/openapi-generated.json) и контракту.
 * Схема не отмечает, какие поля могут быть пустыми. Пометка `| null` стоит там, где это сказано в контракте
 * или в ответах бэкенда. Сервер может прислать null или пропустить поле, поэтому проверяем такие поля через `!= null`.
 * Ответы тестового сервера сверяются со схемой в tests/contract.test.ts.
 */
export type UserRole = 'COMMUTER' | 'DRIVER' | 'MANAGER' | 'ADMIN';
export type AccountStatus = 'ACTIVE' | 'SUSPENDED' | 'BLOCKED';
export type Gender = 'FEMALE' | 'MALE' | 'UNSPECIFIED';
export type CarClass = 'ECONOMY' | 'COMFORT' | 'BUSINESS' | 'MINIVAN';
export type OrderType = 'SINGLE' | 'B2B_BATCH';
export type PaymentMethod = 'CASH' | 'MOCK_QR' | 'ORGANIZATION_INVOICE';
export type PaymentStatus = 'PENDING' | 'PAID' | 'FAILED' | 'REFUNDED';
export type TrafficSource = 'TOMTOM_LIVE' | 'HISTORICAL_PROFILE' | 'SYNTHETIC_FALLBACK';
export type CongestionLevel = 'FREE_FLOW' | 'MODERATE' | 'HEAVY' | 'SEVERE';
export type TripStatus =
  | 'CREATED' | 'SEARCHING_DRIVER' | 'DRIVER_ASSIGNED' | 'DRIVER_EN_ROUTE' | 'DRIVER_ARRIVED'
  | 'IN_PROGRESS' | 'COMPLETED' | 'CANCELLED' | 'NO_DRIVER_FOUND';
export type StopType = 'PICKUP' | 'WAYPOINT_PICKUP' | 'WAYPOINT_DROPOFF' | 'DROPOFF';
export type StopStatus = 'PENDING' | 'REACHED' | 'COMPLETED';
export type ComplaintStatus = 'OPEN' | 'IN_REVIEW' | 'RESOLVED' | 'DISMISSED';
export type Locale = 'en' | 'ky';

export const CAR_CLASSES: CarClass[] = ['ECONOMY', 'COMFORT', 'BUSINESS', 'MINIVAN'];
export const TERMINAL: TripStatus[] = ['COMPLETED', 'CANCELLED', 'NO_DRIVER_FOUND'];
/** Ограничения длины из схемы бэкенда. */
export const LIMITS = { name: 80, address: 240, comment: 300, cancelReason: 300, ratingComment: 500, complaintMin: 5, complaintMax: 2000 } as const;
/** Набор для интерфейса, который назвал бэкенд. Сам сервер принимает любую строку до 32 символов. */
export const COMPLAINT_CATEGORIES = ['SAFETY', 'BEHAVIOR', 'ROUTE', 'PAYMENT', 'VEHICLE', 'OTHER'] as const;
export type ComplaintCategory = (typeof COMPLAINT_CATEGORIES)[number];
export const isTerminal = (s: TripStatus) => TERMINAL.includes(s);

/** Раздел 2: полный реестр из 25 кодов. */
export const ERROR_CODES = [
  'VALIDATION_ERROR', 'INVALID_KG_PHONE', 'OUTSIDE_SERVICE_AREA', 'UNAUTHORIZED', 'INVALID_CREDENTIALS',
  'OTP_INVALID', 'OTP_EXPIRED', 'REFRESH_TOKEN_INVALID', 'FORBIDDEN', 'ACCOUNT_BLOCKED',
  'WOMEN_OPTION_NOT_ELIGIBLE', 'DRIVER_NOT_VERIFIED', 'B2B_ORG_MEMBERSHIP_REQUIRED', 'RESOURCE_NOT_FOUND',
  'ACTIVE_TRIP_ALREADY_EXISTS', 'QUOTE_EXPIRED', 'OFFER_EXPIRED_OR_TAKEN', 'INVALID_TRIP_TRANSITION',
  'TRIP_CANCELLATION_THRESHOLD_EXCEEDED', 'RATING_ALREADY_SUBMITTED', 'IDEMPOTENCY_CONFLICT',
  'SHARE_LINK_REVOKED_OR_EXPIRED', 'RATE_LIMIT_EXCEEDED', 'ROUTING_SERVICE_UNAVAILABLE', 'INTERNAL_SERVER_ERROR',
] as const;
export type ErrorCode = (typeof ERROR_CODES)[number];

export interface FieldError { field: string; code: string; message: string }
export interface Problem {
  type: string; title: string; status: number; detail: string; errorCode: ErrorCode;
  traceId: string; timestamp: string; fieldErrors?: FieldError[];
}
export interface CursorPage<T> {
  items: T[];
  pageInfo: { nextCursor: string | null; hasNext: boolean; limit: number };
}

// --- Раздел 3
export interface OtpRequestResult {
  normalizedPhone: string; expiresInSeconds: number; resendCooldownSeconds: number; isExistingUser: boolean;
}
export interface OtpVerifyBody {
  phone: string; otpCode: string; role?: UserRole; firstName?: string; lastName?: string; gender?: Gender;
}
export interface Tokens {
  accessToken: string; accessTokenExpiresAt: string; refreshToken: string; refreshTokenExpiresAt: string;
}
export interface UserDto {
  id: string; phone: string; role: UserRole; firstName: string; lastName: string; gender: Gender;
  womenOptionEligible: boolean; status: AccountStatus; ratingAverage: number; ratingCount: number;
  organization: { id: string; name: string } | null;
}

// --- Раздел 4
export interface LatLng { lat: number; lng: number }
export interface MatchedEntryPoint extends LatLng { id: string; name: string; barrierCode: string | null }
export interface GeoPlace extends LatLng {
  placeId: string; title: string; subtitle: string; matchedEntryPoints: MatchedEntryPoint[];
}
export interface ReverseResult extends LatLng {
  formattedAddress: string;
  nearestEntryPoint: (MatchedEntryPoint & { distanceMeters: number }) | null;
}
export interface NearbyEntryPoint extends MatchedEntryPoint {
  address: string; driverInstructions: string | null; distanceMeters: number;
}

// --- Раздел 5
export interface QuoteStop extends LatLng {
  sequence: number; type: StopType; address: string; entryPointId: string | null;
}
export interface QuoteRequest {
  orderType: OrderType; organizationId: string | null; womenOnly: boolean; carClass: CarClass | null; stops: QuoteStop[];
}
export interface FareBreakdown {
  baseFareMinorUnits: number; distanceFareMinorUnits: number; timeFareMinorUnits: number;
  trafficAdjustmentMinorUnits: number; multiStopFeeMinorUnits: number;
}
export interface ClassQuote {
  quoteId: string; carClass: CarClass; availableDriversNearby: number; estimatedPickupSeconds: number;
  currency: string; totalAmountMinorUnits: number; breakdown: FareBreakdown;
}
export interface QuoteResponse {
  pricingVersion: string; distanceMeters: number; freeFlowDurationSeconds: number;
  trafficAdjustedDurationSeconds: number; congestionRatio: number; congestionLevel: CongestionLevel;
  trafficSource: TrafficSource; routePolyline: string; expiresAt: string; quotes: ClassQuote[];
}

// --- Разделы 6 и 8
export interface CreateTripBody { quoteId: string; paymentMethod: PaymentMethod; comment?: string }
export interface TripVehicle { make: string; model: string; color: string; plateNumber: string; carClass: CarClass }
/** heading и speedKmh пустые, пока телефон водителя их не прислал (например, сразу после выхода на линию). */
export interface TripLocation extends LatLng { heading: number | null; speedKmh: number | null; updatedAt: string }
export interface TripStop extends LatLng {
  id: string; sequence: number; type: StopType; status: StopStatus; address: string;
  barrierCode: string | null; driverInstructions: string | null; contactNote: string | null;
}
export interface TripDriver {
  id: string; firstName: string; ratingAverage: number; womenVerified: boolean;
  /** Есть только от DRIVER_ASSIGNED до IN_PROGRESS. */
  phone: string | null; currentLocation: TripLocation | null;
  vehicle: TripVehicle | null;
}
export interface TripTimestamps {
  createdAt: string; assignedAt: string | null; arrivedAt: string | null; startedAt: string | null;
  completedAt: string | null; cancelledAt: string | null;
}
/** TripView. Времени прибытия здесь нет: оно приходит только в событии DRIVER_LOCATION_UPDATED (см. pickupEtaSeconds). */
export interface TripDto {
  id: string; status: TripStatus; orderType: OrderType; carClass: CarClass; womenOnly: boolean;
  paymentMethod: PaymentMethod; paymentStatus: PaymentStatus; currency: string; lockedFareMinorUnits: number;
  plannedDistanceMeters: number; coveredDistanceMeters: number; progressPercent: number; cancellationAllowed: boolean;
  trafficSource: TrafficSource; routePolyline: string | null; stops: TripStop[];
  commuter: { id: string; firstName: string; ratingAverage: number; phone: string | null };
  driver: TripDriver | null; organization: { id: string; name: string } | null; shareTrip: ShareTrip | null;
  myRatingSubmitted: boolean; timestamps: TripTimestamps;
}
/** TripSummaryView: строка истории. */
export interface TripSummaryDto {
  id: string; status: TripStatus; orderType: OrderType; carClass: CarClass; lockedFareMinorUnits: number; currency: string;
  pickupAddress: string; finalDropoffAddress: string; createdAt: string; completedAt: string | null; myRatingSubmitted: boolean;
}
/** PublicTrackResponse: публичная страница поездки, без личных данных. */
export interface TrackDto {
  status: TripStatus; driverFirstName: string | null; vehicle: Omit<TripVehicle, 'carClass'> | null;
  pickupAddress: string | null; dropoffAddress: string | null; progressPercent: number; etaSeconds: number | null;
  routePolyline: string | null; driverLocation: (LatLng & { heading: number | null; updatedAt: string }) | null; completedAt: string | null;
}
export interface ShareTrip { active: boolean; shareUrl: string | null; expiresAt: string }
export interface ShareCreated { token: string; shareUrl: string; expiresAt: string }
export interface QrIntent {
  paymentId: string; provider: string; status: PaymentStatus; amountMinorUnits: number;
  currency: string; qrPayload: string; expiresAt: string;
}
export interface MockConfirmResult { paymentId: string; status: PaymentStatus; paidAt: string | null }
export interface RatingCreated { id: string; tripId: string; score: number; comment: string | null; createdAt: string }
export interface ComplaintCreated { id: string; status: ComplaintStatus; createdAt: string }

// --- Раздел 10
export type TripEvent =
  | { eventType: 'TRIP_STATUS_CHANGED'; tripId: string; previousStatus: TripStatus; status: TripStatus;
      cancellationAllowed: boolean; progressPercent: number; timestamp: string }
  | { eventType: 'DRIVER_LOCATION_UPDATED'; tripId: string; lat: number; lng: number; heading: number | null;
      speedKmh: number | null; etaSeconds: number; coveredDistanceMeters: number; progressPercent: number;
      cancellationAllowed: boolean; timestamp: string }
  | { eventType: 'PAYMENT_STATUS_CHANGED'; tripId: string; paymentId: string; paymentStatus: PaymentStatus; timestamp: string };
export type TrackEvent =
  | { eventType: 'TRACK_UPDATE'; status: TripStatus; lat: number; lng: number; heading: number | null;
      etaSeconds: number; progressPercent: number; timestamp: string }
  | { eventType: 'TRACK_TERMINATED'; status: 'COMPLETED' | 'CANCELLED' | 'NO_DRIVER_FOUND' | 'REVOKED'; completedAt: string | null };
