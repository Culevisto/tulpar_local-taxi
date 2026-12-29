import 'dart:async';

import 'package:flutter/services.dart';
import 'package:lucide_icons_flutter/lucide_icons.dart';
import 'package:material_ui/material_ui.dart';

import '../../app_services.dart';
import '../../core/models/enums.dart';
import '../../core/network/api_exception.dart';
import '../../core/theme/tokens.dart';
import '../../core/util/format.dart';
import '../../core/util/geo.dart';
import '../../core/widgets/kit.dart';
import '../geo/address_picker.dart';
import '../geo/geo_models.dart';
import '../geo/tulpar_map.dart';
import '../trips/trip_controller.dart';
import 'booking_controller.dart';
import 'pricing_models.dart';

IconData carIcon(CarClass c) => switch (c) {
  CarClass.ECONOMY => LucideIcons.car,
  CarClass.COMFORT => LucideIcons.shieldCheck,
  CarClass.BUSINESS => LucideIcons.award,
  CarClass.MINIVAN => LucideIcons.truck,
};

/// Экран заказа: карта сверху, панель снизу.
class BookingView extends StatefulWidget {
  const BookingView({super.key, required this.booking, required this.trips});
  final BookingController booking;
  final TripController trips;
  @override
  State<BookingView> createState() => _BookingViewState();
}

class _BookingViewState extends State<BookingView> {
  final _comment = TextEditingController();
  List<EntryPoint> _gates = const [];
  GeoPoint? _gatesAround;
  String? _gatesLang;

