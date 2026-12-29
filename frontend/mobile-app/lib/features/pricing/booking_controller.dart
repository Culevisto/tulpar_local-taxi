import 'dart:async';

import 'package:flutter/foundation.dart';

import '../../app_services.dart';
import '../../core/models/enums.dart';
import '../../core/network/api_exception.dart';
import '../auth/auth_models.dart';
import '../geo/geo_models.dart';
import '../trips/trip_models.dart';
import 'pricing_models.dart';

class DraftStop {
  DraftStop(this.type, [this.place]);
  StopType type;
  PickedAddress? place;
}

/// Черновик заказа и его цена.
class BookingController extends ChangeNotifier {
  BookingController(this._app, this.user);
  final AppServices _app;
  UserDto user;

  OrderType orderType = OrderType.SINGLE;
  List<DraftStop> stops = [DraftStop(StopType.PICKUP), DraftStop(StopType.DROPOFF)];
  CarClass carClass = CarClass.COMFORT;

  /// Пассажир выбрал класс сам: больше не подсказываем другой.
  bool _classPicked = false;
  bool womenOnly = false;
  PaymentMethod singlePayment = PaymentMethod.CASH;

  QuoteResponse? quote;
  Object? error;
  bool loading = false;
  int _request = 0;
  bool _disposed = false;

  /// Для бизнес-поездки доступен только счёт организации, для обычной наличные и QR (как в макете).
  PaymentMethod get payment => orderType == OrderType.B2B_BATCH ? PaymentMethod.ORGANIZATION_INVOICE : singlePayment;
  bool get needsOrganization => orderType == OrderType.B2B_BATCH && user.organization == null;
  bool get complete => stops.every((s) => s.place != null);
  bool get canAddStop => orderType == OrderType.B2B_BATCH && stops.length < 4;
  bool get canRemoveStop => stops.length > 3;

  ClassQuote? get selected {
    for (final q in quote?.quotes ?? const <ClassQuote>[]) {
      if (q.carClass == carClass) return q;
    }
    return null;
  }

  void setOrderType(OrderType t) {
    if (t == orderType) return;
    orderType = t;
    stops = t == OrderType.SINGLE ? [stops.first, stops.last] : [stops.first, DraftStop(StopType.WAYPOINT_DROPOFF), stops.last];
    _requote();
  }

  void setPlace(int i, PickedAddress place) {
    stops[i].place = place;
    _requote();
  }

  void setWaypointType(int i, StopType t) {
    stops[i].type = t;
    _requote();
  }

  void addStop() {
    stops.insert(stops.length - 1, DraftStop(StopType.WAYPOINT_DROPOFF));
    _requote();
  }

  void removeStop(int i) {
    stops.removeAt(i);
    _requote();
  }

  void setWomenOnly(bool v) {
    womenOnly = v && user.womenOptionEligible;
    _requote();
  }

  void setCarClass(CarClass c) {
    _classPicked = true;
    carClass = c;
    _changed();
  }

  void setPayment(PaymentMethod m) {
    singlePayment = m;
    _changed();
  }

  void _changed() {
    if (!_disposed) notifyListeners();
  }

  void _requote() {
    quote = null;
    unawaited(refreshQuote());
  }

  /// Один запрос возвращает цены сразу для четырёх классов.
  Future<void> refreshQuote() async {
    final mine = ++_request;
    error = null;
    if (!complete || needsOrganization) {
      loading = false;
      return _changed();
    }
    final request = QuoteRequest(
      orderType: orderType,
      organizationId: user.organization?.id,
      womenOnly: womenOnly,
      stops: [for (final (i, s) in stops.indexed) QuoteStop(i, s.type, s.place!)],
    );
    if (!request.isValid) {
      loading = false;
      error = const ApiException(kind: FailureKind.server, status: 400, code: ErrorCode.OUTSIDE_SERVICE_AREA);
      return _changed();
    }
    loading = true;
    _changed();
    try {
      final q = await _app.pricing.quote(request);
      if (mine != _request) return;
      quote = q;
      if (selected == null && q.quotes.isNotEmpty) carClass = q.quotes.first.carClass;
      // Заказ класса без свободных машин сервер сразу закрывает как NO_DRIVER_FOUND. Предлагаем тот, где машины есть.
      if (!_classPicked && selected?.driversNearby == 0) {
        for (final c in q.quotes) {
          if (c.driversNearby == 0) continue;
          carClass = c.carClass;
          break;
        }
      }
    } catch (e) {
      if (mine != _request) return;
      quote = null;
      error = e;
    }
    loading = false;
    _changed();
  }

  Future<TripDto> confirm(String comment) async {
    try {
      final c = comment.trim();
      final trip = await _app.trips.create(quoteId: selected!.quoteId, paymentMethod: payment, comment: c.isEmpty ? null : c);
      _reset();
      return trip;
    } on ApiException catch (e) {
      if (e.code == ErrorCode.QUOTE_EXPIRED) unawaited(refreshQuote());
      rethrow;
    }
  }

  void _reset() {
    _request++;
    _classPicked = false;
    stops = [DraftStop(StopType.PICKUP), if (orderType == OrderType.B2B_BATCH) DraftStop(StopType.WAYPOINT_DROPOFF), DraftStop(StopType.DROPOFF)];
    quote = null;
    error = null;
    loading = false;
    _changed();
  }

  @override
  void dispose() {
    _disposed = true;
    super.dispose();
  }
}
