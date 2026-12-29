// Поездка: TripView и TripSummaryView из openapi-generated.json (раздел 6 контракта).
import '../../core/models/enums.dart';
import '../../core/models/json.dart';
import '../../core/util/geo.dart';

class TripVehicle {
  const TripVehicle(this._j);
  final Json _j;
  String get title => [_j.strOrNull('color'), _j.strOrNull('make'), _j.strOrNull('model')].whereType<String>().join(' ');
  String? get plate => _j.strOrNull('plateNumber');
}

class TripStop {
  const TripStop(this._j);
  final Json _j;
  String? get id => _j.strOrNull('id');
  int get sequence => _j.integer('sequence');
  StopType? get type => _j.enumOrNull('type', StopType.values);
  StopStatus? get status => _j.enumOrNull('status', StopStatus.values);
  String get address => _j.strOrNull('address') ?? '';
  String? get barrierCode => _j.strOrNull('barrierCode');
  String? get driverInstructions => _j.strOrNull('driverInstructions');
  String? get contactNote => _j.strOrNull('contactNote');
  GeoPoint get point => GeoPoint.fromJson(_j);
}

/// Второй участник поездки: для пассажира это водитель, для водителя пассажир.
class TripPerson {
  const TripPerson(this._j, this._status);
  final Json _j;
  final TripStatus _status;

  String get name => _j.strOrNull('firstName') ?? '';
  bool get womenVerified => _j.boolOrNull('womenVerified') ?? false;
  double? get rating => _j.numOrNull('ratingAverage');

  /// Правило приватности продублировано здесь: даже если сервер пришлёт номер не вовремя, экран его не покажет.
  String? get phone => _status.phonesVisible ? _j.strOrNull('phone') : null;

  GeoPoint? get currentLocation {
    final l = _status.isTerminal ? null : _j.objOrNull('currentLocation');
    return l == null ? null : GeoPoint.fromJson(l);
  }

  double get heading => _j.objOrNull('currentLocation')?.numOrNull('heading') ?? 0;

  TripVehicle? get vehicle {
    final v = _j.objOrNull('vehicle');
    return v == null ? null : TripVehicle(v);
  }
}

class ShareTripInfo {
  const ShareTripInfo(this.active, this.shareUrl, this.expiresAt);
  final bool active;
  final String? shareUrl;
  final DateTime? expiresAt;
}

/// Поездка хранит исходный ответ сервера, поэтому события STOMP просто накладываются поверх него.
class TripDto {
  TripDto._(this.raw, this.id, this.status);
  final Json raw;
  final String id;
  final TripStatus status;

  factory TripDto.fromJson(Json j) => TripDto._(j, j.str('id'), j.enumOf('status', TripStatus.values));

  TripDto patched(Json patch) => TripDto.fromJson({...raw, ...patch});

  TripPerson? _person(String key) {
    final p = raw.objOrNull(key);
    return p == null ? null : TripPerson(p, status);
  }

  late final TripPerson? driver = _person('driver');
  late final TripPerson? commuter = _person('commuter');

  late final List<TripStop> stops = raw['stops'] == null ? const [] : (raw.list('stops', TripStop.new)..sort((a, b) => a.sequence.compareTo(b.sequence)));

  late final List<GeoPoint> route = decodePolyline(raw.strOrNull('routePolyline')) ?? [for (final s in stops) s.point];

  ShareTripInfo? get share {
    final s = status.isTerminal ? null : raw.objOrNull('shareTrip');
    return s == null ? null : ShareTripInfo(s.boolean('active'), s.strOrNull('shareUrl'), s.timeOrNull('expiresAt'));
  }

  OrderType? get orderType => raw.enumOrNull('orderType', OrderType.values);
  CarClass? get carClass => raw.enumOrNull('carClass', CarClass.values);
  bool get womenOnly => raw.boolOrNull('womenOnly') ?? false;
  PaymentMethod? get paymentMethod => raw.enumOrNull('paymentMethod', PaymentMethod.values);
  PaymentStatus? get paymentStatus => raw.enumOrNull('paymentStatus', PaymentStatus.values);
  int get fareMinor => raw.integer('lockedFareMinorUnits');
  String get currency => raw.strOrNull('currency') ?? 'KGS';
  String? get organizationName => raw.objOrNull('organization')?.strOrNull('name');

