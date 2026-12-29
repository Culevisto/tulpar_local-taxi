import 'dart:async';

import 'package:lucide_icons_flutter/lucide_icons.dart';
import 'package:material_ui/material_ui.dart';

import '../../app_services.dart';
import '../../core/network/api_exception.dart';
import '../../core/theme/tokens.dart';
import '../../core/util/format.dart';
import '../../core/util/geo.dart';
import '../../core/widgets/kit.dart';
import 'geo_models.dart';
import 'tulpar_map.dart';

const outsideArea = ApiException(kind: FailureKind.server, status: 400, code: ErrorCode.OUTSIDE_SERVICE_AREA);

/// Экран выбора адреса: поиск, моё место или точка на карте.
class AddressPicker extends StatefulWidget {
  const AddressPicker({super.key, required this.title, this.near});
  final String title;
  final GeoPoint? near;

  static Future<PickedAddress?> open(BuildContext context, {required String title, GeoPoint? near}) => Navigator.of(context).push(
    MaterialPageRoute(
      builder: (_) => AddressPicker(title: title, near: near),
    ),
  );

  @override
  State<AddressPicker> createState() => _AddressPickerState();
}

class _AddressPickerState extends State<AddressPicker> {
  Timer? _debounce;
  String _query = '';
  int _request = 0;
  bool _busy = false;
  Object? _error;
  List<GeoPlace>? _found;

  @override
  void dispose() {
    _debounce?.cancel();
    super.dispose();
  }

  void _onChanged(String text) {
    _debounce?.cancel();
    _request++;
    setState(() {
      _query = text.trim();
      _error = null;
      _busy = _query.length >= 2;
      if (_query.length < 2) _found = null;
    });
    if (_query.length >= 2) _debounce = Timer(const Duration(milliseconds: 350), _search);
  }

  Future<void> _search() async {
    final mine = ++_request;
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      final geo = context.app.geo, q = _query;
      var r = await geo.search(q, near: widget.near);
      if (r.isEmpty) {
        // Сервер спрашивает карту не чаще раза в секунду и на лишний запрос отвечает «ничего». Перепроверяем один раз.
        await Future<void>.delayed(const Duration(milliseconds: 1100));
        if (!mounted || mine != _request) return;
        r = await geo.search(q, near: widget.near);
      }
      if (mounted && mine == _request) {
        setState(() {
          _found = r;
          _busy = false;
        });
      }
    } catch (e) {
      if (mounted && mine == _request) {
        setState(() {
          _error = e;
          _busy = false;
          _found = null;
        });
      }
    }
  }

  void _pick(PickedAddress a) {
    if (!a.point.inServiceArea) {
      toast(context, errorText(context, outsideArea), danger: true);
      return;
    }
    Navigator.of(context).pop(a);
  }

  Future<void> _pickPoint(GeoPoint? start) async {
    final a = await Navigator.of(context).push<PickedAddress>(
      MaterialPageRoute(
        builder: (_) => _MapPicker(title: widget.title, start: start ?? widget.near),
      ),
    );
    if (a != null && mounted) _pick(a);
  }

  @override
  Widget build(BuildContext context) {
    final found = _found;
    return Scaffold(
      appBar: AppBar(title: Text(widget.title)),
      body: SafeArea(
        child: ListView(
          padding: const EdgeInsets.fromLTRB(16, 4, 16, 24),
          children: [
            TextField(
              autofocus: true,
              onChanged: _onChanged,
              textInputAction: TextInputAction.search,
              style: T.s(15),
              decoration: InputDecoration(
                hintText: context.t('g.search'),
                prefixIcon: const Icon(LucideIcons.search, size: 18, color: T.brand),
              ),
            ),
            const SizedBox(height: 12),
            Row(
              children: [
                Expanded(
                  child: TButton(
                    context.t('g.my'),
                    icon: LucideIcons.locateFixed,
                    kind: ButtonKind.outline,
                    fontSize: 12.5,
                    onPressed: () => guard(context, () async {
                      final fix = await context.app.location.current();
                      if (!fix.point.inServiceArea) throw outsideArea;
                      if (context.mounted) unawaited(_pickPoint(fix.point));
                    }),
                  ),
                ),
                const SizedBox(width: 8),
                Expanded(
                  child: TButton(
                    context.t('g.onMap'),
                    icon: LucideIcons.map,
                    kind: ButtonKind.outline,
                    fontSize: 12.5,
                    onPressed: () => unawaited(_pickPoint(null)),
                  ),
                ),
              ],
            ),
            const SizedBox(height: 16),
            if (_query.length < 2)
              Text(context.t('g.min'), style: T.s(13, color: T.muted))
            else if (_error != null)
              LoadFailed(_error!, _search)
            else if (_busy)
              const Padding(padding: EdgeInsets.all(24), child: Loading())
            else if (found != null && found.isEmpty)
              Text(context.t('g.empty'), style: T.s(13, color: T.muted, height: 1.4))
            else
              for (final p in found ?? const <GeoPlace>[]) ...[
                // Если место и есть въезд из базы Tulpar, показываем его одной строкой, вместе с кодом шлагбаума.
                if (!p.entryPoints.any((e) => e.name == p.title))
                  _Row(
                    icon: LucideIcons.mapPin,
                    title: p.title,
                    subtitle: p.subtitle,
                    onTap: () => _pick(PickedAddress(address: p.title, point: p.point)),
                  ),
                for (final e in p.entryPoints)
                  Padding(
                    padding: EdgeInsets.only(left: e.name == p.title ? 0 : 28),
                    child: _Row(
                      icon: LucideIcons.navigation,
                      color: T.accent,
                      title: e.name,
                      subtitle: e.name == p.title ? p.subtitle : null,
                      code: e.barrierCode,
                      onTap: () => _pick(PickedAddress.entry(e)),
                    ),
                  ),
              ],
          ],
        ),
      ),
    );
  }
}

