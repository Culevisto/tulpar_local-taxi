import 'package:flutter/services.dart';
import 'package:lucide_icons_flutter/lucide_icons.dart';
import 'package:material_ui/material_ui.dart';
import 'package:url_launcher/url_launcher.dart';

import '../../app_services.dart';
import '../../core/models/enums.dart';
import '../../core/theme/tokens.dart';
import '../../core/util/format.dart';
import '../../core/widgets/kit.dart';
import '../geo/tulpar_map.dart';
import '../payments/qr_sheet.dart';
import '../share/share_sheet.dart';
import 'trip_controller.dart';
import 'trip_models.dart';
import 'trip_sheets.dart';

Future<void> callPhone(BuildContext context, String phone) async {
  final fallback = '${context.t('a.callFailed')} ${prettyPhone(phone)}';
  var ok = false;
  try {
    ok = await launchUrl(Uri(scheme: 'tel', path: phone));
  } on PlatformException {
    ok = false;
  }
  if (!ok && context.mounted) toast(context, fallback, danger: true);
}

List<MapPin> stopPins(TripDto t, {bool codes = true}) => [
  for (final (i, s) in t.stops.indexed)
    MapPin(
      s.point,
      color: i == 0 ? T.accent : (i == t.stops.length - 1 ? T.brand : T.warning),
      active: s == t.nextStop,
      label: [s.address, if (codes) ?s.barrierCode].join(' • '),
    ),
];

/// Активная поездка глазами пассажира, включая итоговый экран.
class CommuterTripView extends StatelessWidget {
  const CommuterTripView({super.key, required this.trips});
  final TripController trips;

  @override
  Widget build(BuildContext context) {
    final t = trips.trip!;
    final d = t.driver;
    return Column(
      children: [
        Expanded(
          flex: 42,
          child: Stack(
            fit: StackFit.expand,
            children: [
              TulparMap(route: t.route, pins: stopPins(t), car: d?.currentLocation, carHeading: d?.heading ?? 0, fitCar: t.status.isApproach),
              Positioned(
                top: 12,
                left: 12,
                child: Semantics(liveRegion: true, child: Pill(context.t('status.${t.status.name}'), color: T.brand)),
              ),
            ],
          ),
        ),
        Expanded(
          flex: 58,
          child: DecoratedBox(
            decoration: const BoxDecoration(
              color: T.surface,
              border: Border(top: BorderSide(color: T.border)),
            ),
            child: ListView(padding: const EdgeInsets.all(16), children: t.status.isTerminal ? _finished(context, t) : _running(context, t)),
          ),
        ),
      ],
    );
  }

