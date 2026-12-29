import 'dart:async';

import 'package:clock/clock.dart';
import 'package:lucide_icons_flutter/lucide_icons.dart';
import 'package:material_ui/material_ui.dart';

import '../../app_services.dart';
import '../../core/models/enums.dart';
import '../../core/models/json.dart';
import '../../core/network/api_exception.dart';
import '../../core/stomp/stomp_service.dart';
import '../../core/theme/tokens.dart';
import '../../core/util/format.dart';
import '../../core/widgets/kit.dart';
import '../geo/tulpar_map.dart';
import '../trips/trip_sheets.dart';
import 'share_api.dart';

/// Просит вставить ссылку и открывает просмотр чужой поездки.
Future<void> openTrackDialog(BuildContext context) async {
  final token = await openSheet<String>(context, (_) => const _EnterLink());
  if (token != null && context.mounted) {
    await Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => TrackScreen(token: token)));
  }
}

class _EnterLink extends StatefulWidget {
  const _EnterLink();
  @override
  State<_EnterLink> createState() => _EnterLinkState();
}

class _EnterLinkState extends State<_EnterLink> {
  final _text = TextEditingController();
  bool _bad = false;

  @override
  void dispose() {
    _text.dispose();
    super.dispose();
  }

  void _open() {
    final token = shareTokenFrom(_text.text);
    if (token == null) return setState(() => _bad = true);
    Navigator.of(context).pop(token);
  }

  @override
  Widget build(BuildContext context) => Column(
    crossAxisAlignment: CrossAxisAlignment.stretch,
    children: [
      sheetTitle(context.t('auth.trackLink')),
      TextField(
        controller: _text,
        autofocus: true,
        autocorrect: false,
        keyboardType: TextInputType.url,
        onSubmitted: (_) => _open(),
        style: T.mono(13),
        decoration: InputDecoration(labelText: context.t('t.enter'), hintText: 'https://tulpar.kg/track/…', errorText: _bad ? context.t('t.bad') : null),
      ),
      const SizedBox(height: 14),
      TButton(context.t('s.open'), onPressed: _open),
    ],
  );
}

/// Публичный просмотр поездки: без входа, без телефонов и цены.
class TrackScreen extends StatefulWidget {
  const TrackScreen({super.key, required this.token});
  final String token;
  @override
  State<TrackScreen> createState() => _TrackScreenState();
}

class _TrackScreenState extends State<TrackScreen> {
  late final StompService _stomp = context.app.shareStomp(widget.token);
  TrackDto? _trip;
  Object? _error;
  bool _revoked = false;
  Timer? _poll;
  DateTime? _heardAt;

  @override
  void initState() {
    super.initState();
    _stomp
      ..subscribe('/topic/track/${widget.token}', _onEvent)
      ..onResync(_load)
      ..start();
    _load();
    _poll = Timer.periodic(const Duration(seconds: 10), (_) {
      // Сервер пишет сюда, только пока машина движется: «водитель назначен» и «на месте» не приходят. В тишине спрашиваем сами.
      final heard = _heardAt;
      if (!_stomp.connected || heard == null || clock.now().difference(heard) > const Duration(seconds: 9)) _load();
    });
  }

  @override
  void dispose() {
    _poll?.cancel();
    _stomp.dispose();
    super.dispose();
  }

  bool get _over => _revoked || (_trip?.status.isTerminal ?? false);

  void _finish() {
    _poll?.cancel();
    _stomp.stop();
  }

  Future<void> _load() async {
    try {
      final t = await context.app.share.track(widget.token);
      if (!mounted || _revoked) return;
      setState(() {
        _trip = t;
        _error = null;
      });
      if (_over) _finish();
    } catch (e) {
      if (!mounted) return;
      setState(() => _error = e);
      if (e is ApiException && (e.status == 410 || e.status == 404)) _finish();
    }
  }

  void _onEvent(Json e) {
    final t = _trip;
    if (!mounted) return;
    _heardAt = clock.now();
    if (e['eventType'] == 'TRACK_TERMINATED') {
      if (e['status'] == 'REVOKED') {
        setState(() => _revoked = true);
        _finish();
      } else if (t != null && (e.enumOrNull('status', TripStatus.values)?.isTerminal ?? false)) {
        // COMPLETED, CANCELLED или NO_DRIVER_FOUND. Не перечитываем: ссылка уже может отвечать 410.
        setState(() => _trip = t.patched({'status': e['status'], 'completedAt': e['completedAt'], 'driverLocation': null}));
        _finish();
      } else {
        _load();
      }
    } else if (e['eventType'] == 'TRACK_UPDATE' && t != null && !t.status.isTerminal && e.enumOrNull('status', TripStatus.values) != null) {
      // Имя водителя и машина приходят только через REST.
      if (t.vehicle == null) _load();
      setState(
        () => _trip = t.patched({
          'status': e['status'],
          'driverLocation': {'lat': e['lat'], 'lng': e['lng'], 'heading': e['heading']},
          'etaSeconds': e['etaSeconds'],
          'progressPercent': e['progressPercent'],
        }),
      );
    }
  }

