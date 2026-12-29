import 'package:material_ui/material_ui.dart';

import '../../app_services.dart';
import '../../core/models/enums.dart';
import '../../core/theme/tokens.dart';
import '../../core/util/format.dart';
import '../../core/widgets/kit.dart';
import 'trip_details_screen.dart';
import 'trip_models.dart';

/// История с фильтром по статусу и догрузкой по курсору. Одна для обеих ролей.
class HistoryView extends StatefulWidget {
  const HistoryView({super.key, required this.isDriver});
  final bool isDriver;
  @override
  State<HistoryView> createState() => HistoryViewState();
}

class HistoryViewState extends State<HistoryView> {
  TripStatus? _filter;
  List<TripSummary>? _items;
  String? _cursor;
  bool _hasNext = false;
  Object? _error;
  int _request = 0;

  @override
  void initState() {
    super.initState();
    reload();
  }

  Future<void> reload() => _load(reset: true);

  Future<void> _load({required bool reset}) async {
    final mine = ++_request;
    if (_error != null) setState(() => _error = null);
    try {
      final page = await context.app.trips.history(status: _filter, cursor: reset ? null : _cursor);
      if (!mounted || mine != _request) return;
      setState(() {
        _items = [if (!reset) ...?_items, ...page.items];
        _cursor = page.nextCursor;
        _hasNext = page.hasNext;
      });
    } catch (e) {
      if (mounted && mine == _request) setState(() => _error = e);
    }
  }

  void _setFilter(TripStatus? s) {
    setState(() {
      _filter = s;
      _items = null;
    });
    reload();
  }

  @override
  Widget build(BuildContext context) {
    final items = _items;
    return RefreshIndicator(
      color: T.brand,
      onRefresh: reload,
      child: ListView(
        physics: const AlwaysScrollableScrollPhysics(),
        padding: const EdgeInsets.all(16),
        children: [
          Text(context.t(widget.isDriver ? 'nav.history' : 'nav.trips'), style: T.s(22, w: FontWeight.w700)),
          const SizedBox(height: 12),
          Wrap(
            spacing: 6,
            runSpacing: 6,
            children: [
              for (final s in [null, TripStatus.COMPLETED, TripStatus.CANCELLED, if (!widget.isDriver) TripStatus.NO_DRIVER_FOUND])
                Semantics(
                  selected: _filter == s,
                  button: true,
                  child: Pill(
                    s == null ? context.t('h.all') : context.t('status.${s.name}'),
                    color: _filter == s ? T.brand : T.text,
                    onTap: () => _setFilter(s),
                  ),
                ),
            ],
          ),
          const SizedBox(height: 14),
          if (items == null)
            _error == null ? const Padding(padding: EdgeInsets.all(40), child: Loading()) : LoadFailed(_error!, reload)
          else if (items.isEmpty)
            Padding(
              padding: const EdgeInsets.all(40),
              child: Text(
                context.t(_filter == null ? 'h.empty' : 'h.emptyFilter'),
                textAlign: TextAlign.center,
                style: T.s(14, color: T.muted),
              ),
            )
          else ...[
            for (final t in items)
              Padding(
                padding: const EdgeInsets.only(bottom: 8),
                child: _TripCard(t, isDriver: widget.isDriver),
              ),
            if (_error != null) Notice(errorText(context, _error!)),
            if (_hasNext) TButton(context.t('c.loadMore'), kind: ButtonKind.outline, onPressed: () => _load(reset: false)),
          ],
        ],
      ),
    );
  }
}

Color statusColor(TripStatus s) => switch (s) {
  TripStatus.COMPLETED => T.success,
  TripStatus.CANCELLED => T.danger,
  TripStatus.NO_DRIVER_FOUND => T.warning,
  _ => T.brand,
};

class _TripCard extends StatelessWidget {
  const _TripCard(this.t, {required this.isDriver});
  final TripSummary t;
  final bool isDriver;
  @override
  Widget build(BuildContext context) => TCard(
    onTap: () => Navigator.of(context).push(
      MaterialPageRoute<void>(
        builder: (_) => TripDetailsScreen(tripId: t.id, isDriver: isDriver),
      ),
    ),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Row(
          children: [
            Expanded(
              child: Text(t.createdAt == null ? '' : formatDateTime(t.createdAt!, context.lang), style: T.s(12, color: T.muted)),
            ),
            Text(
              context.t('status.${t.status.name}'),
              style: T.s(12, w: FontWeight.w700, color: statusColor(t.status)),
            ),
          ],
        ),
        const SizedBox(height: 6),
        Text('${t.pickupAddress} → ${t.dropoffAddress}', style: T.s(14, w: FontWeight.w600, height: 1.3)),
        const SizedBox(height: 6),
        Row(
          children: [
            Text(
              formatMoney(t.fareMinor, currency: t.currency),
              style: T.mono(13, color: T.brand),
            ),
            const Spacer(),
            if (t.orderType == OrderType.B2B_BATCH) Pill('B2B', color: T.accent, filled: true),
            if (t.carClass != null)
              Padding(
                padding: const EdgeInsets.only(left: 8),
                child: Text(
                  t.carClass!.name,
                  style: T.s(11, w: FontWeight.w600, color: T.muted),
                ),
              ),
          ],
        ),
      ],
    ),
  );
}
