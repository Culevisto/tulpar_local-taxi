import 'package:lucide_icons_flutter/lucide_icons.dart';
import 'package:material_ui/material_ui.dart';

import '../../app_services.dart';
import '../../core/theme/tokens.dart';
import '../../core/util/geo.dart';
import '../../core/widgets/kit.dart';
import '../geo/tulpar_map.dart';
import 'driver_controller.dart';

/// Смена: карта с собственной точкой и большая кнопка онлайн/офлайн.
class DriverHomeView extends StatelessWidget {
  const DriverHomeView({super.key, required this.driver});
  final DriverController driver;

  @override
  Widget build(BuildContext context) {
    final online = driver.profile!.online, noGps = driver.locationError != null;
    return Column(
      children: [
        Expanded(
          child: Stack(
            fit: StackFit.expand,
            children: [
              ValueListenableBuilder(
                valueListenable: driver.position,
                builder: (_, fix, _) =>
                    TulparMap(car: online ? fix?.point : null, carHeading: driver.heading, carColor: T.success, initialCenter: fix?.point ?? GeoPoint.center),
              ),
              Positioned(
                top: 12,
                left: 12,
                child: Semantics(
                  liveRegion: true,
                  child: Pill(
                    context.t(!online ? 'd.offline' : (noGps ? 'd.onlineNoGps' : 'd.online')),
                    dot: !online ? T.muted : (noGps ? T.danger : T.success),
                  ),
                ),
              ),
            ],
          ),
        ),
        Container(
          padding: const EdgeInsets.all(16),
          decoration: const BoxDecoration(
            color: T.surface,
            border: Border(top: BorderSide(color: T.border)),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              if (online && noGps) ...[
                Notice(
                  errorText(context, driver.locationError!),
                  action: TextButton(
                    onPressed: driver.retryGps,
                    child: Text(
                      context.t('c.retry'),
                      style: T.s(13, w: FontWeight.w700, color: T.brand),
                    ),
                  ),
                ),
                const SizedBox(height: 12),
              ],
              Text(
                context.t(online ? 'd.waiting' : 'd.offlineHint'),
                textAlign: TextAlign.center,
                style: T.s(13, color: T.muted),
              ),
              const SizedBox(height: 12),
              TButton(
                context.t(online ? 'd.goOffline' : 'd.goOnline'),
                icon: LucideIcons.power,
                height: 56,
                fontSize: 16,
                kind: online ? ButtonKind.success : ButtonKind.outline,
                onPressed: () => guard(context, () => driver.setOnline(!online)),
              ),
            ],
          ),
        ),
      ],
    );
  }
}
