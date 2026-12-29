import '../../core/models/enums.dart';
import '../../core/models/json.dart';
import '../../core/util/geo.dart';

class VehicleForm {
  const VehicleForm({required this.make, required this.model, required this.year, required this.color, required this.plateNumber, required this.carClass});
  final String make, model, color, plateNumber;
  final int year;
  final CarClass carClass;

  Json toJson() => {'make': make, 'model': model, 'year': year, 'color': color, 'plateNumber': plateNumber, 'carClass': carClass.name};
}

class DriverVehicle extends VehicleForm {
  const DriverVehicle({
    required super.make,
    required super.model,
    required super.year,
    required super.color,
    required super.plateNumber,
    required super.carClass,
    required this.approved,
  });
  final bool approved;

  factory DriverVehicle.fromJson(Json j) => DriverVehicle(
    make: j.str('make'),
    model: j.str('model'),
    year: j.integer('year'),
    color: j.str('color'),
    plateNumber: j.str('plateNumber'),
    carClass: j.enumOf('carClass', CarClass.values),
    approved: j.boolean('approved'),
  );
}

/// DriverProfileView, раздел 7.
class DriverProfile {
  const DriverProfile({
    required this.driverId,
    required this.verification,
    this.rejectionReason,
    required this.online,
    required this.womenVerified,
    this.licenseNumber,
    this.ratingAverage,
    required this.ratingCount,
    required this.balanceMinor,
    required this.currency,
    this.vehicle,
  });
  final String driverId, currency;
  final DriverVerification verification;
  final String? rejectionReason, licenseNumber;
  final bool online, womenVerified;
  final double? ratingAverage;
  final int ratingCount, balanceMinor;
  final DriverVehicle? vehicle;

  /// Выйти на линию можно только с проверенной анкетой и одобренной машиной.
  bool get canGoOnline => verification == DriverVerification.VERIFIED && (vehicle?.approved ?? false);

  factory DriverProfile.fromJson(Json j) {
    final v = j.objOrNull('vehicle');
    return DriverProfile(
      driverId: j.str('driverId'),
      verification: j.enumOf('verificationStatus', DriverVerification.values),
      rejectionReason: j.strOrNull('rejectionReason'),
      online: j.boolean('online'),
      womenVerified: j.boolOrNull('womenVerified') ?? false,
      licenseNumber: j.strOrNull('licenseNumber'),
      ratingAverage: j.numOrNull('ratingAverage'),
      ratingCount: j.intOrNull('ratingCount') ?? 0,
      balanceMinor: j.integer('commissionBalanceMinorUnits'),
      currency: j.strOrNull('currency') ?? 'KGS',
      vehicle: v == null ? null : DriverVehicle.fromJson(v),
    );
  }
}

/// DISPATCH_OFFER, раздел 10. Адреса высадки в событии нет, есть только число остановок.
class DispatchOffer {
  const DispatchOffer({
    required this.offerId,
    required this.tripId,
    this.orderType,
    this.carClass,
    required this.womenOnly,
    required this.fareMinor,
    required this.currency,
    required this.pickupDistanceMeters,
    required this.pickupEtaSeconds,
    required this.tripDistanceMeters,
    required this.pickupAddress,
    this.pickupBarrierCode,
    required this.pickupPoint,
    required this.stopsCount,
    required this.expiresAt,
  });
  final String offerId, tripId, currency, pickupAddress;
  final OrderType? orderType;
  final CarClass? carClass;
  final bool womenOnly;
  final int fareMinor, pickupDistanceMeters, pickupEtaSeconds, tripDistanceMeters, stopsCount;
  final String? pickupBarrierCode;
  final GeoPoint pickupPoint;
  final DateTime expiresAt;

  factory DispatchOffer.fromJson(Json j) {
    final p = j.obj('pickup');
    return DispatchOffer(
      offerId: j.str('offerId'),
      tripId: j.str('tripId'),
      orderType: j.enumOrNull('orderType', OrderType.values),
      carClass: j.enumOrNull('carClass', CarClass.values),
      womenOnly: j.boolOrNull('womenOnly') ?? false,
      fareMinor: j.integer('lockedFareMinorUnits'),
      currency: j.str('currency'),
      pickupDistanceMeters: j.number('pickupDistanceMeters').round(),
      pickupEtaSeconds: j.number('pickupEtaSeconds').round(),
      tripDistanceMeters: j.number('tripDistanceMeters').round(),
      pickupAddress: p.str('address'),
      pickupBarrierCode: p.strOrNull('barrierCode'),
      pickupPoint: GeoPoint.fromJson(p),
      stopsCount: j.integer('stopsCount'),
      expiresAt: j.time('expiresAt'),
    );
  }
}

class LedgerSummary {
  const LedgerSummary(this.balanceMinor, this.earningsMinor, this.commissionMinor, this.trips, this.currency);
  final int balanceMinor, earningsMinor, commissionMinor, trips;
  final String currency;

  factory LedgerSummary.fromJson(Json j) => LedgerSummary(
    j.integer('currentBalanceMinorUnits'),
    j.integer('todayEarningsMinorUnits'),
    j.integer('todayCommissionMinorUnits'),
    j.integer('todayCompletedTrips'),
    j.str('currency'),
  );
}

/// LedgerItemView: строка журнала комиссии.
class LedgerEntry {
  const LedgerEntry(this._j);
  final Json _j;
  LedgerEntryType? get type => _j.enumOrNull('type', LedgerEntryType.values);

  /// Списание всегда с минусом, начисление с плюсом, даже если сервер пришлёт сумму без знака. Ручная правка: как есть.
  int get amountMinor {
    final v = _j.integer('amountMinorUnits');
    return switch (type) {
      LedgerEntryType.CASH_COMMISSION_DEBIT => -v.abs(),
      LedgerEntryType.QR_TRIP_CREDIT || LedgerEntryType.B2B_TRIP_CREDIT => v.abs(),
      _ => v,
    };
  }

  double? get ratePercent => _j.numOrNull('commissionRatePercent');
  int? get fareMinor => _j.intOrNull('tripFareMinorUnits');
  DateTime? get createdAt => _j.timeOrNull('createdAt');
  String? get tripId => _j.strOrNull('tripId');
}