  BookingController get b => widget.booking;

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    // Названия точек входа приходят на языке приложения.
    if (_gatesLang != context.lang) {
      _gatesLang = context.lang;
      _loadGates(_gatesAround ?? b.stops.first.place?.point ?? GeoPoint.center);
    }
  }

  @override
  void dispose() {
    _comment.dispose();
    super.dispose();
  }

  Future<void> _loadGates(GeoPoint around) async {
    _gatesAround = around;
    try {
      final r = await context.app.geo.nearby(around, radiusMeters: 2000);
      if (mounted && _gatesAround == around) setState(() => _gates = r);
    } catch (_) {
      // Это подсказка: без неё адрес можно найти поиском.
    }
  }

  Future<void> _choose(int i) async {
    final title = i == 0 ? 'b.pickup' : (i == b.stops.length - 1 ? 'b.dropoff' : 'b.stop');
    final a = await AddressPicker.open(context, title: context.t(title), near: b.stops.first.place?.point);
    if (a == null) return;
    b.setPlace(i, a);
    if (i == 0) unawaited(_loadGates(a.point));
  }

  Future<void> _confirm() => guard(context, () async {
    try {
      final trip = await b.confirm(_comment.text);
      _comment.clear();
      widget.trips.adopt(trip);
    } on ApiException catch (e) {
      if (e.code == ErrorCode.ACTIVE_TRIP_ALREADY_EXISTS) unawaited(widget.trips.refresh());
      rethrow;
    }
  });

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: b,
    builder: (context, _) {
      final chosen = [
        for (final s in b.stops)
          if (s.place != null) s.place!,
      ];
      final route = decodePolyline(b.quote?.routePolyline) ?? [for (final a in chosen) a.point];
      final pickup = b.stops.first.place;
      return Column(
        children: [
          Expanded(
            flex: 36,
            child: TulparMap(
              route: route,
              pins: [
                for (final g in _gates)
                  if (!chosen.any((a) => a.entryPointId == g.id)) MapPin(g.point, label: g.name, onTap: () => b.setPlace(0, PickedAddress.entry(g))),
                for (final (i, s) in b.stops.indexed)
                  if (s.place != null)
                    MapPin(s.place!.point, color: i == 0 ? T.accent : T.brand, active: true, label: [s.place!.address, ?s.place!.barrierCode].join(' • ')),
              ],
            ),
          ),
          Expanded(
            flex: 64,
            child: DecoratedBox(
              decoration: const BoxDecoration(
                color: T.surface,
                border: Border(top: BorderSide(color: T.border)),
              ),
              child: Column(
                children: [
                  Expanded(
                    child: ListView(
                      padding: const EdgeInsets.all(16),
                      children: [
                        Segments<OrderType>(
                          items: const {OrderType.SINGLE: 'SINGLE', OrderType.B2B_BATCH: 'B2B_BATCH'},
                          value: b.orderType,
                          onChanged: b.setOrderType,
                        ),
                        const SizedBox(height: 12),
                        if (b.needsOrganization)
                          Notice(context.t('b.noOrg'), title: context.t('b.noOrgTitle'), color: T.warning, icon: LucideIcons.building2)
                        else ...[
                          if (b.orderType == OrderType.B2B_BATCH) ...[
                            Notice('ORGANIZATION_INVOICE', title: b.user.organization!.name, color: T.accent, icon: LucideIcons.building2),
                            const SizedBox(height: 10),
                          ],
                          for (final (i, s) in b.stops.indexed) _stopRow(i, s),
                          if (b.canAddStop)
                            Align(
                              alignment: Alignment.centerLeft,
                              child: TextButton.icon(
                                onPressed: b.addStop,
                                icon: const Icon(LucideIcons.plus, size: 16, color: T.brand),
                                label: Text(
                                  context.t('b.addStop'),
                                  style: T.s(13, w: FontWeight.w600, color: T.brand),
                                ),
                              ),
                            ),
                          if (_gates.isNotEmpty) _gateChips(pickup),
                          const SizedBox(height: 12),
                          ..._priceBlock(context),
                        ],
                      ],
                    ),
                  ),
                  if (b.quote != null && b.selected != null && b.error == null) _confirmBar(b.quote!, b.selected!),
                ],
              ),
            ),
          ),
        ],
      );
    },
  );

  Widget _stopRow(int i, DraftStop s) {
    final last = i == b.stops.length - 1, middle = i > 0 && !last;
    final name = context.t(i == 0 ? 'b.pickup' : (last ? 'b.dropoff' : 'b.stop'));
    return Padding(
      padding: const EdgeInsets.only(bottom: 8),
      child: TCard(
        color: T.elevated,
        padding: const EdgeInsets.fromLTRB(12, 10, 12, 10),
        onTap: () => _choose(i),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Row(
              children: [
                Icon(i == 0 ? LucideIcons.navigation : (last ? LucideIcons.search : LucideIcons.mapPin), size: 17, color: i == 0 ? T.accent : T.brand),
                const SizedBox(width: 10),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(name, style: T.s(11, color: T.muted)),
                      Text(
                        s.place?.address ?? context.t(i == 0 ? 'b.whereFrom' : 'b.whereTo'),
                        maxLines: 2,
                        overflow: TextOverflow.ellipsis,
                        style: T.s(14, w: FontWeight.w600, color: s.place == null ? T.muted : T.text),
                      ),
                    ],
                  ),
                ),
                if (s.place?.barrierCode != null) Text(s.place!.barrierCode!, style: T.mono(12, color: T.accent)),
                if (middle && b.canRemoveStop)
                  IconButton(
                    onPressed: () => b.removeStop(i),
                    tooltip: context.t('b.removeStop'),
                    icon: const Icon(LucideIcons.x, size: 18, color: T.muted),
                  ),
              ],
            ),
            if (middle)
              Padding(
                padding: const EdgeInsets.only(top: 8),
                child: Segments<StopType>(
                  items: {StopType.WAYPOINT_PICKUP: context.t('b.wpPickup'), StopType.WAYPOINT_DROPOFF: context.t('b.wpDropoff')},
                  value: s.type,
                  onChanged: (t) => b.setWaypointType(i, t),
                ),
              ),
          ],
        ),
      ),
    );
  }

  Widget _gateChips(PickedAddress? pickup) => SizedBox(
    height: 40,
    child: ListView.separated(
      scrollDirection: Axis.horizontal,
      itemCount: _gates.length,
      separatorBuilder: (_, _) => const SizedBox(width: 6),
      itemBuilder: (context, i) {
        final g = _gates[i], on = pickup?.entryPointId == g.id;
        return Material(
          color: on ? T.accent.withValues(alpha: 0.15) : T.elevated,
          shape: StadiumBorder(side: BorderSide(color: on ? T.accent : T.border)),
          child: InkWell(
            customBorder: const StadiumBorder(),
            onTap: () => b.setPlace(0, PickedAddress.entry(g)),
            child: Padding(
              padding: const EdgeInsets.symmetric(horizontal: 12),
              child: Center(
                child: Text.rich(
                  TextSpan(
                    text: g.name,
                    children: [
                      if (g.barrierCode != null)
                        TextSpan(
                          text: '  ${g.barrierCode}',
                          style: T.mono(11, color: on ? T.accent : T.muted),
                        ),
                    ],
                  ),
                  style: T.s(11.5, w: FontWeight.w600, color: on ? T.accent : T.muted),
                ),
              ),
            ),
          ),
        );
      },
    ),
  );

  List<Widget> _priceBlock(BuildContext context) {
    final q = b.quote, picked = b.selected;
    return [
      if (!b.complete)
        Text(context.t(b.orderType == OrderType.SINGLE ? 'b.choose' : 'b.chooseStops'), style: T.s(13, color: T.muted, height: 1.4))
      else if (b.error != null) ...[
        Notice(errorText(context, b.error!)),
        const SizedBox(height: 8),
        TButton(context.t('c.retry'), kind: ButtonKind.outline, onPressed: b.refreshQuote),
      ] else if (q == null)
        const Padding(padding: EdgeInsets.all(20), child: Loading())
      else ...[
        SizedBox(
          height: 96,
          child: ListView.separated(
            scrollDirection: Axis.horizontal,
            itemCount: q.quotes.length,
            separatorBuilder: (_, _) => const SizedBox(width: 8),
            itemBuilder: (_, i) => _ClassCard(q.quotes[i], selected: q.quotes[i] == picked, onTap: () => b.setCarClass(q.quotes[i].carClass)),
          ),
        ),
        const SizedBox(height: 8),
        Text(
          [
            formatDistance(q.distanceMeters, context.t('c.m'), context.t('c.km')),
            '${minutesUp(q.durationSeconds)} ${context.t('c.min')}',
            if (q.congestion != null) context.t('cong.${q.congestion!.name}'),
            if (q.trafficSource != null) context.t('traffic.${q.trafficSource!.name}'),
          ].join(' · '),
          style: T.s(12, color: T.muted),
        ),
        if (isStraightLine(q.routePolyline, b.stops.length))
          Padding(
            padding: const EdgeInsets.only(top: 4),
            child: Text(context.t('b.straightLine'), style: T.s(12, color: T.muted, height: 1.35)),
          ),
        if (picked?.driversNearby == 0)
          Padding(
            padding: const EdgeInsets.only(top: 8),
            child: Notice(context.t('b.noCarsHint'), color: T.warning, icon: LucideIcons.car),
          ),
      ],
      const SizedBox(height: 12),
      _womenToggle(),
      const SizedBox(height: 10),
      if (b.orderType == OrderType.SINGLE) ...[
        Text(
          context.t('b.payment'),
          style: T.s(12, w: FontWeight.w600, color: T.muted),
        ),
        const SizedBox(height: 6),
        Segments<PaymentMethod>(
          items: {
            // В prod тестовая оплата запрещена, а настоящей QR-оплаты у сервера пока нет.
            for (final m in [PaymentMethod.CASH, if (context.app.config.mockPaymentAllowed) PaymentMethod.MOCK_QR]) m: context.t('method.${m.name}'),
          },
          value: b.singlePayment,
          onChanged: b.setPayment,
        ),
        const SizedBox(height: 10),
      ],
      TextField(
        controller: _comment,
        inputFormatters: [LengthLimitingTextInputFormatter(300)],
        style: T.s(14),
        decoration: InputDecoration(labelText: context.t('b.comment'), hintText: context.t('b.commentHint')),
      ),
      if (q != null && picked != null) ...[const SizedBox(height: 10), Countdown(q.expiresAt, (context, left) => _total(context, q, picked, left))],
    ];
  }

  Widget _womenToggle() {
    final can = b.user.womenOptionEligible;
    return MergeSemantics(
      child: Container(
        padding: const EdgeInsets.fromLTRB(12, 6, 6, 6),
        decoration: BoxDecoration(
          color: b.womenOnly ? T.women.withValues(alpha: 0.1) : T.elevated,
          borderRadius: BorderRadius.circular(12),
          border: Border.all(color: b.womenOnly ? T.women.withValues(alpha: 0.4) : T.border),
        ),
        child: Row(
          children: [
            const Icon(LucideIcons.shield, size: 18, color: T.women),
            const SizedBox(width: 10),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(context.t('b.womenTitle'), style: T.s(13, w: FontWeight.w700)),
                  Text(context.t(can ? 'b.womenDesc' : 'b.womenNo'), style: T.s(11.5, color: T.muted)),
                ],
              ),
            ),
            Switch(value: b.womenOnly, activeTrackColor: T.women, activeThumbColor: Colors.white, onChanged: can ? b.setWomenOnly : null),
          ],
        ),
      ),
    );
  }

  Widget _total(BuildContext context, QuoteResponse q, ClassQuote c, int left) {
    final expired = left == 0;
    final f = c.breakdown;
    String money(int v) => formatMoney(v, currency: c.currency);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        TCard(
          color: T.elevated,
          border: expired ? T.danger.withValues(alpha: 0.5) : T.border,
          child: Column(
            children: [
              Row(
                children: [
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text.rich(
                          TextSpan(
                            text: '${context.t('b.quote')} · ',
                            children: [
                              TextSpan(
                                text: expired ? context.t('b.expired') : formatMMSS(left),
                                style: T.mono(12, color: expired ? T.danger : T.warning),
                              ),
                            ],
                          ),
                          style: T.s(12, w: FontWeight.w600, color: T.muted),
                        ),
                        const SizedBox(height: 2),
                        Text(money(c.totalMinor), style: T.mono(20)),
                      ],
                    ),
                  ),
                  TextButton(
                    onPressed: b.refreshQuote,
                    child: Text(
                      context.t('b.refresh'),
                      style: T.s(12.5, w: FontWeight.w600, color: expired ? T.brand : T.muted),
                    ),
                  ),
                ],
              ),
              const Divider(color: T.border, height: 16),
              InfoRow(context.t('b.baseFare'), money(f.base + f.distance), mono: true),
              InfoRow(context.t('b.timeFare'), money(f.time), mono: true),
              InfoRow(context.t('b.trafficAdj'), money(f.traffic), mono: true),
              if (f.multiStop != 0) InfoRow(context.t('b.multiStop'), money(f.multiStop), mono: true),
            ],
          ),
        ),
      ],
    );
  }

  /// Кнопка заказа всегда на виду. Когда цена истекла, она же её обновляет.
  Widget _confirmBar(QuoteResponse q, ClassQuote c) => Padding(
    padding: const EdgeInsets.fromLTRB(16, 8, 16, 10),
    child: Countdown(
      q.expiresAt,
      (context, left) => left == 0
          ? TButton('${context.t('b.expired')} · ${context.t('b.refresh')}', kind: ButtonKind.outline, onPressed: b.loading ? null : b.refreshQuote)
          : TButton('${context.t('b.confirm')} · ${formatMoney(c.totalMinor, currency: c.currency)}', onPressed: b.loading ? null : _confirm),
    ),
  );
}