  List<Widget> _running(BuildContext context, TripDto t) {
    final d = t.driver, eta = t.etaSeconds;
    final searching = t.status == TripStatus.SEARCHING_DRIVER || t.status == TripStatus.CREATED;
    return [
      if (searching)
        TCard(
          color: T.elevated,
          child: Row(
            children: [
              const SizedBox.square(dimension: 26, child: CircularProgressIndicator(strokeWidth: 3, color: T.brand)),
              const SizedBox(width: 14),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(context.t('a.searching'), style: T.s(14, w: FontWeight.w700)),
                    const SizedBox(height: 3),
                    Text(context.t('a.searchingSub'), style: T.s(12, color: T.muted, height: 1.35)),
                  ],
                ),
              ),
            ],
          ),
        )
      else ...[
        Text(
          t.status == TripStatus.DRIVER_ARRIVED
              ? context.t('a.arrived')
              : eta == null
              ? context.t('status.${t.status.name}')
              : '${context.t(t.status == TripStatus.IN_PROGRESS ? 'a.etaDrop' : 'a.etaPickup')} ≈ ${minutesUp(eta)} ${context.t('c.min')}',
          style: T.s(17, w: FontWeight.w700),
        ),
        const SizedBox(height: 10),
        if (d != null) PersonCard(d),
      ],
      const SizedBox(height: 14),
      ProgressBar(t.progress ?? 0, color: t.cancellationAllowed ? T.brand : T.warning),
      const SizedBox(height: 14),
      Row(
        children: [
          Expanded(child: _Action(LucideIcons.share2, T.brand, context.t('a.share'), () => openShareSheet(context, trips))),
          if (t.paymentMethod == PaymentMethod.MOCK_QR) ...[
            const SizedBox(width: 8),
            Expanded(child: _Action(LucideIcons.qrCode, T.accent, context.t('a.qr'), t.canPayByQr ? () => _pay(context, t) : null)),
          ],
          const SizedBox(width: 8),
          Expanded(child: _Action(LucideIcons.star, T.warning, context.t('a.rate'), () => _rate(context, t))),
        ],
      ),
      const SizedBox(height: 12),
      TripSummaryCard(t),
      const SizedBox(height: 12),
      TButton(
        context.t('a.cancel'),
        icon: t.cancellationAllowed ? LucideIcons.circleX : LucideIcons.lock,
        kind: ButtonKind.danger,
        onPressed: t.cancellationAllowed ? () => openCancelSheet(context, trips) : null,
      ),
      if (!t.cancellationAllowed)
        Padding(
          padding: const EdgeInsets.only(top: 8),
          child: Text(
            context.t('a.cancelLocked'),
            textAlign: TextAlign.center,
            style: T.s(12, color: T.warning),
          ),
        ),
    ];
  }

  Future<void> _pay(BuildContext context, TripDto t) async {
    if (await openQrSheet(context, t.id)) await trips.refresh();
  }

  Future<void> _rate(BuildContext context, TripDto t) async {
    if (await openRateSheet(context, t)) await trips.refresh();
  }

  List<Widget> _finished(BuildContext context, TripDto t) {
    final (icon, color, title, sub) = switch (t.status) {
      TripStatus.COMPLETED => (LucideIcons.circleCheck, T.success, 'a.done', null),
      TripStatus.CANCELLED => (LucideIcons.circleX, T.danger, 'a.cancelled', 'a.cancelledSub'),
      _ => (LucideIcons.car, T.warning, 'a.noDriver', 'a.noDriverSub'),
    };
    final done = t.status == TripStatus.COMPLETED;
    return [
      Icon(icon, size: 40, color: color),
      const SizedBox(height: 8),
      Text(
        context.t(title),
        textAlign: TextAlign.center,
        style: T.s(20, w: FontWeight.w700),
      ),
      if (sub != null)
        Padding(
          padding: const EdgeInsets.only(top: 6),
          child: Text(
            context.t(sub),
            textAlign: TextAlign.center,
            style: T.s(13, color: T.muted, height: 1.4),
          ),
        ),
      const SizedBox(height: 14),
      TripSummaryCard(t),
      const SizedBox(height: 12),
      if (t.canPayByQr) ...[TButton(context.t('a.payQr'), icon: LucideIcons.qrCode, onPressed: () => _pay(context, t)), const SizedBox(height: 8)],
      if (done || t.status == TripStatus.CANCELLED) ...[
        TButton(
          context.t(t.canRate ? 'a.rate' : 'r.report'),
          icon: t.canRate ? LucideIcons.star : LucideIcons.flag,
          kind: ButtonKind.outline,
          onPressed: () => _rate(context, t),
        ),
        const SizedBox(height: 8),
      ],
      TButton(context.t('a.again'), kind: done ? ButtonKind.outline : ButtonKind.primary, onPressed: trips.dismiss),
    ];
  }
}

class _Action extends StatelessWidget {
  const _Action(this.icon, this.color, this.label, this.onTap);
  final IconData icon;
  final Color color;
  final String label;
  final VoidCallback? onTap;
  @override
  Widget build(BuildContext context) => Semantics(
    button: true,
    enabled: onTap != null,
    child: TCard(
      color: T.elevated,
      padding: const EdgeInsets.symmetric(horizontal: 4, vertical: 10),
      onTap: onTap,
      child: Column(
        children: [
          Icon(icon, size: 18, color: onTap == null ? T.muted : color),
          const SizedBox(height: 5),
          Text(
            label,
            textAlign: TextAlign.center,
            style: T.s(11.5, w: FontWeight.w700, color: onTap == null ? T.muted : T.text),
          ),
        ],
      ),
    ),
  );
}

