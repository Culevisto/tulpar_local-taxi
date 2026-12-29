import 'package:clock/clock.dart';
import 'package:material_ui/material_ui.dart';

import '../../app_services.dart';
import '../../core/models/enums.dart';
import '../../core/theme/tokens.dart';
import '../../core/util/format.dart';
import '../../core/widgets/kit.dart';
import '../trips/trip_details_screen.dart';
import 'driver_models.dart';

/// Баланс комиссии, итоги дня и журнал.
class EarningsView extends StatefulWidget {
  const EarningsView({super.key});
  @override
  State<EarningsView> createState() => EarningsViewState();
}

class EarningsViewState extends State<EarningsView> {
  LedgerSummary? _summary;
  List<LedgerEntry> _items = [];
  String? _cursor;
  bool _hasNext = false;
  int _days = 0;
  Object? _error;
  int _request = 0;

  /// Начало периода. Фиксируем при перезагрузке, чтобы курсор страниц не съехал.
  DateTime? _from;

  @override
  void initState() {
    super.initState();
    reload();
  }

  Future<void> reload() {
    _from = _days == 0 ? null : clock.now().subtract(Duration(days: _days));
    return _load(reset: true);
  }

  Future<void> _load({required bool reset}) async {
    final mine = ++_request;
    if (_error != null) setState(() => _error = null);
    try {
      final (summary, page) = await context.app.driver.ledger(cursor: reset ? null : _cursor, from: _from);
      if (!mounted || mine != _request) return;
      setState(() {
        _summary = summary;
        _items = [if (!reset) ..._items, ...page.items];
        _cursor = page.nextCursor;
        _hasNext = page.hasNext;
      });
    } catch (e) {
      if (mounted && mine == _request) setState(() => _error = e);
    }
  }

  @override
  Widget build(BuildContext context) {
    final s = _summary;
    return RefreshIndicator(
      color: T.brand,
      onRefresh: reload,
      child: ListView(
        physics: const AlwaysScrollableScrollPhysics(),
        padding: const EdgeInsets.all(16),
        children: [
          Text(context.t('nav.earnings'), style: T.s(22, w: FontWeight.w700)),
          const SizedBox(height: 12),
          if (s == null)
            _error == null ? const Padding(padding: EdgeInsets.all(40), child: Loading()) : LoadFailed(_error!, reload)
          else ...[
            TCard(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    context.t('e.balance'),
                    style: T.s(12.5, w: FontWeight.w600, color: T.muted),
                  ),
                  const SizedBox(height: 4),
                  Text(
                    formatMoney(s.balanceMinor, currency: s.currency),
                    style: T.mono(26, color: s.balanceMinor < 0 ? T.warning : T.success),
                  ),
                  if (s.balanceMinor != 0) Text(context.t(s.balanceMinor < 0 ? 'e.debt' : 'e.credit'), style: T.s(12, color: T.muted, height: 1.4)),
                ],
              ),
            ),
            const SizedBox(height: 16),
            Text(
              context.t('e.today'),
              style: T.s(13, w: FontWeight.w700, color: T.muted),
            ),
            const SizedBox(height: 8),
            IntrinsicHeight(
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  _tile('e.trips', '${s.trips}'),
                  const SizedBox(width: 8),
                  _tile('e.earned', formatMoney(s.earningsMinor, currency: s.currency), color: s.earningsMinor < 0 ? T.warning : T.success),
                  const SizedBox(width: 8),
                  _tile('e.fee', formatMoney(s.commissionMinor, currency: s.currency)),
                ],
              ),
            ),
            const SizedBox(height: 8),
            Text(context.t('e.earnedHint'), style: T.s(12, color: T.muted, height: 1.4)),
            const SizedBox(height: 20),
            Text(
              context.t('e.ledger'),
              style: T.s(13, w: FontWeight.w700, color: T.muted),
            ),
            const SizedBox(height: 8),
            Segments<int>(
              items: {0: context.t('h.all'), 7: context.t('e.7d'), 30: context.t('e.30d')},
              value: _days,
              onChanged: (v) {
                setState(() => _days = v);
                reload();
              },
            ),
            const SizedBox(height: 10),
            if (_items.isEmpty)
              Padding(
                padding: const EdgeInsets.all(24),
                child: Text(
                  context.t('e.empty'),
                  textAlign: TextAlign.center,
                  style: T.s(13.5, color: T.muted),
                ),
              ),
            for (final e in _items) Padding(padding: const EdgeInsets.only(bottom: 8), child: _LedgerCard(e, s.currency)),
            if (_error != null) Notice(errorText(context, _error!)),
            if (_hasNext) TButton(context.t('c.loadMore'), kind: ButtonKind.outline, onPressed: () => _load(reset: false)),
          ],
        ],
      ),
    );
  }

  Widget _tile(String key, String value, {Color color = T.text}) => Expanded(
    child: TCard(
      padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 12),
      child: Column(
        children: [
          Text(
            context.t(key),
            textAlign: TextAlign.center,
            style: T.s(11.5, color: T.muted),
          ),
          const SizedBox(height: 4),
          Text(
            value,
            textAlign: TextAlign.center,
            style: T.mono(14, color: color),
          ),
        ],
      ),
    ),
  );
}

class _LedgerCard extends StatelessWidget {
  const _LedgerCard(this.e, this.currency);
  final LedgerEntry e;
  final String currency;
  @override
  Widget build(BuildContext context) {
    final color = switch (e.type) {
      LedgerEntryType.CASH_COMMISSION_DEBIT => T.warning,
      LedgerEntryType.QR_TRIP_CREDIT => T.accent,
      LedgerEntryType.B2B_TRIP_CREDIT => T.success,
      _ => T.muted,
    };
    final amount = e.amountMinor, trip = e.tripId, fare = e.fareMinor, rate = e.ratePercent;
    return TCard(
      onTap: trip == null ? null : () => Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => TripDetailsScreen(tripId: trip, isDriver: true))),
      child: Row(
        children: [
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                if (e.type != null) Pill(context.t('ledger.${e.type!.name}'), color: color, filled: true),
                if (e.createdAt != null)
                  Padding(
                    padding: const EdgeInsets.only(top: 6),
                    child: Text(formatDateTime(e.createdAt!, context.lang), style: T.s(12, color: T.muted)),
                  ),
                if (fare != null)
                  Text(
                    [
                      '${context.t('e.fare')} ${formatMoney(fare, currency: currency)}',
                      if (rate != null) '${context.t('e.fee')} ${rate.toString().replaceFirst(RegExp(r'\.0$'), '')}%',
                    ].join(' · '),
                    style: T.s(12, color: T.muted),
                  ),
              ],
            ),
          ),
          Text(
            formatMoney(amount, currency: currency, sign: true),
            style: T.mono(14, color: amount < 0 ? T.warning : T.success),
          ),
        ],
      ),
    );
  }
}
