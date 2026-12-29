import 'package:flutter/services.dart';
import 'package:lucide_icons_flutter/lucide_icons.dart';
import 'package:material_ui/material_ui.dart';
import 'package:url_launcher/url_launcher.dart';

import '../../app_services.dart';
import '../../core/models/enums.dart';
import '../../core/theme/tokens.dart';
import '../../core/util/geo.dart';
import '../../core/widgets/kit.dart';
import '../geo/tulpar_map.dart';
import '../payments/cash_sheet.dart';
import '../trips/commuter_trip_view.dart';
import '../trips/trip_controller.dart';
import '../trips/trip_models.dart';
import '../trips/trip_sheets.dart';
import 'driver_controller.dart';

/// Открывает маршрут в 2ГИС, а если приложения нет, в Google Картах.
Future<void> openNavigator(BuildContext context, GeoPoint to) async {
  final failed = context.t('d.mapsFailed');
  final targets = [
    Uri.parse('dgis://2gis.ru/routeSearch/rsType/car/to/${to.lng},${to.lat}'),
    Uri.parse('https://www.google.com/maps/dir/?api=1&destination=${to.lat},${to.lng}'),
  ];
  for (final uri in targets) {
    try {
      if (await launchUrl(uri, mode: LaunchMode.externalApplication)) return;
    } on PlatformException {
      // Нет приложения для этой ссылки, пробуем следующую.
    }
  }
  if (context.mounted) toast(context, failed, danger: true);
}

/// Поездка глазами водителя: код шлагбаума, следующая точка, большая кнопка следующего шага.
class DriverTripView extends StatelessWidget {
  const DriverTripView({super.key, required this.trips, required this.driver});
  final TripController trips;
  final DriverController driver;

  static const _labels = {
    TripStatus.DRIVER_EN_ROUTE: 'd.toEnRoute',
    TripStatus.DRIVER_ARRIVED: 'd.toArrived',
    TripStatus.IN_PROGRESS: 'd.toStart',
    TripStatus.COMPLETED: 'd.toComplete',
  };

  Future<void> _advance(BuildContext context, TripStatus target) => guard(context, () async {
    final at = driver.position.value?.point, end = trips.trip!.stops.lastOrNull?.point;
    // Завершение нельзя отменить, а кнопка стоит там же, где «Начать поездку»: случайное второе нажатие закрыло бы заказ.
    if (target == TripStatus.COMPLETED && at != null && end != null && at.distanceTo(end) > 500 && !await _confirmEarly(context)) return;
    await trips.advance(target, at: at != null && at.inServiceArea ? at : null);
    final t = trips.trip;
    if (target != TripStatus.COMPLETED || t == null || t.status != TripStatus.COMPLETED || !context.mounted) return;
    if (t.paymentMethod == PaymentMethod.CASH && t.paymentStatus != PaymentStatus.PAID) {
      await openCashSheet(context, t);
      await trips.refresh();
    }
  });

