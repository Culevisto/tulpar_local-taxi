import 'package:lucide_icons_flutter/lucide_icons.dart';
import 'package:material_ui/material_ui.dart';

import '../../app_services.dart';
import '../../core/models/enums.dart';
import '../../core/theme/tokens.dart';
import '../../core/util/format.dart';
import '../../core/widgets/kit.dart';
import '../payments/cash_sheet.dart';
import '../payments/qr_sheet.dart';
import 'commuter_trip_view.dart';
import 'history_view.dart';
import 'trip_models.dart';
import 'trip_sheets.dart';

/// Поездка из истории: чек, доплата, оценка и жалоба.
class TripDetailsScreen extends StatefulWidget {
  const TripDetailsScreen({super.key, required this.tripId, required this.isDriver});
  final String tripId;
  final bool isDriver;
  @override
  State<TripDetailsScreen> createState() => _TripDetailsScreenState();
}

class _TripDetailsScreenState extends State<TripDetailsScreen> {
  TripDto? _trip;
  Object? _error;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    if (_error != null) setState(() => _error = null);
    try {
      final t = await context.app.trips.byId(widget.tripId);
      if (mounted) setState(() => _trip = t);
    } catch (e) {
      if (mounted) setState(() => _error = e);
    }
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: Text(context.t('h.details'))),
    body: _trip == null ? (_error == null ? const Loading() : LoadFailed(_error!, _load)) : _content(context, _trip!),
  );

  Widget _content(BuildContext context, TripDto t) {
    final other = widget.isDriver ? t.commuter : t.driver;
    final done = t.status == TripStatus.COMPLETED;
    final unpaid = done && t.paymentStatus != null && t.paymentStatus != PaymentStatus.PAID && t.paymentStatus != PaymentStatus.REFUNDED;
    return ListView(
      padding: const EdgeInsets.fromLTRB(16, 4, 16, 32),
      children: [
        Text(
          context.t('status.${t.status.name}'),
          style: T.s(17, w: FontWeight.w700, color: statusColor(t.status)),
        ),
        const SizedBox(height: 10),
        TripSummaryCard(t, forDriver: widget.isDriver),
        const SizedBox(height: 10),
        TCard(
          child: Column(
            children: [
              InfoRow(context.t('h.id'), t.id, mono: true),
              if (t.createdAt != null) InfoRow(context.t('h.created'), formatDateTime(t.createdAt!, context.lang)),
              if (t.completedAt != null) InfoRow(context.t('h.completed'), formatDateTime(t.completedAt!, context.lang)),
              if (t.cancelledAt != null) InfoRow(context.t('h.cancelled'), formatDateTime(t.cancelledAt!, context.lang)),
              if (t.carClass != null) InfoRow(context.t('h.class'), t.carClass!.name),
              if (other != null && other.name.isNotEmpty) InfoRow(context.t(widget.isDriver ? 'h.commuter' : 'h.driver'), other.name),
              if (other?.vehicle?.plate != null) InfoRow(context.t('d.plate'), other!.vehicle!.plate!, mono: true),
            ],
          ),
        ),
        const SizedBox(height: 16),
        if (unpaid && widget.isDriver && t.paymentMethod == PaymentMethod.CASH) ...[
          TButton(
            context.t('d.cash'),
            icon: LucideIcons.wallet,
            kind: ButtonKind.success,
            onPressed: () async {
              await openCashSheet(context, t);
              await _load();
            },
          ),
          const SizedBox(height: 8),
        ],
        if (!widget.isDriver && t.canPayByQr) ...[
          TButton(
            context.t('a.payQr'),
            icon: LucideIcons.qrCode,
            onPressed: () async {
              if (await openQrSheet(context, t.id)) await _load();
            },
          ),
          const SizedBox(height: 8),
        ],
        if (t.canRate) ...[
          TButton(
            context.t(widget.isDriver ? 'r.rateCommuter' : 'r.rate'),
            icon: LucideIcons.star,
            kind: ButtonKind.outline,
            onPressed: () async {
              if (await openRateSheet(context, t)) await _load();
            },
          ),
          const SizedBox(height: 8),
        ],
        TButton(context.t('r.report'), icon: LucideIcons.flag, kind: ButtonKind.outline, onPressed: () => openRateSheet(context, t, report: true)),
      ],
    );
  }
}
