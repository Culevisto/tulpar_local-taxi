import 'package:flutter/services.dart';
import 'package:lucide_icons_flutter/lucide_icons.dart';
import 'package:material_ui/material_ui.dart';

import '../../app_services.dart';
import '../../core/models/enums.dart';
import '../../core/network/api_exception.dart';
import '../../core/theme/tokens.dart';
import '../../core/widgets/kit.dart';
import 'driver_controller.dart';
import 'driver_models.dart';

/// Анкета водителя. Показывается вместо карты, пока водителя не проверили, и открывается из профиля для правки.
class DriverOnboardingView extends StatelessWidget {
  const DriverOnboardingView({super.key, required this.driver});
  final DriverController driver;

  @override
  Widget build(BuildContext context) {
    final p = driver.profile!;
    final (key, color) = switch (p.verification) {
      DriverVerification.UNSUBMITTED => ('unsub', T.accent),
      DriverVerification.PENDING_VERIFICATION => ('pend', T.warning),
      DriverVerification.REJECTED => ('rej', T.danger),
      DriverVerification.SUSPENDED => ('sus', T.danger),
      DriverVerification.VERIFIED => ('car', T.warning),
    };
    return RefreshIndicator(
      color: T.brand,
      onRefresh: driver.refresh,
      child: ListView(
        physics: const AlwaysScrollableScrollPhysics(),
        padding: const EdgeInsets.all(20),
        children: [
          Text(context.t('d.onboard'), style: T.s(22, w: FontWeight.w700)),
          const SizedBox(height: 14),
          Notice([?p.rejectionReason, context.t('d.$key')].join('\n'), title: context.t('d.${key}Title'), color: color, icon: LucideIcons.triangleAlert),
          if (p.verification != DriverVerification.SUSPENDED) ...[const SizedBox(height: 16), DriverForm(driver: driver)],
          const SizedBox(height: 40),
        ],
      ),
    );
  }
}

class DriverForm extends StatefulWidget {
  const DriverForm({super.key, required this.driver, this.onDone});
  final DriverController driver;
  final VoidCallback? onDone;
  @override
  State<DriverForm> createState() => _DriverFormState();
}

class _DriverFormState extends State<DriverForm> {
  late final DriverVehicle? _v = widget.driver.profile?.vehicle;
  late final Map<String, TextEditingController> _c = {
    'make': TextEditingController(text: _v?.make),
    'model': TextEditingController(text: _v?.model),
    'year': TextEditingController(text: _v?.year.toString()),
    'color': TextEditingController(text: _v?.color),
    'plateNumber': TextEditingController(text: _v?.plateNumber),
    'licenseNumber': TextEditingController(text: widget.driver.profile?.licenseNumber),
  };
  late CarClass _class = _v?.carClass ?? CarClass.COMFORT;
  bool _checked = false;
  Object? _error;

  @override
  void dispose() {
    for (final c in _c.values) {
      c.dispose();
    }
    super.dispose();
  }

  /// Пределы длины из UpsertProfileRequest.
  static const _limits = {'make': 64, 'model': 64, 'year': 4, 'color': 40, 'plateNumber': 32, 'licenseNumber': 64};

  String _text(String f) => _c[f]!.text.trim();

  /// Ошибка под полем: сначала своя проверка, затем fieldErrors сервера.
  String? _errorOf(String f) {
    if (_checked) {
      if (_text(f).isEmpty) return context.t('auth.required');
      final year = int.tryParse(_text('year')) ?? 0;
      if (f == 'year' && (year < 1990 || year > 2035)) return context.t('d.badYear');
    }
    final e = _error;
    return e is ApiException ? e.fieldMessage(f) : null;
  }

  Future<void> _submit() async {
    setState(() {
      _checked = true;
      _error = null;
    });
    if (_c.keys.any((f) => _errorOf(f) != null)) return;
    final app = context.app, done = context.t('d.submitted');
    try {
      final saved = await app.driver.submitProfile(
        licenseNumber: _text('licenseNumber'),
        vehicle: VehicleForm(
          make: _text('make'),
          model: _text('model'),
          year: int.parse(_text('year')),
          color: _text('color'),
          plateNumber: _text('plateNumber'),
          carClass: _class,
        ),
      );
      widget.driver.adopt(saved);
      if (!mounted) return;
      toast(context, done);
      setState(() => _checked = false);
      widget.onDone?.call();
    } catch (e) {
      if (mounted) setState(() => _error = e);
    }
  }

  Widget _field(String f, String label, {bool mono = false, TextInputType? keyboard, TextCapitalization caps = TextCapitalization.words}) => Padding(
    padding: const EdgeInsets.only(bottom: 12),
    child: TextField(
      controller: _c[f],
      keyboardType: keyboard,
      textCapitalization: caps,
      inputFormatters: [LengthLimitingTextInputFormatter(_limits[f])],
      onChanged: (_) => setState(() {}),
      style: mono ? T.mono(15) : T.s(15),
      decoration: InputDecoration(labelText: context.t(label), errorText: _errorOf(f)),
    ),
  );

  @override
  Widget build(BuildContext context) {
    final e = _error;
    final shownUnderFields = e is ApiException && _c.keys.any((f) => e.fieldMessage(f) != null);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        _field('make', 'd.make'),
        _field('model', 'd.model'),
        Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Expanded(child: _field('year', 'd.year', mono: true, keyboard: TextInputType.number)),
            const SizedBox(width: 10),
            Expanded(child: _field('color', 'd.color')),
          ],
        ),
        _field('plateNumber', 'd.plate', mono: true, caps: TextCapitalization.characters),
        _field('licenseNumber', 'd.license', mono: true, caps: TextCapitalization.characters),
        Text(
          context.t('d.class'),
          style: T.s(12, w: FontWeight.w600, color: T.muted),
        ),
        const SizedBox(height: 6),
        Segments<CarClass>(items: {for (final c in CarClass.values) c: c.name}, value: _class, onChanged: (c) => setState(() => _class = c)),
        const SizedBox(height: 14),
        if (e != null) ...[Notice(shownUnderFields ? context.t('err.VALIDATION_ERROR') : errorText(context, e)), const SizedBox(height: 12)],
        Text(context.t('d.warn'), style: T.s(12, color: T.muted, height: 1.4)),
        const SizedBox(height: 12),
        TButton(context.t('d.submit'), height: 56, onPressed: _submit),
      ],
    );
  }
}
