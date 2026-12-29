import 'package:material_ui/material_ui.dart';

import '../../app_services.dart';
import '../../core/models/enums.dart';
import '../../core/theme/tokens.dart';
import '../../core/util/format.dart';
import '../../core/widgets/kit.dart';
import '../geo/tulpar_map.dart';
import 'driver_controller.dart';
import 'driver_models.dart';

/// Полноэкранный оффер с обратным отсчётом. Адреса высадки в событии нет, поэтому показываем длину и число остановок.
class OfferView extends StatefulWidget {
  const OfferView({super.key, required this.driver, required this.offer});
  final DriverController driver;
  final DispatchOffer offer;
  @override
  State<OfferView> createState() => _OfferViewState();
}

class _OfferViewState extends State<OfferView> {
  /// Полный срок оффера в событии не указан: считаем от момента показа.
  late final int _total = context.app.serverClock.secondsUntil(widget.offer.expiresAt).clamp(1, 3600);

  @override
  Widget build(BuildContext context) {
    final o = widget.offer;
    return Material(
      color: T.canvas,
      child: Stack(
        fit: StackFit.expand,
        children: [
          Opacity(
            opacity: 0.25,
            child: IgnorePointer(
              child: ExcludeSemantics(
                child: TulparMap(trafficButton: false, initialCenter: o.pickupPoint, pins: [MapPin(o.pickupPoint, active: true)]),
              ),
            ),
          ),
          LayoutBuilder(
            builder: (context, box) => SingleChildScrollView(
              padding: const EdgeInsets.all(20),
              child: ConstrainedBox(
                constraints: BoxConstraints(minHeight: box.maxHeight - 40),
                child: Column(
                  mainAxisAlignment: MainAxisAlignment.spaceBetween,
                  children: [
                    Column(
                      children: [
                        Semantics(liveRegion: true, child: Pill(context.t('d.offerTitle'), color: T.warning, filled: true)),
                        const SizedBox(height: 14),
                        Countdown(o.expiresAt, (_, left) => _Ring(left: left, total: _total)),
                      ],
                    ),
                    Padding(padding: const EdgeInsets.symmetric(vertical: 16), child: _details(context, o)),
                    Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        TButton(
                          context.t('d.accept'),
                          kind: ButtonKind.success,
                          height: 60,
                          fontSize: 17,
                          onPressed: () => guard(context, () => widget.driver.accept(o)),
                        ),
                        const SizedBox(height: 10),
                        TButton(context.t('d.decline'), kind: ButtonKind.outline, height: 56, onPressed: () => guard(context, () => widget.driver.decline(o))),
                      ],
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

  Widget _details(BuildContext context, DispatchOffer o) {
    String distance(int m) => formatDistance(m, context.t('c.m'), context.t('c.km'));
    return TCard(
      padding: const EdgeInsets.all(16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Row(
            children: [
              Expanded(
                child: Text(
                  '${distance(o.pickupDistanceMeters)} • ${minutesUp(o.pickupEtaSeconds)} ${context.t('c.min')}',
                  style: T.s(13, w: FontWeight.w600, color: T.muted),
                ),
              ),
              if (o.orderType == OrderType.B2B_BATCH) const Pill('B2B', color: T.accent, filled: true),
              if (o.womenOnly)
                const Padding(
                  padding: EdgeInsets.only(left: 6),
                  child: Pill('WOMEN', color: T.women, filled: true),
                ),
            ],
          ),
          const SizedBox(height: 12),
          Text(context.t('d.offerPickup'), style: T.s(12, color: T.muted)),
          const SizedBox(height: 2),
          Text(o.pickupAddress, style: T.s(17, w: FontWeight.w700)),
          if (o.pickupBarrierCode != null)
            Padding(
              padding: const EdgeInsets.only(top: 6),
              child: Align(
                alignment: Alignment.centerLeft,
                child: Container(
                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 3),
                  decoration: BoxDecoration(color: T.accent.withValues(alpha: 0.15), borderRadius: BorderRadius.circular(6)),
                  child: Text(o.pickupBarrierCode!, style: T.mono(15, color: T.accent)),
                ),
              ),
            ),
          const Divider(color: T.border, height: 24),
          Row(
            children: [
              Expanded(
                child: Text(
                  '${context.t('d.offerTrip')}: ${distance(o.tripDistanceMeters)} · ${o.stopsCount} ${context.t('d.stops')}${o.carClass == null ? '' : '\n${o.carClass!.name}'}',
                  style: T.s(12.5, color: T.muted, height: 1.4),
                ),
              ),
              Text(
                formatMoney(o.fareMinor, currency: o.currency),
                style: T.mono(21, color: T.brand),
              ),
            ],
          ),
        ],
      ),
    );
  }
}

class _Ring extends StatelessWidget {
  const _Ring({required this.left, required this.total});
  final int left, total;
  @override
  Widget build(BuildContext context) => SizedBox.square(
    dimension: 112,
    child: Stack(
      fit: StackFit.expand,
      children: [
        CircularProgressIndicator(
          value: left / total,
          strokeWidth: 9,
          color: left > 5 ? T.success : T.danger,
          backgroundColor: T.elevated,
          strokeCap: StrokeCap.round,
        ),
        Center(child: Text('$left', style: T.mono(32))),
      ],
    ),
  );
}
