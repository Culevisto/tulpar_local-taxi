import 'package:lucide_icons_flutter/lucide_icons.dart';
import 'package:material_ui/material_ui.dart';

import '../app_services.dart';
import '../core/models/enums.dart';
import '../core/network/api_exception.dart';
import '../core/theme/tokens.dart';
import '../core/widgets/kit.dart';
import '../features/trips/trip_sheets.dart';
import 'mock_server.dart';

/// Маленький ярлык TEST у правого края. Есть только в тестовом режиме, его можно двигать вверх и вниз.
class TestButton extends StatefulWidget {
  const TestButton({super.key, required this.navigator});
  final GlobalKey<NavigatorState> navigator;
  @override
  State<TestButton> createState() => _TestButtonState();
}

class _TestButtonState extends State<TestButton> {
  double _top = 118;
  bool _open = false;

  Future<void> _show() async {
    if (_open) return;
    _open = true;
    await openSheet<void>(widget.navigator.currentContext!, (_) => const _Panel());
    _open = false;
  }

  @override
  Widget build(BuildContext context) => Positioned(
    top: _top + MediaQuery.paddingOf(context).top,
    right: 0,
    child: GestureDetector(
      onVerticalDragUpdate: (d) => setState(() => _top = (_top + d.delta.dy).clamp(0, MediaQuery.sizeOf(context).height - 160)),
      child: Semantics(
        button: true,
        label: 'Test mode',
        excludeSemantics: true,
        onTap: _show,
        child: Material(
          color: T.accent.withValues(alpha: 0.9),
          borderRadius: const BorderRadius.horizontal(left: Radius.circular(10)),
          child: InkWell(
            onTap: _show,
            child: const Padding(
              padding: EdgeInsets.symmetric(horizontal: 9, vertical: 12),
              child: Icon(LucideIcons.flaskConical, size: 17, color: Colors.white),
            ),
          ),
        ),
      ),
    ),
  );
}

class _Panel extends StatefulWidget {
  const _Panel();
  @override
  State<_Panel> createState() => _PanelState();
}

class _PanelState extends State<_Panel> {
  late final MockServer m = context.app.mock!;

  Widget _pick<V>(String title, Map<V, String> items, V value, ValueChanged<V> set) => Padding(
    padding: const EdgeInsets.only(bottom: 14),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Text(
          context.t(title),
          style: T.s(12, w: FontWeight.w600, color: T.muted),
        ),
        const SizedBox(height: 6),
        Segments<V>(items: items, value: value, onChanged: (v) => setState(() => set(v))),
      ],
    ),
  );

  Widget _toggle(String title, bool value, ValueChanged<bool> set) => MergeSemantics(
    child: Row(
      children: [
        Expanded(
          child: Text(context.t(title), style: T.s(13.5, w: FontWeight.w600)),
        ),
        Switch(value: value, activeTrackColor: T.brand, activeThumbColor: Colors.white, onChanged: (v) => setState(() => set(v))),
      ],
    ),
  );

  @override
  Widget build(BuildContext context) {
    final s = m.settings, user = context.app.session.user;
    final driver = user?.role == UserRole.DRIVER ? user : null;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        sheetTitle(context.t('m.title')),
        Text(
          context.t('m.desc'),
          textAlign: TextAlign.center,
          style: T.s(12.5, color: T.muted, height: 1.4),
        ),
        const SizedBox(height: 16),
        _pick('m.speed', const {1: '×1', 4: '×4'}, s.speed, (v) {
          m.advance();
          s.speed = v;
        }),
        if (driver == null) ...[
          _pick(
            'm.next',
            {
              for (final k in const ['NORMAL', 'NO_DRIVER', 'DRIVER_CANCELS']) k: context.t('m.$k'),
            },
            s.nextTrip,
            (v) => s.nextTrip = v,
          ),
          _pick('m.quote', {300: '5 ${context.t('c.min')}', 15: '15 ${context.t('c.sec')}'}, s.quoteTtlSeconds, (v) => s.quoteTtlSeconds = v),
        ] else ...[
          _pick('m.offer', {'CYCLE': context.t('m.CYCLE'), 'CASH': 'CASH', 'QR': 'QR', 'B2B': 'B2B'}, s.nextOffer, (v) => s.nextOffer = v),
          _toggle('m.autopilot', s.autopilot, (v) {
            m.advance();
            s.autopilot = v;
          }),
          const SizedBox(height: 8),
          TButton(
            context.t('m.sendOffer'),
            kind: ButtonKind.outline,
            onPressed: () {
              Navigator.of(context).pop();
              m.sendOfferNow(driver.id);
            },
          ),
          const SizedBox(height: 8),
          Row(
            children: [
              Expanded(
                child: TButton(
                  context.t('m.approve'),
                  kind: ButtonKind.outline,
                  fontSize: 12.5,
                  onPressed: () => _verify(driver.id, DriverVerification.VERIFIED),
                ),
              ),
              const SizedBox(width: 8),
              Expanded(
                child: TButton(
                  context.t('m.reject'),
                  kind: ButtonKind.danger,
                  fontSize: 12.5,
                  onPressed: () => _verify(driver.id, DriverVerification.REJECTED),
                ),
              ),
            ],
          ),
          const SizedBox(height: 8),
          InfoRow(context.t('m.telemetry'), '${m.telemetryCount}', mono: true),
        ],
        _toggle('m.offline', s.offline, m.setOffline),
        const SizedBox(height: 8),
        DropdownButtonFormField<ErrorCode?>(
          initialValue: s.nextError,
          isExpanded: true,
          dropdownColor: T.elevated,
          style: T.s(13),
          decoration: InputDecoration(labelText: context.t('m.error')),
          items: [
            DropdownMenuItem(child: Text(context.t('m.none'))),
            for (final c in ErrorCode.values)
              DropdownMenuItem(
                value: c,
                child: Text(c.name, overflow: TextOverflow.ellipsis),
              ),
          ],
          onChanged: (v) => setState(() => s.nextError = v),
        ),
        const SizedBox(height: 12),
        TButton(
          context.t('m.expire'),
          kind: ButtonKind.outline,
          onPressed: () {
            m.expireAccessTokens();
            toast(context, context.t('m.expired'));
          },
        ),
        const SizedBox(height: 8),
        TButton(
          context.t('m.reset'),
          kind: ButtonKind.danger,
          onPressed: () async {
            final session = context.app.session;
            Navigator.of(context).pop();
            m.setOffline(false);
            await session.signOut();
            m.reset();
          },
        ),
        const SizedBox(height: 8),
        TButton(context.t('c.close'), kind: ButtonKind.outline, onPressed: () => Navigator.of(context).pop()),
      ],
    );
  }

  /// Решение менеджера. Приложение узнаёт о нём обычным опросом профиля, до 15 секунд.
  void _verify(String driverId, DriverVerification v) {
    m.setVerification(driverId, v);
    Navigator.of(context).pop();
  }
}
