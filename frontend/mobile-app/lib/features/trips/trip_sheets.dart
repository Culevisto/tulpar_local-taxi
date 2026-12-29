import 'package:lucide_icons_flutter/lucide_icons.dart';
import 'package:material_ui/material_ui.dart';

import '../../app_services.dart';
import '../../core/network/api_exception.dart';
import '../../core/theme/tokens.dart';
import '../../core/widgets/kit.dart';
import 'trip_controller.dart';
import 'trip_models.dart';
import 'trips_api.dart';

Widget sheetTitle(String text) => Padding(
  padding: const EdgeInsets.only(bottom: 12),
  child: Semantics(
    header: true,
    child: Text(
      text,
      textAlign: TextAlign.center,
      style: T.s(18, w: FontWeight.w700),
    ),
  ),
);

// ------------------------------------------------------------------ отмена

Future<void> openCancelSheet(BuildContext context, TripController trips) => openSheet<void>(context, (_) => _CancelSheet(trips));

class _CancelSheet extends StatefulWidget {
  const _CancelSheet(this.trips);
  final TripController trips;
  @override
  State<_CancelSheet> createState() => _CancelSheetState();
}

class _CancelSheetState extends State<_CancelSheet> {
  late final List<String> _reasons = widget.trips.isDriver ? const ['x.d1', 'x.d2', 'x.d3'] : const ['x.r1', 'x.r2', 'x.r3'];
  late String? _picked = _reasons.first;
  final _other = TextEditingController();
  Object? _error;

  @override
  void dispose() {
    _other.dispose();
    super.dispose();
  }

  Future<void> _send() async {
    final reason = _picked == null ? _other.text.trim() : context.t(_picked!);
    try {
      await widget.trips.cancel(reason);
      if (mounted) Navigator.of(context).pop();
    } catch (e) {
      if (mounted) setState(() => _error = e);
    }
  }

  @override
  Widget build(BuildContext context) {
    // После 50 % пути сервер отвечает 409: кнопка закрывается, объяснение остаётся.
    final e = _error;
    final locked = e is ApiException && e.code == ErrorCode.TRIP_CANCELLATION_THRESHOLD_EXCEEDED;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        sheetTitle(context.t('x.title')),
        Text(
          context.t('x.sub'),
          textAlign: TextAlign.center,
          style: T.s(13, color: T.muted),
        ),
        const SizedBox(height: 14),
        for (final r in [..._reasons, null])
          Padding(
            padding: const EdgeInsets.only(bottom: 8),
            child: Semantics(
              selected: _picked == r,
              child: TCard(
                color: T.elevated,
                border: _picked == r ? T.brand : T.border,
                onTap: () => setState(() => _picked = r),
                child: Row(
                  children: [
                    Expanded(
                      child: Text(context.t(r ?? 'x.other'), style: T.s(14, w: FontWeight.w600)),
                    ),
                    if (_picked == r) const Icon(LucideIcons.check, size: 18, color: T.brand),
                  ],
                ),
              ),
            ),
          ),
        if (_picked == null)
          Padding(
            padding: const EdgeInsets.only(bottom: 8),
            child: TextField(
              controller: _other,
              autofocus: true,
              maxLength: 300,
              onChanged: (_) => setState(() {}),
              style: T.s(14),
              decoration: InputDecoration(
                hintText: context.t('x.otherHint'),
                counterStyle: T.s(11.5, color: T.muted),
              ),
            ),
          ),
        if (e != null) ...[Notice(errorText(context, e)), const SizedBox(height: 10)],
        const SizedBox(height: 6),
        TButton(context.t('x.confirm'), kind: ButtonKind.danger, onPressed: locked || (_picked == null && _other.text.trim().isEmpty) ? null : _send),
        const SizedBox(height: 8),
        TButton(context.t('x.keep'), kind: ButtonKind.outline, onPressed: () => Navigator.of(context).pop()),
      ],
    );
  }
}

// ------------------------------------------------------------------ оценка и жалоба

/// Возвращает true, если оценка отправлена: поездку пора перечитать.
Future<bool> openRateSheet(BuildContext context, TripDto trip, {bool report = false}) async =>
    await openSheet<bool>(context, (_) => _RateSheet(trip, report)) ?? false;

class _RateSheet extends StatefulWidget {
  const _RateSheet(this.trip, this.report);
  final TripDto trip;
  final bool report;
  @override
  State<_RateSheet> createState() => _RateSheetState();
}

