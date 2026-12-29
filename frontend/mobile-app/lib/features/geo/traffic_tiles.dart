import 'dart:async';
import 'dart:ui' as ui;

import 'package:flutter/foundation.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_map/flutter_map.dart';

import 'geo_api.dart';

/// Плитки пробок требуют заголовок Authorization, поэтому идут через ApiClient, а не обычной загрузкой картинок.
class TrafficTileProvider extends TileProvider {
  TrafficTileProvider(this.api, this.minute);
  final GeoApi api;

  /// Сервер разрешает хранить плитку 60 секунд, поэтому минута входит в ключ кэша.
  final int minute;

  @override
  ImageProvider getImage(TileCoordinates coordinates, TileLayer options) => _TrafficTile(api, coordinates.z, coordinates.x, coordinates.y, minute);
}

class _TrafficTile extends ImageProvider<_TrafficTile> {
  const _TrafficTile(this.api, this.z, this.x, this.y, this.minute);
  final GeoApi api;
  final int z, x, y, minute;

  @override
  Future<_TrafficTile> obtainKey(ImageConfiguration configuration) => SynchronousFuture(this);

  @override
  ImageStreamCompleter loadImage(_TrafficTile key, ImageDecoderCallback decode) => MultiFrameImageStreamCompleter(codec: _load(decode), scale: 1);

  Future<ui.Codec> _load(ImageDecoderCallback decode) async {
    try {
      return await decode(await ui.ImmutableBuffer.fromUint8List(await api.trafficTile(z, x, y)));
    } catch (_) {
      // Неудачную плитку не храним, чтобы следующая попытка пошла на сервер.
      scheduleMicrotask(() => PaintingBinding.instance.imageCache.evict(this));
      rethrow;
    }
  }

  @override
  bool operator ==(Object other) => other is _TrafficTile && other.z == z && other.x == x && other.y == y && other.minute == minute;
  @override
  int get hashCode => Object.hash(z, x, y, minute);
}
