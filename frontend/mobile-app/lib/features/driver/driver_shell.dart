import 'package:lucide_icons_flutter/lucide_icons.dart';
import 'package:material_ui/material_ui.dart';

import '../../app_services.dart';
import '../../core/models/enums.dart';
import '../../core/stomp/stomp_service.dart';
import '../../core/theme/tokens.dart';
import '../../core/widgets/kit.dart';
import '../../core/widgets/shell.dart';
import '../auth/auth_models.dart';
import '../auth/profile_view.dart';
import '../trips/history_view.dart';
import '../trips/trip_controller.dart';
import 'driver_controller.dart';
import 'driver_form.dart';
import 'driver_home_view.dart';
import 'driver_trip_view.dart';
import 'earnings_view.dart';
import 'offer_view.dart';

/// Экраны водителя: Drive, Earnings, History, Profile.
class DriverShell extends StatefulWidget {
  const DriverShell({super.key, required this.user, required this.stomp, required this.trips, required this.driver});
  final UserDto user;
  final StompService stomp;
  final TripController trips;
  final DriverController driver;
  @override
  State<DriverShell> createState() => _DriverShellState();
}

class _DriverShellState extends State<DriverShell> {
  int _tab = 0;
  final _history = GlobalKey<HistoryViewState>();
  final _earnings = GlobalKey<EarningsViewState>();

  void _open(int i) {
    setState(() => _tab = i);
    if (i == 1) _earnings.currentState?.reload();
    if (i == 2) _history.currentState?.reload();
  }

  @override
  void initState() {
    super.initState();
    widget.driver.offerLost.addListener(_onOfferLost);
  }

  @override
  void dispose() {
    widget.driver.offerLost.removeListener(_onOfferLost);
    super.dispose();
  }

  /// Без объяснения экран оффера просто исчезал бы под пальцем.
  void _onOfferLost() {
    final reason = widget.driver.offerLost.value;
    if (reason == null || !mounted) return;
    widget.driver.offerLost.value = null;
    toast(
      context,
      context.t(switch (reason) {
        'TIMEOUT' => 'd.offerTimeout',
        'COMMUTER_CANCELLED' => 'd.offerCancelled',
        _ => 'd.offerGone',
      }),
    );
  }

  bool get _onTrip => widget.trips.trip != null && !widget.trips.trip!.status.isTerminal;

  Future<void> _beforeLogout() async {
    // Выход из аккаунта сам по себе не снимает с линии (раздел 3), поэтому делаем это явно, если нет поездки.
    if (!_onTrip && (widget.driver.profile?.online ?? false)) await context.app.driver.setOnline(false);
  }

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: Listenable.merge([widget.trips, widget.driver]),
    builder: (context, _) {
      final offer = widget.driver.offers.firstOrNull;
      final trip = widget.trips.trip;
      final showOffer = offer != null && (trip == null || trip.status.isTerminal);
      return Stack(
        children: [
          TabShell(
            stomp: widget.stomp,
            index: _tab,
            onTab: _open,
            tabs: const [
              (LucideIcons.navigation, 'nav.drive'),
              (LucideIcons.wallet, 'nav.earnings'),
              (LucideIcons.history, 'nav.history'),
              (LucideIcons.user, 'nav.profile'),
            ],
            children: [
              _drive(context),
              EarningsView(key: _earnings),
              HistoryView(key: _history, isDriver: true),
              _profile(context),
            ],
          ),
          if (showOffer)
            Positioned.fill(
              child: SafeArea(
                child: OfferView(key: ValueKey(offer.offerId), driver: widget.driver, offer: offer),
              ),
            ),
        ],
      );
    },
  );

  Widget _drive(BuildContext context) {
    final p = widget.driver.profile;
    if (widget.trips.trip != null) return DriverTripView(trips: widget.trips, driver: widget.driver);
    if (p == null) return widget.driver.loadError == null ? const Loading() : LoadFailed(widget.driver.loadError!, widget.driver.refresh);
    if (!p.canGoOnline) return DriverOnboardingView(key: ValueKey(p.vehicle == null), driver: widget.driver);
    return DriverHomeView(driver: widget.driver);
  }

  Widget _profile(BuildContext context) {
    final p = widget.driver.profile, v = p?.vehicle;
    return ProfileView(
      user: widget.user,
      beforeLogout: _beforeLogout,
      extra: [
        if (p != null && v != null) ...[
          const SizedBox(height: 16),
          TCard(
            child: Column(
              children: [
                InfoRow(context.t('p.vehicle'), '${v.color} ${v.make} ${v.model}, ${v.year}'),
                InfoRow(context.t('d.plate'), v.plateNumber, mono: true),
                InfoRow(context.t('d.class'), v.carClass.name),
                InfoRow(context.t('d.license'), p.licenseNumber ?? '', mono: true),
                InfoRow(context.t('p.womenVerified'), p.womenVerified ? '✓' : '–', color: p.womenVerified ? T.women : T.muted),
              ],
            ),
          ),
          const SizedBox(height: 8),
          if (p.verification == DriverVerification.VERIFIED)
            TButton(
              context.t('p.editVehicle'),
              icon: LucideIcons.car,
              kind: ButtonKind.outline,
              // Отправка анкеты снимает с линии, посреди поездки это недопустимо.
              onPressed: _onTrip
                  ? null
                  : () => Navigator.of(context).push(
                      MaterialPageRoute<void>(
                        builder: (c) => Scaffold(
                          appBar: AppBar(title: Text(c.t('p.editVehicle'))),
                          body: ListView(
                            padding: const EdgeInsets.all(20),
                            children: [DriverForm(driver: widget.driver, onDone: () => Navigator.of(c).pop())],
                          ),
                        ),
                      ),
                    ),
            ),
        ],
      ],
    );
  }
}
