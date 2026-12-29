import 'dart:async';

import 'package:clock/clock.dart';
import 'package:flutter/foundation.dart';

import '../../app_services.dart';
import '../../core/l10n/strings.dart';
import '../../core/location/location_source.dart';
import '../../core/models/enums.dart';
import '../../core/models/json.dart';
import '../../core/network/api_exception.dart';
import '../../core/stomp/stomp_service.dart';
import '../trips/trip_controller.dart';
import 'driver_models.dart';

/// Смена водителя: профиль, онлайн, офферы, телеметрия.
class DriverController extends ChangeNotifier {
  DriverController(this._app, this._stomp, this._trips);
  final AppServices _app;
  final StompService _stomp;
  final TripController _trips;

  DriverProfile? profile;
  Object? loadError;
  final List<DispatchOffer> offers = [];

  /// Последняя точка GPS. Отдельно от остального, чтобы карта обновлялась сама.
  final ValueNotifier<Fix?> position = ValueNotifier(null);
  Object? locationError;

  /// Последнее известное направление: пока машина стоит, GPS его не знает.
  double heading = 0;

  /// Почему пропал последний оффер. Экран показывает это один раз.
  final ValueNotifier<String?> offerLost = ValueNotifier(null);

  static const _sendEvery = Duration(seconds: 3);
  StreamSubscription<Fix>? _gps;
  DateTime? _lastSent;
  Timer? _poll, _expiry, _gpsRetry;
  VoidCallback? _offOffers;
  int _polls = 0;
  final List<VoidCallback> _offs = [];
  bool _disposed = false;

  bool get _sharing => (profile?.online ?? false) && (profile?.canGoOnline ?? false);

  void start() {
    _offs.add(_stomp.onResync(refresh));
    unawaited(refresh());
    // О решении менеджера событий нет, поэтому спрашиваем сами: непроверенный водитель раз в 15 секунд, остальные раз в минуту.
    _poll = Timer.periodic(const Duration(seconds: 15), (_) {
      final p = profile;
      if (p == null || !p.canGoOnline && p.verification != DriverVerification.UNSUBMITTED || ++_polls % 4 == 0) unawaited(refresh());
    });
  }

  Future<void> refresh() async {
    try {
      final p = await _app.driver.me();
      if (_disposed) return;
      profile = p;
      loadError = null;
    } catch (e) {
      if (_disposed) return;
      loadError = e;
    }
    _changed();
  }

  /// Профиль пришёл прямо в ответе на анкету.
  void adopt(DriverProfile p) {
    profile = p;
    loadError = null;
    if (!p.online) offers.clear();
    _changed();
  }

  /// На очередь офферов сервер подписывает только проверенного водителя, а остальным на такую подписку закрывает всё
  /// соединение. Поэтому подписываемся после проверки, а не сразу.
  void _syncOffers() {
    final allowed = !_disposed && profile?.verification == DriverVerification.VERIFIED;
    if (allowed == (_offOffers != null)) return;
    if (allowed) {
      _offOffers = _stomp.subscribe('/user/queue/driver/offers', _onOffer);
    } else {
      _offOffers?.call();
      _offOffers = null;
      offers.clear();
    }
  }

  void _changed() {
    _syncOffers();
    _syncGps();
    if (!_disposed) notifyListeners();
  }

  // ---------------------------------------------------------------- онлайн

  Future<void> setOnline(bool online) async {
    Fix? fix;
    Object? noFix;
    if (online) {
      try {
        fix = await _app.location.current();
        if (!fix.point.inServiceArea) throw const ApiException(kind: FailureKind.server, status: 400, code: ErrorCode.OUTSIDE_SERVICE_AREA);
      } on LocationException catch (e) {
        // Координаты обязательны только при первом выходе. Был ли он, знает сервер, поэтому решает он.
        noFix = e;
      }
    }
    try {
      await _app.driver.setOnline(online, at: fix?.point);
    } on ApiException catch (e) {
      if (e.code == ErrorCode.VALIDATION_ERROR && noFix != null) throw noFix;
      if (e.code == ErrorCode.DRIVER_NOT_VERIFIED) unawaited(refresh());
      rethrow;
    }
    if (!online) offers.clear();
    await refresh();
  }

  // ---------------------------------------------------------------- телеметрия

