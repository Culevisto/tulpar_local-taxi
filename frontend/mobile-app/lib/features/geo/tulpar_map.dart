import 'dart:async';
import 'dart:convert';

import 'package:clock/clock.dart';
import 'package:flutter_map/flutter_map.dart';
import 'package:flutter_mapigrade/flutter_mapigrade.dart';
import 'package:latlong2/latlong.dart' show LatLng;
import 'package:material_ui/material_ui.dart';
import 'package:url_launcher/url_launcher.dart';

import '../../app_services.dart';
import '../../core/config/app_config.dart';
import '../../core/theme/tokens.dart';
import '../../core/util/geo.dart';
import '../../core/widgets/kit.dart';
import '../../core/widgets/map_streets.dart';
import 'map_style.dart';
import 'traffic_tiles.dart';

LatLng _ll(GeoPoint p) => LatLng(p.lat, p.lng);

class MapPin {
  const MapPin(this.point, {this.color = T.accent, this.label, this.active = false, this.onTap});
  final GeoPoint point;
  final Color color;
  final String? label;
  final bool active;
  final VoidCallback? onTap;
}

/// Карта в стиле макета: схема главных улиц, маршрут, точки входа и машина.
/// Основа карты приходит с сервера TULPAR_MAP_URL. Без него остаётся встроенная схема улиц.
class TulparMap extends StatefulWidget {
  const TulparMap({
    super.key,
    this.route = const [],
    this.pins = const [],
    this.car,
    this.carHeading = 0,
    this.carColor = T.brand,
    this.followCar = false,
    this.fitCar = false,
    this.trafficButton = true,
    this.traffic = true,
    this.onMoved,
    this.initialCenter = GeoPoint.center,
    this.padding = const EdgeInsets.fromLTRB(56, 96, 56, 40),
  });
  final List<GeoPoint> route;
  final List<MapPin> pins;
  final GeoPoint? car;
  final double carHeading;
  final Color carColor;
  final bool followCar, trafficButton;

  /// Показать машину вместе с маршрутом: пока водитель едет к пассажиру, она может быть далеко от линии поездки.
  final bool fitCar;

  /// false: слоя пробок нет совсем (до входа и в публичном трекинге нет токена, сервер плитки не отдаст).
  final bool traffic;

  /// Центр карты после того, как её подвинули (выбор точки).
  final ValueChanged<GeoPoint>? onMoved;
  final GeoPoint initialCenter;
  final EdgeInsets padding;

  @override
  State<TulparMap> createState() => _TulparMapState();
}

class _TulparMapState extends State<TulparMap> {
  final _controller = MapController();
  static bool _traffic = true;
  final _base = MapigradeController();
  bool _ready = false, _trafficFailed = false, _mapFailed = false, _mapSlow = false;
  int _attempt = 0;
  Timer? _grace;
  Timer? _minute;

  @override
  void initState() {
    super.initState();
    _minute = Timer.periodic(const Duration(minutes: 1), (_) {
      setState(() {
        _trafficFailed = _mapFailed = false;
        // Карта так и не ответила: пробуем с новым подключением.
        if (_base.attribution.value.isEmpty) _attempt++;
      });
    });
    // Без интернета движок карты ошибку не присылает, поэтому ждём ответа не дольше четырёх секунд.
    _grace = Timer(const Duration(seconds: 4), () => setState(() => _mapSlow = true));
  }

  @override
  void didUpdateWidget(TulparMap old) {
    super.didUpdateWidget(old);
    final before = old.route, now = widget.route;
    final changed =
        before.length != now.length ||
        (now.isNotEmpty && (before.first != now.first || before.last != now.last)) ||
        widget.fitCar && old.car == null && widget.car != null ||
        old.fitCar != widget.fitCar;
    if (changed) WidgetsBinding.instance.addPostFrameCallback((_) => _fit());
    if (widget.followCar && widget.car != null && widget.car != old.car && _ready) _controller.move(_ll(widget.car!), _controller.camera.zoom);
  }