class _ClassCard extends StatelessWidget {
  const _ClassCard(this.q, {required this.selected, required this.onTap});
  final ClassQuote q;
  final bool selected;
  final VoidCallback onTap;
  @override
  Widget build(BuildContext context) => Semantics(
    button: true,
    selected: selected,
    child: SizedBox(
      width: 122,
      child: TCard(
        color: selected ? Color.alphaBlend(T.brand.withValues(alpha: 0.15), T.surface) : T.elevated,
        border: selected ? T.brand : T.border,
        padding: const EdgeInsets.all(10),
        onTap: onTap,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          mainAxisAlignment: MainAxisAlignment.spaceBetween,
          children: [
            Row(
              children: [
                Icon(carIcon(q.carClass), size: 17, color: selected ? T.brand : T.muted),
                const Spacer(),
                // Без машин рядом сервер присылает условные 10 минут, такое обещание только запутает.
                if (q.driversNearby > 0) Text('≈ ${minutesUp(q.pickupSeconds)} ${context.t('c.min')}', style: T.s(11, color: T.muted)),
              ],
            ),
            Text(q.carClass.name, style: T.s(12, w: FontWeight.w700)),
            Text(
              formatMoney(q.totalMinor, currency: q.currency),
              maxLines: 1,
              style: T.mono(12.5, color: T.brand),
            ),
            Text(
              q.driversNearby == 0 ? context.t('b.noCars') : '${q.driversNearby} ${context.t('b.cars')}',
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: T.s(10.5, color: q.driversNearby == 0 ? T.warning : T.muted),
            ),
          ],
        ),
      ),
    ),
  );
}
