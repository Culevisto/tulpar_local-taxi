import 'package:clock/clock.dart';
import 'package:flutter/foundation.dart';
import 'package:geolocator/geolocator.dart';

import '../util/geo.dart';

class Fix {
  const Fix(this.point, {this.heading, this.speedKmh, this.accuracyMeters, required this.time});
  final GeoPoint point;

  /// null: телефон этого не знает. Сервер тогда оставляет прошлое значение.
  final double? heading, speedKmh, accuracyMeters;
  final DateTime time;

  /// Сервер молча выбрасывает точку, если она неточнее 100 метров или вне Бишкека. Такие не отправляем.
  bool get acceptable => point.inServiceArea && (accuracyMeters ?? 0) <= 100;
}

enum LocationProblem { disabled, denied, failed }

class LocationException implements Exception {
  const LocationException(this.problem);
  final LocationProblem problem;
}

abstract interface class LocationSource {
  Future<Fix> current();

  /// Точки для телеметрии водителя, примерно раз в 3–5 секунд.
  Stream<Fix> watch({required String title, required String text});
}

class DeviceLocationSource implements LocationSource {
  const DeviceLocationSource();

  Fix _fix(Position p) {
    final speed = p.speed.isFinite && p.speed >= 0 ? p.speed * 3.6 : null;
    return Fix(
      GeoPoint(p.latitude, p.longitude),
      // У стоящей машины направление от GPS случайное, и значок на карте крутился бы на месте.
      heading: p.heading.isFinite && p.heading >= 0 && (speed ?? 0) >= 4 ? p.heading % 360 : null,
      // Скачок GPS выглядит как скорость самолёта, сервер из-за неё выбросил бы всю точку.
      speedKmh: speed != null && speed <= 160 ? speed : null,
      accuracyMeters: p.accuracy.isFinite && p.accuracy > 0 ? p.accuracy : null,
      time: p.timestamp.toUtc(),
    );
  }

  Future<void> _ensureAllowed() async {
    if (!await Geolocator.isLocationServiceEnabled()) throw const LocationException(LocationProblem.disabled);
    var p = await Geolocator.checkPermission();
    if (p == LocationPermission.denied) p = await Geolocator.requestPermission();
    if (p == LocationPermission.denied || p == LocationPermission.deniedForever) throw const LocationException(LocationProblem.denied);
  }

  @override
  Future<Fix> current() async {
    await _ensureAllowed();
    try {
      return _fix(await Geolocator.getCurrentPosition(locationSettings: const LocationSettings(timeLimit: Duration(seconds: 15))));
    } catch (_) {
      throw const LocationException(LocationProblem.failed);
    }
  }

  @override
  Stream<Fix> watch({required String title, required String text}) async* {
    await _ensureAllowed();
    final settings = switch (defaultTargetPlatform) {
      // Постоянное уведомление нужно Android, чтобы координаты шли и при свёрнутом приложении.
      TargetPlatform.android when !kIsWeb => AndroidSettings(
        intervalDuration: const Duration(seconds: 4),
        foregroundNotificationConfig: ForegroundNotificationConfig(notificationTitle: title, notificationText: text, setOngoing: true),
      ),
      TargetPlatform.iOS when !kIsWeb => AppleSettings(
        activityType: ActivityType.automotiveNavigation,
        allowBackgroundLocationUpdates: true,
        showBackgroundLocationIndicator: true,
      ),
      _ => const LocationSettings(),
    };
    yield* Geolocator.getPositionStream(locationSettings: settings).map(_fix);
  }
}

DateTime nowUtc() => clock.now().toUtc();