  void _syncGps() {
    if (!_sharing || _disposed) {
      _gps?.cancel();
      _gps = null;
      return;
    }
    if (_gps != null) return;
    final lang = _app.language.value;
    _gps = _app.location
        .watch(title: translate('d.notifTitle', lang), text: translate('d.notifText', lang))
        .listen(
          _onFix,
          onError: (Object e) {
            locationError = e is LocationException ? e : const LocationException(LocationProblem.failed);
            // Тоннель или подземная парковка: GPS вернётся сам. Без разрешения не повторяем, иначе телефон будет спрашивать по кругу.
            if (e is! LocationException || e.problem != LocationProblem.denied) {
              _gps = null;
              _restartGps();
            }
            if (!_disposed) notifyListeners();
          },
          onDone: () {
            _gps = null;
            _restartGps();
          },
          cancelOnError: true,
        );
  }

  void _restartGps() {
    _gpsRetry?.cancel();
    if (!_disposed) _gpsRetry = Timer(const Duration(seconds: 5), _syncGps);
  }

  /// Пользователь включил GPS или вернулся в приложение.
  void retryGps() {
    if (locationError != null) {
      _gps?.cancel();
      _gps = null;
    }
    _syncGps();
  }

  void _onFix(Fix f) {
    if (_disposed) return;
    heading = f.heading ?? heading;
    position.value = f;
    if (locationError != null) {
      locationError = null;
      notifyListeners();
    }
    final now = clock.now();
    if (!f.acceptable || (_lastSent != null && now.difference(_lastSent!) < _sendEvery)) return;
    final sent = _stomp.send('/app/driver/telemetry', {
      'lat': f.point.lat,
      'lng': f.point.lng,
      'heading': f.heading,
      'speedKmh': f.speedKmh,
      'accuracyMeters': f.accuracyMeters,
      'recordedAt': f.time.toUtc().toIso8601String(),
    });
    if (sent) _lastSent = now;
  }

  // ---------------------------------------------------------------- офферы

  void _onOffer(Json e) {
    try {
      switch (e['eventType']) {
        case 'DISPATCH_OFFER':
          final o = DispatchOffer.fromJson(e);
          offers
            ..removeWhere((x) => x.offerId == o.offerId)
            ..add(o);
        case 'DISPATCH_OFFER_CANCELLED':
          final before = offers.length;
          offers.removeWhere((x) => x.offerId == e['offerId']);
          if (offers.length < before) offerLost.value = '${e['reason']}';
      }
    } on FormatException catch (err) {
      debugPrint('Offer is not by the contract: $err');
      return;
    }
    _dropExpired();
  }

  void _dropExpired() {
    _expiry?.cancel();
    final before = offers.length;
    offers.removeWhere((o) => _app.serverClock.secondsUntil(o.expiresAt) == 0);
    if (offers.length < before) offerLost.value = 'TIMEOUT';
    if (offers.isNotEmpty) _expiry = Timer(const Duration(milliseconds: 500), _dropExpired);
    if (!_disposed) notifyListeners();
  }

  Future<void> accept(DispatchOffer o) async {
    try {
      final trip = await _app.trips.acceptOffer(o.tripId, o.offerId);
      offers.clear();
      _trips.adopt(trip);
      notifyListeners();
    } on ApiException catch (e) {
      if (e.isDefinitive) {
        _remove(o);
        // Сервер отвечает так и тогда, когда водителя тем временем сняли с линии.
        if (e.code == ErrorCode.DRIVER_NOT_VERIFIED) unawaited(refresh());
      } else {
        // Ответ потерялся: возможно, поездка уже наша.
        unawaited(_trips.refresh());
      }
      rethrow;
    }
  }

  Future<void> decline(DispatchOffer o) async {
    _remove(o);
    await _app.trips.declineOffer(o.tripId, o.offerId);
  }

  void _remove(DispatchOffer o) {
    offers.removeWhere((x) => x.offerId == o.offerId);
    if (!_disposed) notifyListeners();
  }

  @override
  void dispose() {
    _disposed = true;
    _poll?.cancel();
    _expiry?.cancel();
    _gpsRetry?.cancel();
    _gps?.cancel();
    _offOffers?.call();
    offerLost.dispose();
    for (final off in _offs) {
      off();
    }
    position.dispose();
    super.dispose();
  }
}
