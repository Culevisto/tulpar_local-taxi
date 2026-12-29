import 'package:material_ui/material_ui.dart';

import '../../app_services.dart';
import '../../core/network/api_exception.dart';
import '../../core/theme/tokens.dart';
import '../../core/util/format.dart';
import '../../core/widgets/kit.dart';
import '../trips/trip_models.dart';
import '../trips/trip_sheets.dart';

/// Водитель подтверждает, что получил наличные.
Future<void> openCashSheet(BuildContext context, TripDto trip) => openSheet<void>(context, (_) => _CashSheet(trip));

class _CashSheet extends StatefulWidget {
  const _CashSheet(this.trip);
  final TripDto trip;
  @override
  State<_CashSheet> createState() => _CashSheetState();
}

class _CashSheetState extends State<_CashSheet> {
  Object? _error;

  Future<void> _confirm() async {
    final done = context.t('d.commission');
    try {
      final commission = await context.app.payments.confirmCash(widget.trip.id);
      if (!mounted) return;
      toast(context, '$done ${formatMoney(commission, currency: widget.trip.currency)}');
      Navigator.of(context).pop();
    } catch (e) {
      if (mounted) setState(() => _error = e);
    }
  }

  @override
  Widget build(BuildContext context) {
    final e = _error;
    final money = formatMoney(widget.trip.fareMinor, currency: widget.trip.currency);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        sheetTitle(context.t('d.cash')),
        Text(
          money,
          textAlign: TextAlign.center,
          style: T.mono(32, color: T.brand),
        ),
        const SizedBox(height: 16),
        if (e != null) ...[Notice(errorText(context, e)), const SizedBox(height: 12)],
        TButton(
          '${context.t('d.cashOk')} $money',
          kind: ButtonKind.success,
          height: 56,
          onPressed: e is ApiException && e.code == ErrorCode.INVALID_TRIP_TRANSITION ? null : _confirm,
        ),
        const SizedBox(height: 8),
        TButton(context.t('c.close'), kind: ButtonKind.outline, onPressed: () => Navigator.of(context).pop()),
      ],
    );
  }
}