  /// QR выдаётся только в пути или после поездки, раньше сервер отвечает 409.
  bool get canPayByQr =>
      paymentMethod == PaymentMethod.MOCK_QR &&
      (status == TripStatus.IN_PROGRESS || status == TripStatus.COMPLETED) &&
      paymentStatus != PaymentStatus.PAID &&
      paymentStatus != PaymentStatus.REFUNDED;

  bool get rated => raw.boolOrNull('myRatingSubmitted') ?? false;
  bool get canRate => status == TripStatus.COMPLETED && !rated;

  double? get progress => raw.numOrNull('progressPercent')?.clamp(0, 100).toDouble();

  /// В ответах REST времени прибытия нет: его приносит событие DRIVER_LOCATION_UPDATED, а хранит TripController.
  /// До начала поездки там длительность всей поездки, поэтому время подачи считаем сами.
  int? get etaSeconds {
    final car = driver?.currentLocation;
    return switch (status) {
      TripStatus.DRIVER_ASSIGNED || TripStatus.DRIVER_EN_ROUTE => car == null || stops.isEmpty ? null : pickupEtaSeconds(car, stops.first.point),
      TripStatus.IN_PROGRESS => raw.numOrNull('etaSeconds')?.round(),
      _ => null,
    };
  }

  DateTime? _time(String key) => raw.objOrNull('timestamps')?.timeOrNull(key);
  DateTime? get createdAt => _time('createdAt');
  DateTime? get completedAt => _time('completedAt');
  DateTime? get cancelledAt => _time('cancelledAt');

  /// Правило 50 %: сначала верим флагу сервера, без него считаем по формуле контракта covered * 2 >= planned.
  /// Если данных нет совсем, кнопка доступна, а решение остаётся за сервером (409).
  bool get cancellationAllowed {
    if (status.isTerminal) return false;
    final flag = raw.boolOrNull('cancellationAllowed');
    if (flag != null) return flag;
    final covered = raw.numOrNull('coveredDistanceMeters'), planned = raw.numOrNull('plannedDistanceMeters');
    return status != TripStatus.IN_PROGRESS || covered == null || planned == null || covered * 2 < planned;
  }

  List<TripStop> get openWaypoints => [
    for (final s in stops)
      if ((s.type?.isWaypoint ?? false) && s.status != StopStatus.COMPLETED) s,
  ];

  /// Куда водитель едет сейчас.
  TripStop? get nextStop {
    if (stops.isEmpty) return null;
    if (status != TripStatus.IN_PROGRESS) return stops.first;
    return openWaypoints.firstOrNull ?? stops.last;
  }
}

/// Строка истории. Остановок, водителя и оплаты в ней нет, за ними идём в саму поездку.
class TripSummary {
  const TripSummary({
    required this.id,
    required this.status,
    this.orderType,
    this.carClass,
    required this.fareMinor,
    required this.currency,
    required this.pickupAddress,
    required this.dropoffAddress,
    this.createdAt,
  });
  final String id, currency, pickupAddress, dropoffAddress;
  final TripStatus status;
  final OrderType? orderType;
  final CarClass? carClass;
  final int fareMinor;
  final DateTime? createdAt;

  factory TripSummary.fromJson(Json j) => TripSummary(
    id: j.str('id'),
    status: j.enumOf('status', TripStatus.values),
    orderType: j.enumOrNull('orderType', OrderType.values),
    carClass: j.enumOrNull('carClass', CarClass.values),
    fareMinor: j.integer('lockedFareMinorUnits'),
    currency: j.strOrNull('currency') ?? 'KGS',
    pickupAddress: j.strOrNull('pickupAddress') ?? '',
    dropoffAddress: j.strOrNull('finalDropoffAddress') ?? '',
    createdAt: j.timeOrNull('createdAt'),
  );
}
