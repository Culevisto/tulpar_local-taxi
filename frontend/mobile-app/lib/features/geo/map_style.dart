import 'dart:ui';

import '../../core/theme/tokens.dart';

/// Подпись, которую требует лицензия карты. Убирать её нельзя.
const kMapAttribution = '© OpenFreeMap © OpenMapTiles © OpenStreetMap';
final kMapCopyrightUrl = Uri.parse('https://www.openstreetmap.org/copyright');

/// Стиль настоящей карты (формат MapLibre) в цветах макета. [source] адрес сервера карты, данные в схеме OpenMapTiles.
///
/// Киргизских названий отдельным полем в данных нет, поэтому для KY берём местное написание.
Map<String, Object> tulparMapStyle({required String source, required String lang}) {
  final name = lang == 'ky'
      ? ['get', 'name']
      : [
          'coalesce',
          ['get', 'name:en'],
          ['get', 'name:latin'],
          ['get', 'name'],
        ];

  Map<String, Object> layer(
    String id,
    String type,
    String data, {
    Object? filter,
    double? minzoom,
    double? maxzoom,
    Map<String, Object>? layout,
    required Map<String, Object> paint,
  }) => {
    'id': id,
    'type': type,
    'source': 'map',
    'source-layer': data,
    'filter': ?filter,
    'minzoom': ?minzoom,
    'maxzoom': ?maxzoom,
    'layout': ?layout,
    'paint': paint,
  };

  List<Object> isClass(List<String> classes) => [
    'match',
    ['get', 'class'],
    classes,
    true,
    false,
  ];
  List<Object> byZoom(Map<int, double> stops) => [
    'interpolate',
    ['exponential', 1.4],
    ['zoom'],
    for (final MapEntry(:key, :value) in stops.entries) ...[key, value],
  ];
  Map<String, Object> road(String id, List<String> classes, Color color, Map<int, double> width, {double? minzoom}) => layer(
    id,
    'line',
    'transportation',
    filter: isClass(classes),
    minzoom: minzoom,
    layout: const {'line-cap': 'round', 'line-join': 'round'},
    paint: {'line-color': _css(color), 'line-width': byZoom(width)},
  );
  Map<String, Object> label(
    String id,
    String data,
    List<String> classes,
    double size,
    Color color, {
    double? minzoom,
    double? maxzoom,
    bool along = false,
    bool bold = false,
  }) => layer(
    id,
    'symbol',
    data,
    filter: isClass(classes),
    minzoom: minzoom,
    maxzoom: maxzoom,
    layout: {
      'text-field': name,
      'text-font': [bold ? 'Noto Sans Bold' : 'Noto Sans Regular'],
      'text-size': size,
      if (along) ...{'symbol-placement': 'line', 'symbol-spacing': 320} else 'text-max-width': 8,
    },
    paint: {'text-color': _css(color), 'text-halo-color': _css(T.mapLand), 'text-halo-width': 1.4},
  );

  const main = ['motorway', 'trunk', 'primary'];
  const middle = ['secondary', 'tertiary'];
  return {
    'version': 8,
    'name': 'Tulpar',
    'glyphs': '$source/fonts/{fontstack}/{range}.pbf',
    'sources': {
      'map': {'type': 'vector', 'url': '$source/planet'},
    },
    'layers': [
      {
        'id': 'land',
        'type': 'background',
        'paint': {'background-color': _css(T.mapLand)},
      },
      layer('wood', 'fill', 'landcover', filter: isClass(['wood', 'grass']), paint: {'fill-color': _css(T.mapPark), 'fill-opacity': 0.6}),
      layer('park', 'fill', 'park', paint: {'fill-color': _css(T.mapPark)}),
      layer('water', 'fill', 'water', paint: {'fill-color': _css(T.mapWater)}),
      layer(
        'river',
        'line',
        'waterway',
        paint: {
          'line-color': _css(T.mapWater),
          'line-width': byZoom({10: 1, 16: 4}),
        },
      ),
      layer('building', 'fill', 'building', minzoom: 14, paint: {'fill-color': _css(T.mapBuilding)}),
      road('road-small', ['minor', 'service', 'track'], T.mapRoadMinor, {12: 0.6, 14: 2, 18: 14}, minzoom: 12),
      layer(
        'rail',
        'line',
        'transportation',
        filter: isClass(['rail']),
        minzoom: 11,
        paint: {
          'line-color': _css(T.border),
          'line-width': 1.2,
          'line-dasharray': [4, 3],
        },
      ),
      road('road-middle', middle, T.mapRoad, {10: 0.8, 13: 2.4, 18: 20}),
      road('road-main', main, T.mapRoadMain, {8: 0.8, 13: 3.6, 18: 26}),
      label('name-small', 'transportation_name', ['minor', 'service'], 10, T.mapLabel, minzoom: 15, along: true),
      label('name-main', 'transportation_name', [...main, ...middle], 11, T.muted, minzoom: 11, along: true),
      label('name-district', 'place', ['suburb', 'neighbourhood', 'quarter', 'village', 'hamlet'], 11, T.mapLabel, minzoom: 11),
      label('name-city', 'place', ['city', 'town'], 15, T.text, maxzoom: 11, bold: true),
    ],
  };
}

String _css(Color c) => '#${(c.toARGB32() & 0xFFFFFF).toRadixString(16).padLeft(6, '0')}';
