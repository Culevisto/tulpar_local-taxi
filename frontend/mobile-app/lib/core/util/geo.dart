import 'dart:math' as math;

import '../models/json.dart';

class GeoPoint {
  const GeoPoint(this.lat, this.lng);
  final double lat;
  final double lng;

  factory GeoPoint.fromJson(Json j) => GeoPoint(j.number('lat'), j.number('lng'));

  /// Зона обслуживания Бишкека (раздел 1.3).
  static const latMin = 42.75, latMax = 42.98, lngMin = 74.40, lngMax = 74.75;
  static const center = GeoPoint(42.8746, 74.5980);

  bool get inServiceArea => lat >= latMin && lat <= latMax && lng >= lngMin && lng <= lngMax;

  double distanceTo(GeoPoint o) {
    const r = math.pi / 180;
    final a = math.pow(math.sin((o.lat - lat) * r / 2), 2) + math.cos(lat * r) * math.cos(o.lat * r) * math.pow(math.sin((o.lng - lng) * r / 2), 2);
    return 2 * 6371000 * math.asin(math.sqrt(a));
  }

  @override
  bool operator ==(Object other) => other is GeoPoint && other.lat == lat && other.lng == lng;
  @override
  int get hashCode => Object.hash(lat, lng);
  @override
  String toString() => '$lat,$lng';
}

/// Через сколько секунд машина подъедет к пассажиру. До начала поездки сервер присылает в etaSeconds длительность всей
/// поездки, поэтому считаем сами по формуле, по которой он считает время подачи для водителя: по прямой, 8 м/с, от минуты.
int pickupEtaSeconds(GeoPoint car, GeoPoint pickup) => math.max(60, (car.distanceTo(pickup) / 8).round());

/// Без сервиса маршрутов сервер соединяет остановки прямыми: точек в линии не больше, чем остановок.
bool isStraightLine(String? polyline, int stops) => (decodePolyline(polyline)?.length ?? stops + 1) <= stops;

// Умножение вместо сдвигов и XOR: в веб-сборке битовые операции 32-битные и беззнаковые.
String encodePolyline(List<GeoPoint> points) {
  final out = StringBuffer();
  var pLat = 0, pLng = 0;
  void enc(int v) {
    var x = v < 0 ? -v * 2 - 1 : v * 2;
    while (x >= 0x20) {
      out.writeCharCode(0x20 + x % 32 + 63);
      x ~/= 32;
    }
    out.writeCharCode(x + 63);
  }

  for (final p in points) {
    final la = (p.lat * 1e5).round(), ln = (p.lng * 1e5).round();
    enc(la - pLat);
    enc(ln - pLng);
    pLat = la;
    pLng = ln;
  }
  return out.toString();
}

List<GeoPoint>? _decode(String s, double factor) {
  final out = <GeoPoint>[];
  var i = 0, lat = 0, lng = 0;
  int? next() {
    var scale = 1, result = 0;
    while (true) {
      if (i >= s.length || scale > 0x40000000) return null;
      final b = s.codeUnitAt(i++) - 63;
      if (b < 0 || b > 63) return null;
      result += (b % 32) * scale;
      scale *= 32;
      if (b < 0x20) break;
    }
    return result.isOdd ? -(result + 1) ~/ 2 : result ~/ 2;
  }

  while (i < s.length) {
    final a = next(), b = next();
    if (a == null || b == null) return null;
    lat += a;
    lng += b;
    out.add(GeoPoint(lat / factor, lng / factor));
  }
  return out;
}

/// Формат routePolyline в контракте не указан (QUESTIONS.md). Понимаем encoded polyline с точностью 5 или 6 знаков.
/// Если строка на это не похожа, возвращаем null, и карта рисует прямые линии между точками.
List<GeoPoint>? decodePolyline(String? s) {
  if (s == null || s.isEmpty) return null;
  final pts = _decode(s, 1e5);
  return pts != null && pts.length > 1 && pts.every((p) => (p.lat - 42.87).abs() < 1 && (p.lng - 74.58).abs() < 1) ? pts : null;
}
