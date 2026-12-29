import '../../core/models/enums.dart';
import '../../core/models/json.dart';
import '../../core/network/api_client.dart';
import '../../core/util/geo.dart';
import '../trips/trip_models.dart';

class ShareCreated {
  const ShareCreated(this.token, this.shareUrl, this.expiresAt);
  final String token, shareUrl;
  final DateTime expiresAt;
}

/// PublicTrackResponse: публичный просмотр поездки. Имя водителя и машина лежат на верхнем уровне.
class TrackDto {
  TrackDto(this.raw) : status = raw.enumOf('status', TripStatus.values);
  final Json raw;
  final TripStatus status;

  GeoPoint? get driverLocation {
    final l = status.isTerminal ? null : raw.objOrNull('driverLocation');
    return l == null ? null : GeoPoint.fromJson(l);
  }

  double get heading => raw.objOrNull('driverLocation')?.numOrNull('heading') ?? 0;
  late final List<GeoPoint> route = decodePolyline(raw.strOrNull('routePolyline')) ?? const [];

  /// До начала поездки сервер присылает длительность всей поездки, поэтому время подачи считаем сами.
  int? get etaSeconds {
    final car = driverLocation;
    return switch (status) {
      TripStatus.DRIVER_ASSIGNED || TripStatus.DRIVER_EN_ROUTE => car == null || route.isEmpty ? null : pickupEtaSeconds(car, route.first),
      TripStatus.IN_PROGRESS => raw.numOrNull('etaSeconds')?.round(),
      _ => null,
    };
  }

  double get progress => (raw.numOrNull('progressPercent') ?? 0).clamp(0, 100).toDouble();
  String? get driverName => raw.strOrNull('driverFirstName');
  String? get pickupAddress => raw.strOrNull('pickupAddress');
  String? get dropoffAddress => raw.strOrNull('dropoffAddress');
  TripVehicle? get vehicle {
    final v = raw.objOrNull('vehicle');
    return v == null ? null : TripVehicle(v);
  }

  TrackDto patched(Json p) => TrackDto({...raw, ...p});
}

class ShareApi {
  const ShareApi(this._c);
  final ApiClient _c;

  Future<ShareCreated> create(String tripId) async {
    final j = await _c.post('/trips/$tripId/share') as Json;
    return ShareCreated(j.str('token'), j.str('shareUrl'), j.time('expiresAt'));
  }

  Future<void> revoke(String tripId) => _c.delete('/trips/$tripId/share');

  /// Без авторизации.
  Future<TrackDto> track(String token) async => TrackDto(await _c.get('/trips/track/${Uri.encodeComponent(token)}', auth: false) as Json);
}

/// Принимает и всю ссылку https://tulpar.kg/track/..., и один токен.
String? shareTokenFrom(String input) {
  final s = input.trim();
  final m = RegExp(r'/track/([^/?#\s]+)').firstMatch(s);
  if (m != null) return Uri.decodeComponent(m[1]!);
  return RegExp(r'^[\w\-.~]{4,}$').hasMatch(s) ? s : null;
}