  Future<bool> _confirmEarly(BuildContext context) async =>
      await openSheet<bool>(
        context,
        (c) => Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            sheetTitle(c.t('d.earlyTitle')),
            Text(c.t('d.earlySub'), style: T.s(14, color: T.muted, height: 1.4)),
            const SizedBox(height: 16),
            TButton(c.t('d.earlyNo'), onPressed: () => Navigator.of(c).pop(false)),
            const SizedBox(height: 8),
            TButton(c.t('d.earlyYes'), kind: ButtonKind.outline, onPressed: () => Navigator.of(c).pop(true)),
          ],
        ),
      ) ??
      false;

  @override
  Widget build(BuildContext context) {
    final t = trips.trip!;
    if (t.status.isTerminal) return _finished(context, t);
    final next = t.nextStop, target = t.status.nextForDriver;
    final open = t.openWaypoints;
    final blocked = target == TripStatus.COMPLETED && t.orderType == OrderType.B2B_BATCH && open.isNotEmpty;
    return Column(
      children: [
        if (next != null) _Banner(next),
        Expanded(
          flex: 38,
          child: Stack(
            fit: StackFit.expand,
            children: [
              ValueListenableBuilder(
                valueListenable: driver.position,
                builder: (_, fix, _) => TulparMap(
                  route: t.route,
                  pins: stopPins(t),
                  car: fix?.point ?? t.driver?.currentLocation,
                  carHeading: driver.heading,
                  fitCar: t.status.isApproach,
                ),
              ),
              Positioned(
                top: 12,
                left: 12,
                child: Semantics(liveRegion: true, child: Pill(context.t('status.${t.status.name}'), color: T.brand)),
              ),
            ],
          ),
        ),
        Expanded(
          flex: 62,
          child: DecoratedBox(
            decoration: const BoxDecoration(
              color: T.surface,
              border: Border(top: BorderSide(color: T.border)),
            ),
            child: ListView(
              padding: const EdgeInsets.all(16),
              children: [
                if (t.commuter != null) PersonCard(t.commuter!),
                const SizedBox(height: 12),
                ProgressBar(t.progress ?? 0),
                const SizedBox(height: 12),
                if (t.status == TripStatus.IN_PROGRESS)
                  for (final s in open)
                    if (s.id != null)
                      Padding(
                        padding: const EdgeInsets.only(bottom: 8),
                        child: TCard(
                          color: T.elevated,
                          child: Row(
                            children: [
                              Expanded(
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  children: [
                                    Text(context.t(s.type == StopType.WAYPOINT_PICKUP ? 'b.wpPickup' : 'b.wpDropoff'), style: T.s(11.5, color: T.muted)),
                                    Text(s.address, style: T.s(13.5, w: FontWeight.w600)),
                                  ],
                                ),
                              ),
                              const SizedBox(width: 8),
                              SizedBox(
                                width: 132,
                                child: TButton(
                                  context.t('d.stopDone'),
                                  fontSize: 12.5,
                                  icon: LucideIcons.check,
                                  onPressed: () => guard(context, () => trips.completeStop(s.id!)),
                                ),
                              ),
                            ],
                          ),
                        ),
                      ),
                if (target != null)
                  TButton(
                    context.t(_labels[target]!),
                    icon: LucideIcons.chevronRight,
                    height: 60,
                    fontSize: 16,
                    onPressed: blocked ? null : () => _advance(context, target),
                  ),
                if (blocked)
                  Padding(
                    padding: const EdgeInsets.only(top: 8),
                    child: Text(
                      context.t('d.stopsLeft'),
                      textAlign: TextAlign.center,
                      style: T.s(12, color: T.warning),
                    ),
                  ),
                const SizedBox(height: 12),
                TripSummaryCard(t, forDriver: true),
                const SizedBox(height: 12),
                TButton(
                  context.t('a.cancel'),
                  kind: ButtonKind.danger,
                  icon: t.cancellationAllowed ? LucideIcons.circleX : LucideIcons.lock,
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
              ],
            ),
          ),
        ),
      ],
    );
  }

  Widget _finished(BuildContext context, TripDto t) {
    final done = t.status == TripStatus.COMPLETED;
    final paid = t.paymentStatus == PaymentStatus.PAID;
    final sub = !done
        ? 'd.cancelledSub'
        : switch (t.paymentMethod) {
            PaymentMethod.MOCK_QR when !paid => 'd.qrWait',
            PaymentMethod.ORGANIZATION_INVOICE => 'd.invoice',
            _ => null,
          };
    return ListView(
      padding: const EdgeInsets.all(20),
      children: [
        const SizedBox(height: 24),
        Icon(done ? LucideIcons.circleCheck : LucideIcons.circleX, size: 48, color: done ? T.success : T.danger),
        const SizedBox(height: 10),
        Text(
          context.t(done ? 'd.finished' : 'a.cancelled'),
          textAlign: TextAlign.center,
          style: T.s(21, w: FontWeight.w700),
        ),
        if (sub != null)
          Padding(
            padding: const EdgeInsets.only(top: 6),
            child: Text(
              context.t(sub),
              textAlign: TextAlign.center,
              style: T.s(13.5, color: T.muted, height: 1.4),
            ),
          ),
        const SizedBox(height: 18),
        TripSummaryCard(t, forDriver: true),
        const SizedBox(height: 14),
        if (done && t.paymentMethod == PaymentMethod.CASH && !paid) ...[
          TButton(
            context.t('d.cash'),
            icon: LucideIcons.wallet,
            kind: ButtonKind.success,
            height: 56,
            onPressed: () async {
              await openCashSheet(context, t);
              await trips.refresh();
            },
          ),
          const SizedBox(height: 8),
        ],
        if (t.canRate) ...[
          TButton(
            context.t('r.rateCommuter'),
            icon: LucideIcons.star,
            kind: ButtonKind.outline,
            onPressed: () async {
              if (await openRateSheet(context, t)) await trips.refresh();
            },
          ),
          const SizedBox(height: 8),
        ],
        TButton(context.t('r.report'), icon: LucideIcons.flag, kind: ButtonKind.outline, onPressed: () => openRateSheet(context, t, report: true)),
        const SizedBox(height: 8),
        TButton(context.t('d.toLine'), onPressed: trips.dismiss),
      ],
    );
  }
}

/// Синяя полоса сверху: код шлагбаума ближайшей точки и навигатор.
class _Banner extends StatelessWidget {
  const _Banner(this.stop);
  final TripStop stop;
  @override
  Widget build(BuildContext context) => Container(
    color: T.accent,
    padding: const EdgeInsets.fromLTRB(16, 10, 12, 10),
    child: Row(
      children: [
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(context.t(stop.barrierCode == null ? 'd.next' : 'd.gate'), style: T.s(11, w: FontWeight.w700)),
              if (stop.barrierCode != null) Text(stop.barrierCode!, style: T.mono(25)),
              Text(
                stop.address,
                maxLines: 2,
                overflow: TextOverflow.ellipsis,
                style: T.s(12.5, w: FontWeight.w600),
              ),
              for (final note in [stop.driverInstructions, stop.contactNote])
                if (note?.isNotEmpty ?? false) Text(note!, maxLines: 2, overflow: TextOverflow.ellipsis, style: T.s(12)),
            ],
          ),
        ),
        const SizedBox(width: 10),
        Material(
          color: Colors.white.withValues(alpha: 0.2),
          borderRadius: BorderRadius.circular(12),
          child: InkWell(
            borderRadius: BorderRadius.circular(12),
            onTap: () => openNavigator(context, stop.point),
            child: Container(
              width: 112,
              constraints: const BoxConstraints(minHeight: 48),
              padding: const EdgeInsets.all(8),
              child: Row(
                children: [
                  const Icon(LucideIcons.externalLink, size: 16, color: Colors.white),
                  const SizedBox(width: 6),
                  Expanded(
                    child: Text(context.t('d.maps'), style: T.s(11.5, w: FontWeight.w700)),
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
