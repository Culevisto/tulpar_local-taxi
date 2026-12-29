/**
 * Типы строго по схеме сервера: contract/openapi-generated.json. Имена и состав полей проверяет tests/contract.test.ts.
 * Схема не отмечает, что может прийти пустым, поэтому null стоит там, где пустое значение возможно по смыслу.
 */
export type StaffRole = 'MANAGER' | 'ADMIN';
export type AccountStatus = 'ACTIVE' | 'SUSPENDED' | 'BLOCKED';
export type DriverVerification = 'UNSUBMITTED' | 'PENDING_VERIFICATION' | 'VERIFIED' | 'REJECTED' | 'SUSPENDED';
export type CarClass = 'ECONOMY' | 'COMFORT' | 'BUSINESS' | 'MINIVAN';
export type OrderType = 'SINGLE' | 'B2B_BATCH';
export type PaymentMethod = 'CASH' | 'MOCK_QR' | 'ORGANIZATION_INVOICE';
export type PaymentStatus = 'PENDING' | 'PAID' | 'FAILED' | 'REFUNDED';
export type StopType = 'PICKUP' | 'WAYPOINT_PICKUP' | 'WAYPOINT_DROPOFF' | 'DROPOFF';
export type StopStatus = 'PENDING' | 'REACHED' | 'COMPLETED';
export type ComplaintStatus = 'OPEN' | 'IN_REVIEW' | 'RESOLVED' | 'DISMISSED';
export type Locale = 'en' | 'ky';

export const TRIP_STATUSES = [
  'CREATED', 'SEARCHING_DRIVER', 'DRIVER_ASSIGNED', 'DRIVER_EN_ROUTE', 'DRIVER_ARRIVED',
  'IN_PROGRESS', 'COMPLETED', 'CANCELLED', 'NO_DRIVER_FOUND',
] as const;
export type TripStatus = (typeof TRIP_STATUSES)[number];
export const isTerminal = (s: TripStatus) => s === 'COMPLETED' || s === 'CANCELLED' || s === 'NO_DRIVER_FOUND';
export const COMPLAINT_STATUSES: ComplaintStatus[] = ['OPEN', 'IN_REVIEW', 'RESOLVED', 'DISMISSED'];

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
export interface LatLng { lat: number; lng: number }

/** Раздел 3: состав ответа с токенами. */
export interface Tokens {
  accessToken: string; accessTokenExpiresAt: string; refreshToken: string; refreshTokenExpiresAt: string;
}

// --- Вход сотрудника
export interface StaffView { id: string; email: string; fullName: string; role: StaffRole }
export type StaffLoginResponse = Tokens & { staff: StaffView };

// --- Водители
export interface Vehicle { id: string; make: string; model: string; year: number; color: string; plateNumber: string; carClass: CarClass; approved: boolean }
/** driverId — это и есть userId: его же принимает /users/{userId}/block. Статуса аккаунта сервер не присылает. */
export interface DriverAdminSummary {
  driverId: string; phone: string; firstName: string; lastName: string; verificationStatus: DriverVerification;
  online: boolean; womenVerified: boolean; ratingAverage: number | null; ratingCount: number; vehicle: Vehicle | null; createdAt: string;
}
export interface LedgerEntry {
  id: string; tripId: string | null; type: string; amountMinorUnits: number; commissionRatePercent: number | null;
  tripFareMinorUnits: number | null; createdAt: string;
}
export interface DriverAdminDetail extends DriverAdminSummary {
  rejectionReason: string | null; licenseNumber: string | null;
  /** Минус — долг водителя перед Tulpar, плюс — Tulpar должен водителю. */
  commissionBalanceMinorUnits: number; currency: string; recentLedgerEntries: LedgerEntry[];
}
export interface VerifyDriverBody { approveVehicle: boolean; womenVerified?: boolean; note?: string }

