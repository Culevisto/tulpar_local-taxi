import '../../core/models/enums.dart';
import '../../core/models/json.dart';
import '../geo/geo_models.dart';

/// Остановка в запросе цены. Ровно шесть полей из контракта, лишние сервер не принимает (раздел 5).
class QuoteStop {
  const QuoteStop(this.sequence, this.type, this.place);
  final int sequence;
  final StopType type;
  final PickedAddress place;

  Json toJson() => {
    'sequence': sequence,
    'type': type.name,
    'lat': place.point.lat,
    'lng': place.point.lng,
    // Сервер принимает не больше 240 символов.
    'address': place.address.length > 240 ? place.address.substring(0, 240) : place.address,
    'entryPointId': place.entryPointId,
  };
}

class QuoteRequest {
  const QuoteRequest({required this.orderType, this.organizationId, this.womenOnly = false, this.carClass, required this.stops});
  final OrderType orderType;
  final String? organizationId;
  final bool womenOnly;

  /// null: сервер вернёт все четыре класса одним ответом.
  final CarClass? carClass;
  final List<QuoteStop> stops;

  /// Правила раздела 5. Возвращает false, если такой запрос сервер точно отклонит.
  bool get isValid {
    final n = stops.length;
    if (orderType == OrderType.SINGLE ? n != 2 : n < 3 || n > 4) return false;
    if (orderType == OrderType.B2B_BATCH && organizationId == null) return false;
    for (var i = 0; i < n; i++) {
      final s = stops[i];
      final typeOk = i == 0 ? s.type == StopType.PICKUP : (i == n - 1 ? s.type == StopType.DROPOFF : s.type.isWaypoint);
      if (!typeOk || s.sequence != i || !s.place.point.inServiceArea) return false;
    }
    return true;
  }

  Json toJson() => {
    'orderType': orderType.name,
    'organizationId': orderType == OrderType.B2B_BATCH ? organizationId : null,
    'womenOnly': womenOnly,
    'carClass': carClass?.name,
    'stops': [for (final s in stops) s.toJson()],
  };
}

class FareBreakdown {
  const FareBreakdown(this.base, this.distance, this.time, this.traffic, this.multiStop);
  final int base, distance, time, traffic, multiStop;

  factory FareBreakdown.fromJson(Json j) => FareBreakdown(
    j.integer('baseFareMinorUnits'),
    j.integer('distanceFareMinorUnits'),
    j.integer('timeFareMinorUnits'),
    j.integer('trafficAdjustmentMinorUnits'),
    j.integer('multiStopFeeMinorUnits'),
  );
}

class ClassQuote {
  const ClassQuote(this.quoteId, this.carClass, this.driversNearby, this.pickupSeconds, this.currency, this.totalMinor, this.breakdown);
  final String quoteId, currency;
  final CarClass carClass;
  final int driversNearby, pickupSeconds, totalMinor;
  final FareBreakdown breakdown;

  factory ClassQuote.fromJson(Json j) => ClassQuote(
    j.str('quoteId'),
    j.enumOf('carClass', CarClass.values),
    j.integer('availableDriversNearby'),
    j.integer('estimatedPickupSeconds'),
    j.str('currency'),
    j.integer('totalAmountMinorUnits'),
    FareBreakdown.fromJson(j.obj('breakdown')),
  );
}

class QuoteResponse {
  const QuoteResponse({
    required this.distanceMeters,
    required this.durationSeconds,
    this.congestion,
    this.trafficSource,
    this.routePolyline,
    required this.expiresAt,
    required this.quotes,
  });
  final int distanceMeters, durationSeconds;
  final CongestionLevel? congestion;
  final TrafficSource? trafficSource;
  final String? routePolyline;
  final DateTime expiresAt;
  final List<ClassQuote> quotes;

  factory QuoteResponse.fromJson(Json j) => QuoteResponse(
    distanceMeters: j.integer('distanceMeters'),
    durationSeconds: j.integer('trafficAdjustedDurationSeconds'),
    congestion: j.enumOrNull('congestionLevel', CongestionLevel.values),
    trafficSource: j.enumOrNull('trafficSource', TrafficSource.values),
    routePolyline: j.strOrNull('routePolyline'),
    expiresAt: j.time('expiresAt'),
    quotes: j.list('quotes', ClassQuote.fromJson),
  );
}