class _Row extends StatelessWidget {
  const _Row({required this.icon, required this.title, this.subtitle, this.code, this.color = T.brand, required this.onTap});
  final IconData icon;
  final String title;
  final String? subtitle, code;
  final Color color;
  final VoidCallback onTap;
  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.only(bottom: 8),
    child: TCard(
      onTap: onTap,
      child: Row(
        children: [
          Icon(icon, size: 18, color: color),
          const SizedBox(width: 10),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(title, style: T.s(14, w: FontWeight.w600)),
                if (subtitle?.isNotEmpty ?? false) Text(subtitle!, style: T.s(12, color: T.muted)),
              ],
            ),
          ),
          if (code != null) Text(code!, style: T.mono(12, color: T.accent)),
        ],
      ),
    ),
  );
}

/// Точка по центру карты: пользователь двигает карту под булавкой.
class _MapPicker extends StatefulWidget {
  const _MapPicker({required this.title, this.start});
  final String title;
  final GeoPoint? start;
  @override
  State<_MapPicker> createState() => _MapPickerState();
}

class _MapPickerState extends State<_MapPicker> {
  late GeoPoint _center = widget.start ?? GeoPoint.center;
  ReverseResult? _address;
  Object? _error;
  Timer? _debounce;
  int _request = 0;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) => _lookup());
  }

  @override
  void dispose() {
    _debounce?.cancel();
    super.dispose();
  }

  void _moved(GeoPoint p) {
    if (p == _center) return;
    _center = p;
    _request++;
    _debounce?.cancel();
    _debounce = Timer(const Duration(milliseconds: 500), _lookup);
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted && (_address != null || _error != null)) setState(() => _address = _error = null);
    });
  }

  Future<void> _lookup() async {
    if (!mounted) return;
    final mine = ++_request, p = _center;
    if (!p.inServiceArea) return setState(() => _error = outsideArea);
    try {
      final r = await context.app.geo.reverse(p);
      if (mounted && mine == _request) {
        setState(() {
          _address = r;
          _error = null;
        });
      }
    } catch (e) {
      if (mounted && mine == _request) setState(() => _error = e);
    }
  }

  @override
  Widget build(BuildContext context) {
    final a = _address, gate = a?.nearestEntryPoint;
    return Scaffold(
      appBar: AppBar(title: Text(widget.title)),
      body: Column(
        children: [
          Expanded(
            child: Stack(
              children: [
                TulparMap(initialCenter: _center, onMoved: _moved),
                const IgnorePointer(
                  child: Center(
                    child: Padding(
                      padding: EdgeInsets.only(bottom: 36),
                      child: Icon(LucideIcons.mapPin, size: 38, color: T.brand),
                    ),
                  ),
                ),
              ],
            ),
          ),
          Container(
            color: T.surface,
            child: SafeArea(
              top: false,
              child: Padding(
                padding: const EdgeInsets.all(16),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    if (_error != null)
                      Notice(errorText(context, _error!))
                    else
                      Text(a?.readableAddress ?? context.t('g.mapHint'), style: T.s(15, w: FontWeight.w600, height: 1.3)),
                    if (gate != null) ...[
                      const SizedBox(height: 12),
                      Text(
                        '${context.t('g.nearGate')}${gate.distanceMeters == null ? '' : ' · ${formatDistance(gate.distanceMeters!, context.t('c.m'), context.t('c.km'))}'}',
                        style: T.s(12, color: T.muted),
                      ),
                      const SizedBox(height: 6),
                      _Row(
                        icon: LucideIcons.navigation,
                        color: T.accent,
                        title: gate.name,
                        code: gate.barrierCode,
                        onTap: () => Navigator.of(context).pop(PickedAddress.entry(gate)),
                      ),
                    ],
                    const SizedBox(height: 12),
                    TButton(
                      context.t('g.use'),
                      onPressed: a == null || _error != null
                          ? null
                          : () => Navigator.of(context).pop(PickedAddress(address: a.readableAddress, point: _center)),
                    ),
                  ],
                ),
              ),
            ),
          ),
        ],
      ),
    );
  }
}
