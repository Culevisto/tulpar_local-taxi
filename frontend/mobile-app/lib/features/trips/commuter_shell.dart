import 'package:lucide_icons_flutter/lucide_icons.dart';
import 'package:material_ui/material_ui.dart';

import '../../app_services.dart';
import '../../core/stomp/stomp_service.dart';
import '../../core/widgets/kit.dart';
import '../../core/widgets/shell.dart';
import '../auth/auth_models.dart';
import '../auth/profile_view.dart';
import '../pricing/booking_controller.dart';
import '../pricing/booking_view.dart';
import 'commuter_trip_view.dart';
import 'history_view.dart';
import 'trip_controller.dart';

/// Экраны пассажира: Map, Trips, Profile. Пока есть поездка, на карте она, иначе заказ.
class CommuterShell extends StatefulWidget {
  const CommuterShell({super.key, required this.user, required this.stomp, required this.trips});
  final UserDto user;
  final StompService stomp;
  final TripController trips;
  @override
  State<CommuterShell> createState() => _CommuterShellState();
}

class _CommuterShellState extends State<CommuterShell> {
  int _tab = 0;
  final _history = GlobalKey<HistoryViewState>();
  late final BookingController _booking = BookingController(context.app, widget.user);

  @override
  void didUpdateWidget(CommuterShell old) {
    super.didUpdateWidget(old);
    _booking.user = widget.user;
  }

  @override
  void dispose() {
    _booking.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => TabShell(
    stomp: widget.stomp,
    index: _tab,
    onTab: (i) {
      setState(() => _tab = i);
      if (i == 1) _history.currentState?.reload();
    },
    tabs: const [(LucideIcons.map, 'nav.map'), (LucideIcons.clock, 'nav.trips'), (LucideIcons.user, 'nav.profile')],
    children: [
      ListenableBuilder(
        listenable: widget.trips,
        builder: (context, _) {
          final t = widget.trips;
          if (t.trip != null) return CommuterTripView(trips: t);
          // Пока не знаем, есть ли поездка, заказ не показываем: иначе легко заказать вторую.
          if (!t.loaded) return t.loadError == null ? const Loading() : LoadFailed(t.loadError!, t.refresh);
          return BookingView(booking: _booking, trips: t);
        },
      ),
      HistoryView(key: _history, isDriver: false),
      ProfileView(user: widget.user),
    ],
  );
}