  @override
  Widget build(BuildContext context) {
    final e = _error;
    final gone = _revoked || (e is ApiException && e.status == 410);
    final missing = e is ApiException && e.status == 404;
    return Scaffold(
      appBar: AppBar(title: Text(context.t('t.badge'))),
      body: gone
          ? _Message(LucideIcons.link, context.t('t.gone'), context.t('t.goneSub'))
          : missing
          ? _Message(LucideIcons.search, context.t('t.missing'), context.t('t.missingSub'))
          : _trip == null
          ? (e == null ? const Loading() : LoadFailed(e, _load))
          : _body(context, _trip!),
    );
  }

  Widget _body(BuildContext context, TrackDto t) {
    if (t.status == TripStatus.COMPLETED) return _Message(LucideIcons.circleCheck, context.t('status.COMPLETED'), context.t('t.completed'), color: T.success);
    if (t.status == TripStatus.NO_DRIVER_FOUND) return _Message(LucideIcons.car, context.t('a.noDriver'), context.t('t.noDriver'), color: T.warning);
    if (t.status.isTerminal) return _Message(LucideIcons.circleX, context.t('a.cancelled'), context.t('t.cancelled'), color: T.danger);
    final v = t.vehicle, car = t.driverLocation;
    return Column(
      children: [
        Expanded(
          child: TulparMap(
            traffic: false,
            route: t.route,
            car: car,
            carHeading: t.heading,
            fitCar: t.status.isApproach,
            pins: [
              if (t.route.isNotEmpty) ...[MapPin(t.route.first), MapPin(t.route.last, color: T.brand)],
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
                  ListenableBuilder(listenable: _stomp, builder: (c, _) => _stomp.reconnecting ? _reconnect(c) : const SizedBox.shrink()),
                  Row(
                    children: [
                      Expanded(
                        child: Text(context.t('status.${t.status.name}'), style: T.s(17, w: FontWeight.w700)),
                      ),
                      if (t.etaSeconds != null) Text('≈ ${minutesUp(t.etaSeconds!)} ${context.t('c.min')}', style: T.mono(17, color: T.brand)),
                    ],
                  ),
                  const SizedBox(height: 12),
                  if (t.pickupAddress != null && t.dropoffAddress != null) ...[
                    Text('${t.pickupAddress} → ${t.dropoffAddress}', style: T.s(13, w: FontWeight.w600, height: 1.35)),
                    const SizedBox(height: 8),
                  ],
                  if (v != null) ...[
                    InfoRow(t.driverName ?? context.t('h.driver'), v.title),
                    if (v.plate != null) InfoRow(context.t('d.plate'), v.plate!, mono: true),
                  ] else
                    Text(context.t('t.waiting'), style: T.s(13, color: T.muted)),
                  const SizedBox(height: 10),
                  ProgressBar(t.progress),
                  const SizedBox(height: 12),
                  Row(
                    children: [
                      const Icon(LucideIcons.shieldCheck, size: 15, color: T.success),
                      const SizedBox(width: 6),
                      Expanded(
                        child: Text(context.t('t.privacy'), style: T.s(12, color: T.muted)),
                      ),
                    ],
                  ),
                ],
              ),
            ),
          ),
        ),
      ],
    );
  }

  Widget _reconnect(BuildContext c) => Padding(
    padding: const EdgeInsets.only(bottom: 12),
    child: Notice(c.t('c.reconnecting'), color: T.warning, icon: LucideIcons.wifiOff),
  );
}

class _Message extends StatelessWidget {
  const _Message(this.icon, this.title, this.text, {this.color = T.muted});
  final IconData icon;
  final String title, text;
  final Color color;
  @override
  Widget build(BuildContext context) => Center(
    child: Padding(
      padding: const EdgeInsets.all(32),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(icon, size: 44, color: color),
          const SizedBox(height: 14),
          Text(
            title,
            textAlign: TextAlign.center,
            style: T.s(20, w: FontWeight.w700),
          ),
          const SizedBox(height: 6),
          Text(
            text,
            textAlign: TextAlign.center,
            style: T.s(14, color: T.muted, height: 1.4),
          ),
        ],
      ),
    ),
  );
}
