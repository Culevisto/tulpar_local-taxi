import 'dart:math' as math;

import '../core/util/geo.dart';
import '../core/widgets/map_streets.dart';

double pathLength(List<GeoPoint> p) {
  var d = 0.0;
  for (var i = 1; i < p.length; i++) {
    d += p[i - 1].distanceTo(p[i]);
  }
  return d;
}

/// Ближайшая к [p] вершина улицы.
int _nearest(List<GeoPoint> line, GeoPoint p) {
  var best = 0;
  for (var i = 1; i < line.length; i++) {
    if (line[i].distanceTo(p) < line[best].distanceTo(p)) best = i;
  }
  return best;
}

/// Улица с частыми вершинами, чтобы перекрёстки находились точно.
List<GeoPoint> _dense(Street s) {
  final out = <GeoPoint>[];
  for (var i = 1; i < s.points.length; i++) {
    final (a, b) = s.points[i - 1];
    final (c, d) = s.points[i];
    final n = math.max(1, GeoPoint(a, b).distanceTo(GeoPoint(c, d)) ~/ 40);
    for (var k = 0; k < n; k++) {
      out.add(GeoPoint(a + (c - a) * k / n, b + (d - b) * k / n));
    }
  }
  return out..add(GeoPoint(s.points.last.$1, s.points.last.$2));
}

final _h = [for (final s in kStreetsH) _dense(s)], _v = [for (final s in kStreetsV) _dense(s)];

/// Перекрёстки: номер вершины на улице [h] и на улице [v]. null, если улицы не встречаются.
final _crossings = {
  for (final h in _h)
    for (final v in _v) (h, v): _crossing(h, v),
};

(int, int)? _crossing(List<GeoPoint> h, List<GeoPoint> v) {
  var best = (0, 0), distance = double.infinity;
  for (var i = 0; i < h.length; i++) {
    final j = _nearest(v, h[i]);
    final d = h[i].distanceTo(v[j]);
    if (d < distance) (best, distance) = ((i, j), d);
  }
  return distance < 80 ? best : null;
}

List<GeoPoint> _part(List<GeoPoint> line, int from, int to) => from <= to ? line.sublist(from, to + 1) : line.sublist(to, from + 1).reversed.toList();

/// Название ближайшего угла: горизонтальная и вертикальная улицы.
String nearestCorner(GeoPoint p, String lang) {
  Street closest(List<Street> all, List<List<GeoPoint>> lines) {
    double d(int i) => lines[i][_nearest(lines[i], p)].distanceTo(p);
    return all[Iterable<int>.generate(all.length).reduce((m, i) => d(i) < d(m) ? i : m)];
  }

  return '${closest(kStreetsH, _h).name(lang)} / ${closest(kStreetsV, _v).name(lang)}';
}

/// Путь по главным улицам с одним поворотом. Похоже на маршрут, но это не навигация.
List<GeoPoint> mockLeg(GeoPoint a, GeoPoint b) {
  if (a.distanceTo(b) < 400) return [a, b];
  var best = [a, b], cost = double.infinity;
  void consider(List<GeoPoint> first, int turnA, List<GeoPoint> second, int turnB) {
    final path = [a, ..._part(first, _nearest(first, a), turnA), ..._part(second, turnB, _nearest(second, b)), b];
    // Подъезд к улице напрямую через кварталы нежелателен, поэтому стоит дороже.
    final c = pathLength(path) + 3 * (a.distanceTo(path[1]) + b.distanceTo(path[path.length - 2]));
    if (c < cost) (best, cost) = (path, c);
  }

  for (final MapEntry(key: (h, v), value: cross) in _crossings.entries) {
    if (cross == null) continue;
    consider(h, cross.$1, v, cross.$2);
    consider(v, cross.$2, h, cross.$1);
  }
  return best;
}

List<GeoPoint> mockRoute(List<GeoPoint> stops) {
  final out = <GeoPoint>[];
  for (var i = 1; i < stops.length; i++) {
    for (final p in mockLeg(stops[i - 1], stops[i])) {
      if (out.isEmpty || out.last.distanceTo(p) > 1) out.add(p);
    }
  }
  return out;
}

/// Точка на пути и направление движения. [fraction] от 0 до 1.
(GeoPoint, int) pointAlong(List<GeoPoint> path, double fraction) {
  var left = pathLength(path) * fraction.clamp(0, 1);
  for (var i = 1; i < path.length; i++) {
    final a = path[i - 1], b = path[i], d = a.distanceTo(b);
    if (left <= d || i == path.length - 1) {
      final k = d == 0 ? 0.0 : math.min(1, left / d).toDouble();
      final heading = math.atan2((b.lng - a.lng) * math.cos(a.lat * math.pi / 180), b.lat - a.lat) * 180 / math.pi;
      return (GeoPoint(a.lat + (b.lat - a.lat) * k, a.lng + (b.lng - a.lng) * k), (heading + 360).round() % 360);
    }
    left -= d;
  }
  return (path.first, 0);
}

/// Какую долю пути составляет дорога до остановки [stop].
double fractionAt(List<GeoPoint> path, GeoPoint stop) {
  final total = pathLength(path);
  var walked = 0.0, best = 0.0, bestDistance = double.infinity;
  for (var i = 0; i < path.length; i++) {
    if (i > 0) walked += path[i - 1].distanceTo(path[i]);
    final d = path[i].distanceTo(stop);
    if (d < bestDistance) {
      bestDistance = d;
      best = walked;
    }
  }
  return total == 0 ? 0 : best / total;
}