  /// Неудача одной плитки карту не выключает, движок запросит её сам.
  void _onMapError(MapigradeException e) {
    debugPrint('Map: ${e.message}');
    if (e is MapigradeLoadException) return;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) setState(() => _mapFailed = true);
    });
  }

  void _fit() {
    if (!mounted || !_ready || widget.onMoved != null) return;
    final points = [for (final p in widget.route) _ll(p), if (widget.fitCar && widget.car != null) _ll(widget.car!)];
    if (points.length < 2) return;
    // На низкой карте большие поля оставили бы маршруту пару миллиметров.
    final k = (_controller.camera.nonRotatedSize.height / 300).clamp(0.4, 1.0);
    _controller.fitCamera(CameraFit.coordinates(coordinates: points, padding: widget.padding * k, maxZoom: 16));
  }

  @override
  void dispose() {
    _minute?.cancel();
    _grace?.cancel();
    _controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final config = context.app.config;
    final lang = context.lang;
    // Браузерный просмотр из файла, Android 9 и старше, тесты и обрыв связи показывают схему.
    final real = config.mapUrl.isNotEmpty && MapigradeLayer.isSupported && !_mapFailed;
    final overlays = [
      if (_traffic && widget.traffic)
        TileLayer(
          key: ValueKey(clock.now().millisecondsSinceEpoch ~/ 60000),
          tileProvider: TrafficTileProvider(context.app.geo, clock.now().millisecondsSinceEpoch ~/ 60000),
          minNativeZoom: 10,
          maxNativeZoom: 18,
          errorTileCallback: (_, _, _) => WidgetsBinding.instance.addPostFrameCallback((_) {
            if (mounted && !_trafficFailed) setState(() => _trafficFailed = true);
          }),
        ),
      if (widget.route.length > 1)
        PolylineLayer(
          polylines: [
            Polyline(
              points: [for (final p in widget.route) _ll(p)],
              color: T.brand,
              strokeWidth: 4,
              pattern: StrokePattern.dashed(segments: const [10, 7]),
            ),
          ],
        ),
      MarkerLayer(
        markers: [
          for (final p in widget.pins) Marker(point: _ll(p.point), width: 44, height: 44, child: _Pin(p)),
          for (final p in widget.pins)
            if (p.active && p.label != null) Marker(point: _ll(p.point), width: 210, height: 26, alignment: const Alignment(0, -2.4), child: _PinLabel(p)),
        ],
      ),
      if (widget.car != null)
        TweenAnimationBuilder<LatLng>(
          tween: _LatLngTween(end: _ll(widget.car!)),
          duration: MediaQuery.disableAnimationsOf(context) ? Duration.zero : const Duration(milliseconds: 1500),
          builder: (_, point, _) => MarkerLayer(
            markers: [Marker(point: point, width: 34, height: 34, child: _Car(widget.carHeading, widget.carColor))],
          ),
        ),
    ];
    return Semantics(
      label: context.t('c.map'),
      container: true,
      explicitChildNodes: true,
      child: Stack(
        fit: StackFit.expand,
        children: [
          // Движку карты нужен размер в целых точках, а доля экрана бывает дробной.
          ColoredBox(
            color: T.mapLand,
            child: LayoutBuilder(
              builder: (context, box) => Align(
                alignment: Alignment.topLeft,
                child: SizedBox(
                  width: box.maxWidth.floorToDouble(),
                  height: box.maxHeight.floorToDouble(),
                  child: FlutterMap(
                    mapController: _controller,
                    options: MapOptions(
                      initialCenter: _ll(widget.initialCenter),
                      initialZoom: 12.6,
                      minZoom: 10,
                      maxZoom: 18,
                      backgroundColor: T.mapLand,
                      interactionOptions: const InteractionOptions(flags: InteractiveFlag.all & ~InteractiveFlag.rotate),
                      onMapReady: () {
                        _ready = true;
                        _fit();
                      },
                      onPositionChanged: (camera, _) => widget.onMoved?.call(GeoPoint(camera.center.latitude, camera.center.longitude)),
                    ),
                    children: [
                      if (real)
                        MapigradeLayer(
                          key: ValueKey(_attempt),
                          style: StyleSource.json(jsonEncode(tulparMapStyle(source: config.mapUrl, lang: lang))),
                          controller: _base,
                          defaultUserAgent: 'TulparMobile/${AppConfig.appVersion}',
                          onError: _onMapError,
                          children: [
                            // Подпись источника приходит вместе с картой. Пока её нет, под маршрутом лежит схема улиц.
                            if (_mapSlow)
                              ValueListenableBuilder(
                                valueListenable: _base.attribution,
                                builder: (_, loaded, _) => loaded.isEmpty ? Stack(children: _schematic(lang)) : const SizedBox.shrink(),
                              ),
                            ...overlays,
                          ],
                        )
                      else ...[
                        ..._schematic(lang),
                        ...overlays,
                      ],
                      const _Attribution(),
                    ],
                  ),
                ),
              ),
            ),
          ),
          if (widget.trafficButton && widget.traffic)
            Positioned(
              top: 12,
              right: 12,
              child: ValueListenableBuilder(
                valueListenable: context.app.geo.liveTraffic,
                builder: (context, live, _) => Pill(
                  context.t(!_traffic ? 'c.traffic' : (_trafficFailed ? 'c.trafficFailed' : (live ? 'c.traffic' : 'c.trafficNone'))),
                  dot: !_traffic ? T.muted : (_trafficFailed ? T.danger : (live ? T.success : T.warning)),
                  onTap: () => setState(() {
                    _traffic = !_traffic;
                    _trafficFailed = false;
                  }),
                ),
              ),
            ),
        ],
      ),
    );
  }

  List<Widget> _schematic(String lang) {
    Polyline road(LatLng a, LatLng b, Color color, double meters) => Polyline(points: [a, b], color: color, strokeWidth: meters, useStrokeWidthInMeter: true);
    return [
      PolylineLayer(
        polylines: [
          // Мелкая сетка кварталов: это фон, а не конкретные улицы.
          for (var lat = GeoPoint.latMin; lat < GeoPoint.latMax; lat += 0.0045)
            road(LatLng(lat, GeoPoint.lngMin), LatLng(lat, GeoPoint.lngMax), T.mapRoadMinor, 45),
          for (var lng = GeoPoint.lngMin; lng < GeoPoint.lngMax; lng += 0.0075)
            road(LatLng(GeoPoint.latMin, lng), LatLng(GeoPoint.latMax, lng), T.mapRoadMinor, 45),
        ],
      ),
      PolygonLayer(
        polygons: [
          for (final (s, w, n, e) in kParks) Polygon(points: [LatLng(s, w), LatLng(n, w), LatLng(n, e), LatLng(s, e)], color: T.mapPark),
        ],
      ),
      PolylineLayer(
        polylines: [
          for (final s in [...kStreetsH, ...kStreetsV])
            Polyline(
              points: [for (final (lat, lng) in s.points) LatLng(lat, lng)],
              color: s.major ? T.mapRoadMain : T.mapRoad,
              strokeWidth: s.major ? 60 : 40,
              useStrokeWidthInMeter: true,
            ),
        ],
      ),
      MarkerLayer(
        markers: [
          for (final s in kStreetsH.where((s) => s.major))
            for (final k in const [0.35, 0.75]) _label(s, k, lang),
          for (final s in kStreetsV.where((s) => s.major)) _label(s, 0.55, lang),
        ],
      ),
    ];
  }

  /// Подпись улицы на доле [k] её длины.
  Marker _label(Street s, double k, String lang) => Marker(
    point: LatLng(s.points[(s.points.length * k).floor()].$1, s.points[(s.points.length * k).floor()].$2),
    width: 130,
    height: 14,
    alignment: const Alignment(0, -2.2),
    child: IgnorePointer(
      child: ExcludeSemantics(
        child: Text(
          s.name(lang),
          textAlign: TextAlign.center,
          maxLines: 1,
          style: T.s(9, w: FontWeight.w700, color: T.mapLabel),
        ),
      ),
    ),
  );
}