class _RateSheetState extends State<_RateSheet> {
  bool get _canRate => widget.trip.canRate;
  late bool _report = widget.report || !_canRate;
  String _category = kComplaintCategories.first;
  int _score = 5;
  final _comment = TextEditingController(), _problem = TextEditingController();
  Object? _error;

  @override
  void dispose() {
    _comment.dispose();
    _problem.dispose();
    super.dispose();
  }

  Future<void> _send() async {
    final api = context.app.trips;
    final done = context.t(_report ? 'r.sent' : 'r.thanks');
    try {
      if (_report) {
        await api.complain(widget.trip.id, _category, _problem.text.trim());
      } else {
        final c = _comment.text.trim();
        await api.rate(widget.trip.id, _score, c.isEmpty ? null : c);
      }
      if (!mounted) return;
      toast(context, done);
      Navigator.of(context).pop(!_report);
    } catch (e) {
      if (!mounted) return;
      if (e is ApiException && e.code == ErrorCode.RATING_ALREADY_SUBMITTED) {
        toast(context, errorText(context, e));
        Navigator.of(context).pop(true);
      } else {
        setState(() => _error = e);
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final length = _problem.text.trim().length;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        sheetTitle(context.t('a.rate')),
        Segments<bool>(
          items: {false: context.t('r.rate'), true: context.t('r.report')},
          value: _report,
          onChanged: (v) => setState(() {
            _report = v;
            _error = null;
          }),
        ),
        const SizedBox(height: 16),
        if (_report) ...[
          Text(
            context.t('r.category'),
            style: T.s(12, w: FontWeight.w600, color: T.muted),
          ),
          const SizedBox(height: 8),
          Wrap(
            spacing: 6,
            runSpacing: 6,
            children: [
              for (final c in kComplaintCategories)
                Semantics(
                  selected: _category == c,
                  button: true,
                  child: Pill(context.t('cat.$c'), color: _category == c ? T.brand : T.text, onTap: () => setState(() => _category = c)),
                ),
            ],
          ),
          const SizedBox(height: 14),
          TextField(
            controller: _problem,
            minLines: 3,
            maxLines: 7,
            maxLength: 2000,
            onChanged: (_) => setState(() {}),
            style: T.s(14),
            decoration: InputDecoration(
              labelText: context.t('r.describe'),
              alignLabelWithHint: true,
              helperText: context.t('r.length'),
              helperStyle: T.s(11.5, color: T.muted),
              counterStyle: T.s(11.5, color: T.muted),
            ),
          ),
        ] else if (!_canRate)
          Text(
            context.t(widget.trip.rated ? 'r.already' : 'r.only'),
            textAlign: TextAlign.center,
            style: T.s(14, color: T.muted, height: 1.4),
          )
        else ...[
          StarPicker(value: _score, onChanged: (v) => setState(() => _score = v)),
          const SizedBox(height: 12),
          TextField(
            controller: _comment,
            minLines: 2,
            maxLines: 4,
            maxLength: 500,
            style: T.s(14),
            decoration: InputDecoration(
              hintText: context.t('r.comment'),
              counterStyle: T.s(11.5, color: T.muted),
            ),
          ),
        ],
        if (_error != null) ...[const SizedBox(height: 12), Notice(errorText(context, _error!))],
        const SizedBox(height: 16),
        TButton(context.t('r.submit'), onPressed: (_report ? length >= 5 : _canRate) ? _send : null),
        const SizedBox(height: 8),
        TButton(context.t('c.close'), kind: ButtonKind.outline, onPressed: () => Navigator.of(context).pop()),
      ],
    );
  }
}

class StarPicker extends StatelessWidget {
  const StarPicker({super.key, required this.value, required this.onChanged});
  final int value;
  final ValueChanged<int> onChanged;
  @override
  Widget build(BuildContext context) => Row(
    mainAxisAlignment: MainAxisAlignment.center,
    children: [
      for (var i = 1; i <= 5; i++)
        Semantics(
          button: true,
          selected: i == value,
          label: '$i ${context.t('r.stars')}',
          excludeSemantics: true,
          onTap: () => onChanged(i),
          child: InkResponse(
            onTap: () => onChanged(i),
            child: SizedBox.square(
              dimension: 50,
              child: Center(
                child: Text(
                  '★',
                  style: TextStyle(fontFamily: 'Inter', fontSize: 34, height: 1, color: i <= value ? T.warning : T.border),
                ),
              ),
            ),
          ),
        ),
    ],
  );
}
