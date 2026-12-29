import 'package:flutter/foundation.dart';

import '../../core/models/enums.dart';
import '../../core/models/json.dart';
import '../../core/network/api_client.dart';
import '../../core/util/geo.dart';
import 'geo_models.dart';

/// Раздел 4: адреса, точки входа, плитки пробок.
class GeoApi {
  GeoApi(this._c);
  final ApiClient _c;

  /// false: у сервера нет живых данных о пробках, и он присылает прозрачные плитки.
  final ValueNotifier<bool> liveTraffic = ValueNotifier(true);

  Future<List<GeoPlace>> search(String q, {GeoPoint? near, int? limit}) async =>
      (await _c.get('/geo/search', query: {'q': q, 'lat': near?.lat.toString(), 'lng': near?.lng.toString(), 'limit': limit?.toString()}) as Json).list(
        'items',
        GeoPlace.fromJson,
      );

  Future<ReverseResult> reverse(GeoPoint p) async =>
      ReverseResult.fromJson(await _c.get('/geo/reverse', query: {'lat': '${p.lat}', 'lng': '${p.lng}'}) as Json);

  /// Радиус по умолчанию 500 м, максимум 2000 м.
  Future<List<EntryPoint>> nearby(GeoPoint p, {int radiusMeters = 500}) async =>
      (await _c.get('/entry-points/nearby', query: {'lat': '${p.lat}', 'lng': '${p.lng}', 'radiusMeters': '${radiusMeters.clamp(1, 2000)}'}) as Json).list(
        'items',
        EntryPoint.fromJson,
      );

  Future<Uint8List> trafficTile(int z, int x, int y) async {
    final (bytes, headers) = await _c.getBytes('/traffic/tiles/$z/$x/$y.png');
    liveTraffic.value = headers['x-traffic-source'] != TrafficSource.SYNTHETIC_FALLBACK.name;
    return bytes;
  }
}
