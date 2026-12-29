import 'package:lucide_icons_flutter/lucide_icons.dart';
import 'package:material_ui/material_ui.dart';

import 'app_services.dart';
import 'core/models/enums.dart';
import 'core/stomp/stomp_service.dart';
import 'core/theme/tokens.dart';
import 'core/widgets/kit.dart';
import 'features/auth/auth_models.dart';
import 'features/auth/auth_screen.dart';
import 'features/auth/session_controller.dart';
import 'features/driver/driver_controller.dart';
import 'features/driver/driver_shell.dart';
import 'features/trips/commuter_shell.dart';
import 'features/trips/trip_controller.dart';
import 'mocks/test_panel.dart';

class TulparApp extends StatefulWidget {
  const TulparApp({super.key, required this.app});
  final AppServices app;
  @override
  State<TulparApp> createState() => _TulparAppState();
}

class _TulparAppState extends State<TulparApp> {
  final _navigator = GlobalKey<NavigatorState>();
  SessionPhase? _phase;

  @override
  void initState() {
    super.initState();
    widget.app.session
      ..addListener(_onSession)
      ..restore();
  }

  /// После выхода закрываем открытые поверх экраны: данные прошлого пользователя не должны остаться видны.
  void _onSession() {
    final p = widget.app.session.phase;
    if (_phase == SessionPhase.signedIn && p == SessionPhase.signedOut) _navigator.currentState?.popUntil((r) => r.isFirst);
    _phase = p;
  }

  @override
  void dispose() {
    widget.app.session.removeListener(_onSession);
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => AppScope(
    app: widget.app,
    child: Builder(
      builder: (context) => MaterialApp(
        title: 'Tulpar',
        navigatorKey: _navigator,
        debugShowCheckedModeBanner: false,
        theme: buildTheme(),
        locale: Locale(context.lang),
        supportedLocales: const [Locale('en'), Locale('ky')],
        localizationsDelegates: GlobalMaterialLocalizations.delegates,
        builder: (context, child) => Stack(
          children: [
            child!,
            if (widget.app.config.isMock) TestButton(navigator: _navigator),
          ],
        ),
        home: ListenableBuilder(listenable: widget.app.session, builder: (context, _) => _home(context, widget.app.session)),
      ),
    ),
  );

  Widget _home(BuildContext context, SessionController s) {
    final user = s.user;
    return switch (s.phase) {
      SessionPhase.restoring => const Scaffold(body: Loading()),
      SessionPhase.restoreFailed => Scaffold(
        body: SafeArea(
          child: Column(
            children: [
              Expanded(child: LoadFailed(s.restoreError!, s.restore)),
              Padding(
                padding: const EdgeInsets.all(20),
                child: TButton(context.t('p.logout'), icon: LucideIcons.logOut, kind: ButtonKind.danger, onPressed: s.signOut),
              ),
            ],
          ),
        ),
      ),
      SessionPhase.signedOut => const AuthScreen(),
      SessionPhase.signedIn => switch (user!.role) {
        UserRole.COMMUTER || UserRole.DRIVER => _SignedIn(key: ValueKey(user.id), user: user),
        // Сотрудники работают в админке. Их токены имеют другую аудиторию, сюда они попасть не должны.
        _ => Scaffold(
          body: Center(
            child: Padding(
              padding: const EdgeInsets.all(24),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Text(context.t('auth.staff'), textAlign: TextAlign.center, style: T.s(15)),
                  const SizedBox(height: 16),
                  TButton(context.t('p.logout'), onPressed: s.signOut),
                ],
              ),
            ),
          ),
        ),
      },
    };
  }
}

/// Живёт от входа до выхода: держит соединение STOMP и состояние поездки.
class _SignedIn extends StatefulWidget {
  const _SignedIn({super.key, required this.user});
  final UserDto user;
  @override
  State<_SignedIn> createState() => _SignedInState();
}

class _SignedInState extends State<_SignedIn> with WidgetsBindingObserver {
  late final AppServices _app = context.app;
  late final bool _isDriver = widget.user.role == UserRole.DRIVER;
  late final StompService _stomp = _app.userStomp();
  late final TripController _trips = TripController(api: _app.trips, stomp: _stomp, isDriver: _isDriver);
  late final DriverController? _driver = _isDriver ? DriverController(_app, _stomp, _trips) : null;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _trips.start();
    _driver?.start();
    _stomp.start();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state != AppLifecycleState.resumed) return;
    _stomp.reconnectNow();
    _driver?.retryGps();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _driver?.dispose();
    _trips.dispose();
    _stomp.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => _isDriver
      ? DriverShell(user: widget.user, stomp: _stomp, trips: _trips, driver: _driver!)
      : CommuterShell(user: widget.user, stomp: _stomp, trips: _trips);
}
