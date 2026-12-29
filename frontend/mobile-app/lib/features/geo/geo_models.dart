import '../../core/models/json.dart';
import '../../core/util/geo.dart';

/// Точка входа. В трёх ответах сервера у неё разный набор полей, поэтому часть необязательна.
class EntryPoint {
  const EntryPoint({required this.id, required this.name, required this.point, this.barrierCode, this.address, this.driverInstructions, this.distanceMeters});
  final String id, name;
  final GeoPoint point;
  final String? barrierCode, address, driverInstructions;
  final int? distanceMeters;

  factory EntryPoint.fromJson(Json j) => EntryPoint(
    id: j.str('id'),
    name: j.str('name'),
    point: GeoPoint.fromJson(j),
    barrierCode: j.strOrNull('barrierCode'),
    address: j.strOrNull('address'),
    driverInstructions: j.strOrNull('driverInstructions'),
    distanceMeters: j.numOrNull('distanceMeters')?.round(),
  );
}

class GeoPlace {
  const GeoPlace(this.placeId, this.title, this.subtitle, this.point, this.entryPoints);
  final String placeId, title, subtitle;
  final GeoPoint point;
  final List<EntryPoint> entryPoints;

  factory GeoPlace.fromJson(Json j) =>
      GeoPlace(j.str('placeId'), j.str('title'), j.strOrNull('subtitle') ?? '', GeoPoint.fromJson(j), j.list('matchedEntryPoints', EntryPoint.fromJson));
}

class ReverseResult {
  const ReverseResult(this.formattedAddress, this.nearestEntryPoint);
  final String formattedAddress;
  final EntryPoint? nearestEntryPoint;

  /// Когда улица не нашлась, сервер присылает «Bishkek (42.85590, 74.58580)». Водителю понятнее ближайший въезд: «Asia Mall (~40 m)».
  String get readableAddress {
    final e = nearestEntryPoint;
    if (e == null || !RegExp(r'^Bishkek \([\d.]+, [\d.]+\)$').hasMatch(formattedAddress)) return formattedAddress;
    return e.distanceMeters == null ? e.name : '${e.name} (~${e.distanceMeters} m)';
  }

  factory ReverseResult.fromJson(Json j) {
    final e = j.objOrNull('nearestEntryPoint');
    return ReverseResult(j.str('formattedAddress'), e == null ? null : EntryPoint.fromJson(e));
  }
}

/// Адрес, который пассажир выбрал для одной точки маршрута.
class PickedAddress {
  const PickedAddress({required this.address, required this.point, this.entryPointId, this.barrierCode});
  final String address;
  final GeoPoint point;
  final String? entryPointId, barrierCode;

  factory PickedAddress.entry(EntryPoint e) => PickedAddress(address: e.name, point: e.point, entryPointId: e.id, barrierCode: e.barrierCode);
}