// --- Поездки
export interface TripSummaryView {
  id: string; status: TripStatus; orderType: OrderType; carClass: CarClass; lockedFareMinorUnits: number; currency: string;
  pickupAddress: string; finalDropoffAddress: string; createdAt: string; completedAt: string | null; myRatingSubmitted: boolean;
}
export interface TripStop extends LatLng {
  id: string; sequence: number; type: StopType; status: StopStatus; address: string;
  barrierCode: string | null; driverInstructions: string | null; contactNote: string | null;
}
export interface TripView {
  id: string; status: TripStatus; orderType: OrderType; carClass: CarClass; womenOnly: boolean;
  paymentMethod: PaymentMethod; paymentStatus: PaymentStatus; currency: string; lockedFareMinorUnits: number;
  plannedDistanceMeters: number; coveredDistanceMeters: number; progressPercent: number; cancellationAllowed: boolean;
  trafficSource: 'TOMTOM_LIVE' | 'HISTORICAL_PROFILE' | 'SYNTHETIC_FALLBACK'; routePolyline: string | null; stops: TripStop[];
  commuter: { id: string; firstName: string; ratingAverage: number | null; phone: string | null };
  driver: {
    id: string; firstName: string; ratingAverage: number | null; womenVerified: boolean; phone: string | null;
    vehicle: Pick<Vehicle, 'make' | 'model' | 'color' | 'plateNumber' | 'carClass'> | null;
    currentLocation: (LatLng & { heading: number | null; speedKmh: number | null; updatedAt: string }) | null;
  } | null;
  organization: { id: string; name: string } | null;
  shareTrip: { active: boolean; shareUrl: string | null; expiresAt: string } | null;
  myRatingSubmitted: boolean;
  timestamps: Record<'createdAt', string> & Record<'assignedAt' | 'arrivedAt' | 'startedAt' | 'completedAt' | 'cancelledAt', string | null>;
}
export interface TripEventView {
  id: string; eventType: string; fromStatus: TripStatus | null; toStatus: TripStatus | null; actorId: string | null; actorRole: string | null;
  metadataJson: string | null; createdAt: string;
}
export interface PaymentSnapshot {
  paymentId: string; method: PaymentMethod; status: PaymentStatus; amountMinorUnits: number; currency: string; providerRef: string | null; paidAt: string | null;
}
export interface RatingSnapshot { id: string; raterId: string; rateeId: string; direction: string; score: number; comment: string | null; createdAt: string }
export interface ComplaintSnapshot {
  id: string; reporterId: string; reportedUserId: string | null; category: string; description: string; status: ComplaintStatus; resolutionNote: string | null; createdAt: string;
}
export interface TripAdminDetail { trip: TripView; events: TripEventView[]; payment: PaymentSnapshot | null; ratings: RatingSnapshot[]; complaints: ComplaintSnapshot[] }

// --- Организации
export interface Organization { id: string; name: string; taxId: string | null; billingEmail: string; contactPhone: string | null; active: boolean; createdAt: string }
export interface CreateOrganizationBody { name: string; billingEmail: string; taxId?: string; contactPhone?: string }
export type UpdateOrganizationBody = Partial<{ name: string; billingEmail: string; contactPhone: string; active: boolean }>;
export interface OrganizationMember { userId: string; phone: string; firstName: string; lastName: string; addedAt: string }
export type InvoiceStatus = 'UNPAID' | 'PAID' | 'VOID';
export interface Invoice { invoiceId: string; periodStart: string; periodEnd: string; tripCount: number; totalAmountMinorUnits: number; status: InvoiceStatus }

// --- Точки входа. POST и PATCH принимают одно и то же полное тело.
export interface EntryPointBody extends LatLng {
  nameEn: string; nameKy: string; address: string; barrierCode: string | null; driverInstructionsEn: string | null; driverInstructionsKy: string | null;
}
export interface EntryPoint extends EntryPointBody { id: string; createdAt: string }