class _Attribution extends StatelessWidget {
  const _Attribution();
  @override
  Widget build(BuildContext context) => Align(
    alignment: Alignment.bottomRight,
    child: GestureDetector(
      onTap: () => launchUrl(kMapCopyrightUrl, mode: LaunchMode.externalApplication),
      child: Container(
        color: T.canvas.withValues(alpha: 0.75),
        padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 3),
        child: Text(kMapAttribution, style: T.s(9, color: T.muted)),
      ),
    ),
  );
}

class _LatLngTween extends Tween<LatLng> {
  _LatLngTween({super.end});
  @override
  LatLng lerp(double t) => LatLng(begin!.latitude + (end!.latitude - begin!.latitude) * t, begin!.longitude + (end!.longitude - begin!.longitude) * t);
}

class _Pin extends StatelessWidget {
  const _Pin(this.pin);
  final MapPin pin;
  @override
  Widget build(BuildContext context) => Semantics(
    button: pin.onTap != null,
    label: pin.label,
    child: GestureDetector(
      behavior: HitTestBehavior.opaque,
      onTap: pin.onTap,
      child: Center(
        child: Container(
          width: pin.active ? 18 : 14,
          height: pin.active ? 18 : 14,
          decoration: BoxDecoration(
            color: pin.color,
            shape: BoxShape.circle,
            border: Border.all(color: Colors.white, width: 2),
            boxShadow: [if (pin.active) BoxShadow(color: pin.color.withValues(alpha: 0.45), spreadRadius: 6)],
          ),
        ),
      ),
    ),
  );
}