/// Второй участник поездки: имя, рейтинг, машина и звонок. Номер приходит только на разрешённых статусах.
class PersonCard extends StatelessWidget {
  const PersonCard(this.p, {super.key});
  final TripPerson p;
  @override
  Widget build(BuildContext context) {
    final v = p.vehicle, phone = p.phone;
    return TCard(
      color: T.elevated,
      child: Row(
        children: [
          Container(
            width: 44,
            height: 44,
            alignment: Alignment.center,
            decoration: BoxDecoration(color: T.brand.withValues(alpha: 0.2), shape: BoxShape.circle),
            child: Text(
              p.name.isEmpty ? '?' : p.name.characters.first,
              style: T.s(17, w: FontWeight.w700, color: T.brand),
            ),
          ),
          const SizedBox(width: 12),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text.rich(
                  TextSpan(
                    text: p.name,
                    children: [
                      if ((p.rating ?? 0) > 0)
                        TextSpan(
                          text: '  ★ ${p.rating!.toStringAsFixed(1)}',
                          style: T.s(12, w: FontWeight.w600, color: T.warning),
                        ),
                      if (p.womenVerified)
                        TextSpan(
                          text: '  WOMEN',
                          style: T.s(11, w: FontWeight.w700, color: T.women),
                        ),
                    ],
                  ),
                  style: T.s(15, w: FontWeight.w700),
                ),
                if (v != null && v.title.isNotEmpty) Text(v.title, style: T.s(12.5, color: T.muted)),
                if (v?.plate != null) Text(v!.plate!, style: T.mono(12.5)),
              ],
            ),
          ),
          if (phone != null)
            IconButton.filled(
              onPressed: () => callPhone(context, phone),
              tooltip: '${context.t('a.call')} ${prettyPhone(phone)}',
              style: IconButton.styleFrom(
                backgroundColor: T.brand.withValues(alpha: 0.15),
                foregroundColor: T.brand,
                minimumSize: const Size(48, 48),
                shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(12)),
              ),
              icon: const Icon(LucideIcons.phone, size: 20),
            ),
        ],
      ),
    );
  }
}

/// Маршрут, цена и оплата.
class TripSummaryCard extends StatelessWidget {
  const TripSummaryCard(this.t, {super.key, this.forDriver = false});
  final TripDto t;
  final bool forDriver;
  @override
  Widget build(BuildContext context) {
    final method = t.paymentMethod;
    final open = t.paymentStatus != PaymentStatus.PAID && !(t.status == TripStatus.CANCELLED || t.status == TripStatus.NO_DRIVER_FOUND);
    final hint = !open || forDriver
        ? null
        : switch (method) {
            PaymentMethod.CASH => 'a.cashHint',
            PaymentMethod.ORGANIZATION_INVOICE => 'a.invoiceHint',
            PaymentMethod.MOCK_QR when !t.canPayByQr => 'a.qrHint',
            _ => null,
          };
    return TCard(
      color: T.elevated,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          for (final (i, s) in t.stops.indexed) StopLine(s, first: i == 0, last: i == t.stops.length - 1),
          if (t.organizationName != null) InfoRow(context.t('p.org'), t.organizationName!),
          if (t.womenOnly)
            Align(
              alignment: Alignment.centerLeft,
              child: Pill(context.t('b.womenTitle'), color: T.women, filled: true),
            ),
          InfoRow(context.t('b.total'), formatMoney(t.fareMinor, currency: t.currency), mono: true, color: T.brand),
          if (method != null)
            InfoRow(
              context.t('b.payment'),
              [
                context.t('method.${method.name}'),
                if (t.paymentStatus != null &&
                    method != PaymentMethod.ORGANIZATION_INVOICE &&
                    t.status != TripStatus.CANCELLED &&
                    t.status != TripStatus.NO_DRIVER_FOUND)
                  context.t('pay.${t.paymentStatus!.name}'),
              ].join(' · '),
              color: switch (t.paymentStatus) {
                PaymentStatus.PAID => T.success,
                PaymentStatus.FAILED => T.danger,
                _ => T.text,
              },
            ),
          if (hint != null) Text(context.t(hint), style: T.s(12, color: T.muted, height: 1.4)),
        ],
      ),
    );
  }
}

class StopLine extends StatelessWidget {
  const StopLine(this.s, {super.key, required this.first, required this.last});
  final TripStop s;
  final bool first, last;
  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.symmetric(vertical: 4),
    child: Row(
      children: [
        Container(
          width: 9,
          height: 9,
          decoration: BoxDecoration(color: first ? T.accent : (last ? T.brand : T.warning), shape: BoxShape.circle),
        ),
        const SizedBox(width: 10),
        Expanded(
          child: Text(s.address, style: T.s(13, w: FontWeight.w600)),
        ),
        if (s.barrierCode != null) Text(s.barrierCode!, style: T.mono(12, color: T.accent)),
        if (s.status == StopStatus.COMPLETED && !first && !last)
          const Padding(
            padding: EdgeInsets.only(left: 6),
            child: Icon(LucideIcons.check, size: 15, color: T.success),
          ),
      ],
    ),
  );
}
