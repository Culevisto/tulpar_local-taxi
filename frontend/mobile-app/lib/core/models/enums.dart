// Имена значений намеренно совпадают с контрактом буква в букву (раздел 1.6), поэтому они в верхнем регистре.
// ignore_for_file: constant_identifier_names

enum UserRole { COMMUTER, DRIVER, MANAGER, ADMIN }

enum AccountStatus { ACTIVE, SUSPENDED, BLOCKED }

enum Gender { FEMALE, MALE, UNSPECIFIED }

enum DriverVerification { UNSUBMITTED, PENDING_VERIFICATION, VERIFIED, REJECTED, SUSPENDED }

enum CarClass { ECONOMY, COMFORT, BUSINESS, MINIVAN }

enum OrderType { SINGLE, B2B_BATCH }

enum PaymentMethod { CASH, MOCK_QR, ORGANIZATION_INVOICE }

enum PaymentStatus { PENDING, PAID, FAILED, REFUNDED }

enum TrafficSource { TOMTOM_LIVE, HISTORICAL_PROFILE, SYNTHETIC_FALLBACK }

enum CongestionLevel { FREE_FLOW, MODERATE, HEAVY, SEVERE }

enum TripStatus {
  CREATED,
  SEARCHING_DRIVER,
  DRIVER_ASSIGNED,
  DRIVER_EN_ROUTE,
  DRIVER_ARRIVED,
  IN_PROGRESS,
  COMPLETED,
  CANCELLED,
  NO_DRIVER_FOUND;

  bool get isTerminal => this == COMPLETED || this == CANCELLED || this == NO_DRIVER_FOUND;

  /// Водитель назначен, но пассажир ещё не в машине.
  bool get isApproach => this == DRIVER_ASSIGNED || this == DRIVER_EN_ROUTE;

  /// Раздел 6: телефоны видны только на этих статусах.
  bool get phonesVisible => this == DRIVER_ASSIGNED || this == DRIVER_EN_ROUTE || this == DRIVER_ARRIVED || this == IN_PROGRESS;

  /// Следующий шаг водителя. На остальных статусах переходов у водителя нет.
  TripStatus? get nextForDriver => switch (this) {
    DRIVER_ASSIGNED => DRIVER_EN_ROUTE,
    DRIVER_EN_ROUTE => DRIVER_ARRIVED,
    DRIVER_ARRIVED => IN_PROGRESS,
    IN_PROGRESS => COMPLETED,
    _ => null,
  };
}

enum StopType {
  PICKUP,
  WAYPOINT_PICKUP,
  WAYPOINT_DROPOFF,
  DROPOFF;

  bool get isWaypoint => this == WAYPOINT_PICKUP || this == WAYPOINT_DROPOFF;
}

enum StopStatus { PENDING, REACHED, COMPLETED }

enum LedgerEntryType { CASH_COMMISSION_DEBIT, QR_TRIP_CREDIT, B2B_TRIP_CREDIT, MANUAL_ADJUSTMENT }

enum ComplaintStatus { OPEN, IN_REVIEW, RESOLVED, DISMISSED }

enum Platform { ANDROID, IOS, WEB }