class _PinLabel extends StatelessWidget {
  const _PinLabel(this.pin);
  final MapPin pin;
  @override
  Widget build(BuildContext context) => IgnorePointer(
    child: ExcludeSemantics(
      child: Center(
        child: Container(
          padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 4),
          decoration: ShapeDecoration(
            color: T.surface,
            shape: StadiumBorder(side: BorderSide(color: pin.color)),
          ),
          child: Text(
            pin.label!,
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
            style: T.s(10, w: FontWeight.w600),
          ),
        ),
      ),
    ),
  );
}

class _Car extends StatelessWidget {
  const _Car(this.heading, this.color);
  final double heading;
  final Color color;
  @override
  Widget build(BuildContext context) => Container(
    alignment: Alignment.center,
    decoration: BoxDecoration(color: color.withValues(alpha: 0.25), shape: BoxShape.circle),
    child: Container(
      width: 23,
      height: 23,
      decoration: BoxDecoration(
        color: color,
        shape: BoxShape.circle,
        border: Border.all(color: Colors.white, width: 2),
      ),
      child: Transform.rotate(
        angle: heading * 3.14159265 / 180,
        child: const CustomPaint(painter: _ArrowPainter()),
      ),
    ),
  );
}

class _ArrowPainter extends CustomPainter {
  const _ArrowPainter();
  @override
  void paint(Canvas canvas, Size size) {
    final c = size.center(Offset.zero);
    canvas.drawPath(
      Path()
        ..moveTo(c.dx, c.dy - 6)
        ..lineTo(c.dx + 4.5, c.dy + 4.5)
        ..lineTo(c.dx, c.dy + 2)
        ..lineTo(c.dx - 4.5, c.dy + 4.5)
        ..close(),
      Paint()..color = Colors.white,
    );
  }

  @override
  bool shouldRepaint(_ArrowPainter old) => false;
}