// --- Жалобы и аудит. Людей сервер называет только по ID.
export interface ComplaintView extends ComplaintSnapshot { tripId: string | null; resolvedByStaffId: string | null; updatedAt: string }
export interface ComplaintPatch { status: ComplaintStatus; resolutionNote: string }
export interface AuditLog {
  id: string; staffId: string; action: string; targetType: string; targetId: string | null; reason: string | null;
  /** JSON, записанный строкой. */
  metadata: string | null; requestId: string | null; createdAt: string;
}
/** Все действия, которые пишет сервер (ответ бэкенда на вопрос 9). */
export const AUDIT_ACTIONS: Record<string, string[]> = {
  COMPLAINT: ['RESOLVE_COMPLAINT'],
  DRIVER: ['VERIFY_DRIVER', 'REJECT_DRIVER', 'SUSPEND_DRIVER', 'SET_WOMEN_VERIFIED'],
  ENTRY_POINT: ['CREATE_ENTRY_POINT', 'UPDATE_ENTRY_POINT', 'DELETE_ENTRY_POINT'],
  ORGANIZATION: ['CREATE_ORGANIZATION', 'UPDATE_ORGANIZATION', 'ADD_ORGANIZATION_MEMBER', 'REMOVE_ORGANIZATION_MEMBER'],
  TRIP: ['FORCE_CANCEL_TRIP'],
  STAFF: ['STAFF_LOGOUT', 'CREATE_STAFF', 'UPDATE_STAFF_STATUS'],
  SYSTEM_SETTING: ['UPDATE_SYSTEM_SETTINGS'],
  USER: ['BLOCK_USER', 'UNBLOCK_USER'],
};

// --- Аналитика
export interface AnalyticsSummary {
  totalTrips: number; completedTrips: number; cancelledTrips: number; noDriverFoundTrips: number; completionRatePercent: number;
  /** Сумма завершённых поездок. */ grossMerchandiseValueMinorUnits: number;
  /** Комиссия Tulpar. */ platformCommissionMinorUnits: number;
  averageEtaErrorSeconds: number | null; activeDriversOnlineNow: number; currency: string;
}
export interface TimeseriesPoint {
  bucketStart: string; tripsCompleted: number; tripsCancelled: number; revenueMinorUnits: number; avgCongestionRatio: number | null; avgEtaErrorSeconds: number | null;
}

// --- Настройки и сотрудники
export interface Settings { commissionRatePercent: number; dispatchOfferTimeoutSeconds: number; quoteTtlSeconds: number; allowedKgPhonePrefixes: string[] }
export interface StaffSummary extends StaffView { status: AccountStatus; createdAt: string }
export interface CreateStaffBody { email: string; fullName: string; role: StaffRole; temporaryPassword: string }

/** Ограничения сервера: схема и ответы бэкенда. */
export const LIMITS = {
  reason: 500, cancelReasonMin: 10, note: 500, resolutionNote: 1000,
  orgName: 160, taxId: 32, email: 160, contactPhone: 20,
  entryPointName: 160, address: 240, barrierCode: 32,
  staffName: 120, passwordMin: 8, passwordMax: 128,
  commission: [0, 50], dispatch: [5, 120], quoteTtl: [60, 1800], analyticsDays: 366,
} as const;

export type Granularity = 'HOUR' | 'DAY';
export type Dataset = 'TRIPS' | 'TELEMETRY';
export type ExportFormat = 'CSV' | 'PARQUET';

/** Раздел 9.8: 53 кода по умолчанию, список скопирован из контракта. */
export const DEFAULT_PREFIXES = (
  '220 221 222 223 224 225 226 227 500 501 502 503 504 505 507 508 509 ' +
  '550 551 552 553 554 555 556 557 558 559 700 701 702 703 704 705 706 707 708 709 ' +
  '755 770 771 772 773 774 775 776 777 778 779 990 995 997 998 999').split(' ');
