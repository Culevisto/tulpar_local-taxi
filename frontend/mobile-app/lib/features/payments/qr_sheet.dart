import 'package:material_ui/material_ui.dart';
import 'package:qr_flutter/qr_flutter.dart';

import '../../app_services.dart';
import '../../core/models/enums.dart';
import '../../core/theme/tokens.dart';
import '../../core/util/format.dart';
import '../../core/widgets/kit.dart';
import '../trips/trip_sheets.dart';
import 'payments_api.dart';

/// Возвращает true, если оплата прошла.
Future<bool> openQrSheet(BuildContext context, String tripId) async => await openSheet<bool>(context, (_) => _QrSheet(tripId)) ?? false;

class _QrSheet extends StatefulWidget {
  const _QrSheet(this.tripId);
  final String tripId;
  @override
  State<_QrSheet> createState() => _QrSheetState();
}

class _QrSheetState extends State<_QrSheet> {
  QrIntent? _intent;
  Object? _error;
  bool _failed = false;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    setState(() {
      _intent = null;
      _error = null;
      _failed = false;
    });
    try {
      final i = await context.app.payments.qrIntent(widget.tripId);
      if (mounted) setState(() => _intent = i);
    } catch (e) {
      if (mounted) setState(() => _error = e);
    }
  }

  Future<void> _confirm(bool success) async {
    try {
      final status = await context.app.payments.mockConfirm(_intent!.paymentId, success: success);
      if (!mounted) return;
      if (status == PaymentStatus.PAID) {
        toast(context, context.t('q.paid'));
        Navigator.of(context).pop(true);
      } else {
        setState(() => _failed = true);
      }
    } catch (e) {
      if (mounted) setState(() => _error = e);
    }
  }

  @override
  Widget build(BuildContext context) {
    final i = _intent, testPay = context.app.config.mockPaymentAllowed;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        sheetTitle(context.t('q.title')),
        Text(
          context.t('q.sub'),
          textAlign: TextAlign.center,
          style: T.s(13, color: T.muted),
        ),
        const SizedBox(height: 16),
        if (_error != null) ...[
          Notice(errorText(context, _error!)),
          const SizedBox(height: 12),
          TButton(context.t('q.renew'), onPressed: _load),
        ] else if (_failed) ...[
          Notice(context.t('q.failed')),
          const SizedBox(height: 12),
          TButton(context.t('q.renew'), onPressed: _load),
        ] else if (i == null)
          const SizedBox(height: 190, child: Loading())
        else
          Countdown(i.expiresAt, (context, left) {
            if (left == 0) {
              return Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Notice(context.t('q.expired'), color: T.warning),
                  const SizedBox(height: 12),
                  TButton(context.t('q.renew'), onPressed: _load),
                ],
              );
            }
            return Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Center(
                  child: Container(
                    padding: const EdgeInsets.all(8),
                    decoration: BoxDecoration(color: Colors.white, borderRadius: BorderRadius.circular(12)),
                    child: QrImageView(data: i.qrPayload, size: 170, padding: EdgeInsets.zero, semanticsLabel: 'QR'),
                  ),
                ),
                const SizedBox(height: 12),
                Text(
                  formatMoney(i.amountMinor, currency: i.currency),
                  textAlign: TextAlign.center,
                  style: T.mono(24, color: T.brand),
                ),
                Text(
                  '${context.t('q.valid')} ${formatMMSS(left)}',
                  textAlign: TextAlign.center,
                  style: T.s(12, color: T.muted),
                ),
                const SizedBox(height: 16),
                if (testPay) ...[
                  TButton(context.t('q.ok'), onPressed: () => _confirm(true)),
                  const SizedBox(height: 8),
                  TButton(context.t('q.fail'), kind: ButtonKind.danger, onPressed: () => _confirm(false)),
                ] else
                  Text(
                    context.t('q.waiting'),
                    textAlign: TextAlign.center,
                    style: T.s(13, color: T.muted),
                  ),
              ],
            );
          }),
        const SizedBox(height: 8),
        TButton(context.t('c.close'), kind: ButtonKind.outline, onPressed: () => Navigator.of(context).pop(false)),
      ],
    );
  }
}
