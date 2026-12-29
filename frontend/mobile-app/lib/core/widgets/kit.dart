import 'dart:async';

import 'package:lucide_icons_flutter/lucide_icons.dart';
import 'package:material_ui/material_ui.dart';

import '../../app_services.dart';
import '../location/location_source.dart';
import '../network/api_exception.dart';
import '../theme/tokens.dart';

// ------------------------------------------------------------------ ошибки

/// Текст ошибки на языке пользователя. Берётся по errorCode, а не из английского detail сервера.
String errorText(BuildContext context, Object error) {
  if (error is LocationException) return context.t('err.location.${error.problem.name}');
  if (error is! ApiException) return context.t('err.unexpected');
  final base = switch (error.kind) {
    FailureKind.network => context.t('err.network'),
    FailureKind.unexpected => context.t('err.unexpected'),
    FailureKind.server => context.t('err.${error.code!.name}'),
  };
  final wait = error.retryAfterSeconds;
  return [
    if (wait == null) base else '$base ${context.t('err.retryAfter')} $wait ${context.t('c.sec')}.',
    for (final f in error.fieldErrors)
      if (f.message.isNotEmpty) '• ${f.message}',
  ].join('\n');
}

class Notice extends StatelessWidget {
  const Notice(this.text, {super.key, this.color = T.danger, this.icon = LucideIcons.circleAlert, this.title, this.action});
  final String text;
  final String? title;
  final Color color;
  final IconData icon;
  final Widget? action;

  @override
  Widget build(BuildContext context) => Semantics(
    liveRegion: true,
    child: Container(
      width: double.infinity,
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.13),
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: color.withValues(alpha: 0.4)),
      ),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Icon(icon, size: 18, color: color),
          const SizedBox(width: 8),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                if (title != null)
                  Padding(
                    padding: const EdgeInsets.only(bottom: 4),
                    child: Text(
                      title!,
                      style: T.s(13, w: FontWeight.w700, color: color),
                    ),
                  ),
                Text(text, style: T.s(12.5, color: T.text, height: 1.4)),
                ?action,
              ],
            ),
          ),
        ],
      ),
    ),
  );
}

/// Ошибка загрузки с кнопкой «Попробовать снова».
class LoadFailed extends StatelessWidget {
  const LoadFailed(this.error, this.onRetry, {super.key});
  final Object error;
  final VoidCallback onRetry;
  @override
  Widget build(BuildContext context) => Center(
    child: Padding(
      padding: const EdgeInsets.all(24),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Text(
            errorText(context, error),
            textAlign: TextAlign.center,
            style: T.s(14, color: T.muted, height: 1.4),
          ),
          const SizedBox(height: 16),
          TButton(context.t('c.retry'), icon: LucideIcons.refreshCw, onPressed: onRetry, kind: ButtonKind.outline),
        ],
      ),
    ),
  );
}

class Loading extends StatelessWidget {
  const Loading({super.key});
  @override
  Widget build(BuildContext context) => const Center(child: CircularProgressIndicator(color: T.brand, strokeWidth: 3));
}

// ------------------------------------------------------------------ кнопки

enum ButtonKind { primary, success, outline, danger }

/// Кнопка. Если [onPressed] возвращает Future, сама показывает ожидание и не даёт нажать дважды.
class TButton extends StatefulWidget {
  const TButton(this.label, {super.key, required this.onPressed, this.kind = ButtonKind.primary, this.icon, this.height = 48, this.fontSize = 14});
  final String label;
  final FutureOr<void> Function()? onPressed;
  final ButtonKind kind;
  final IconData? icon;
  final double height, fontSize;

  @override
  State<TButton> createState() => _TButtonState();
}

class _TButtonState extends State<TButton> {
  bool _busy = false;

  Future<void> _run() async {
    if (_busy) return;
    final result = widget.onPressed!();
    if (result is! Future) return;
    setState(() => _busy = true);
    try {
      await result;
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final off = widget.onPressed == null;
    final (bg, fg, line) = off
        ? (T.border, T.muted, T.border)
        : switch (widget.kind) {
            ButtonKind.primary => (T.brand, Colors.white, T.brand),
            ButtonKind.success => (T.success, Colors.white, T.success),
            ButtonKind.outline => (T.elevated, T.text, T.border),
            ButtonKind.danger => (Colors.transparent, T.danger, T.danger.withValues(alpha: 0.5)),
          };
    final radius = BorderRadius.circular(widget.height >= 56 ? 14 : 12);
    return Semantics(
      button: true,
      enabled: !off && !_busy,
      child: Material(
        color: bg,
        shape: RoundedRectangleBorder(
          borderRadius: radius,
          side: BorderSide(color: line),
        ),
        child: InkWell(
          borderRadius: radius,
          onTap: off || _busy ? null : _run,
          child: ConstrainedBox(
            constraints: BoxConstraints(minHeight: widget.height),
            child: Padding(
              padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
              child: Row(
                mainAxisAlignment: MainAxisAlignment.center,
                children: [
                  if (_busy)
                    SizedBox.square(dimension: 18, child: CircularProgressIndicator(strokeWidth: 2.4, color: fg))
                  else if (widget.icon != null)
                    Icon(widget.icon, size: 18, color: fg),
                  if (_busy || widget.icon != null) const SizedBox(width: 8),
                  Flexible(
                    child: Text(
                      widget.label,
                      textAlign: TextAlign.center,
                      style: T.s(widget.fontSize, w: FontWeight.w700, color: fg),
                    ),
                  ),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }
}

/// Запускает действие и показывает ошибку всплывающим сообщением.
Future<bool> guard(BuildContext context, Future<void> Function() action) async {
  try {
    await action();
    return true;
  } catch (e) {
    if (context.mounted) toast(context, errorText(context, e), danger: true);
    return false;
  }
}

// ------------------------------------------------------------------ мелочи

class TCard extends StatelessWidget {
  const TCard({super.key, required this.child, this.color = T.surface, this.border = T.border, this.padding = const EdgeInsets.all(14), this.onTap});
  final Widget child;
  final Color color, border;
  final EdgeInsets padding;
  final VoidCallback? onTap;
  @override
  Widget build(BuildContext context) => Material(
    color: color,
    shape: RoundedRectangleBorder(
      borderRadius: BorderRadius.circular(14),
      side: BorderSide(color: border),
    ),
    clipBehavior: Clip.antiAlias,
    child: InkWell(
      onTap: onTap,
      child: Padding(padding: padding, child: child),
    ),
  );
}

class Pill extends StatelessWidget {
  const Pill(this.text, {super.key, this.color = T.text, this.dot, this.filled = false, this.onTap});
  final String text;
  final Color color;
  final Color? dot;
  final bool filled;
  final VoidCallback? onTap;
  @override
  Widget build(BuildContext context) => Material(
    color: filled ? color.withValues(alpha: 0.15) : T.surface.withValues(alpha: 0.92),
    shape: StadiumBorder(side: BorderSide(color: filled ? Colors.transparent : (color == T.text ? T.border : color.withValues(alpha: 0.5)))),
    child: InkWell(
      customBorder: const StadiumBorder(),
      onTap: onTap,
      child: Padding(
        padding: EdgeInsets.symmetric(horizontal: filled ? 9 : 12, vertical: filled ? 4 : (onTap == null ? 7 : 11)),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            if (dot != null) ...[
              Container(
                width: 8,
                height: 8,
                decoration: BoxDecoration(color: dot, shape: BoxShape.circle),
              ),
              const SizedBox(width: 7),
            ],
            Flexible(
              child: Text(
                text,
                style: T.s(filled ? 11 : 12, w: FontWeight.w700, color: color),
              ),
            ),
          ],
        ),
      ),
    ),
  );
}

/// Переключатель из двух и более вариантов, как SINGLE / B2B_BATCH в макете.
class Segments<V> extends StatelessWidget {
  const Segments({super.key, required this.items, required this.value, required this.onChanged});
  final Map<V, String> items;
  final V value;
  final ValueChanged<V> onChanged;
  @override
  Widget build(BuildContext context) => Container(
    padding: const EdgeInsets.all(4),
    decoration: BoxDecoration(
      color: T.elevated,
      borderRadius: BorderRadius.circular(12),
      border: Border.all(color: T.border),
    ),
    child: Row(
      children: [
        for (final e in items.entries)
          Expanded(
            child: Semantics(
              button: true,
              selected: e.key == value,
              child: Material(
                color: e.key == value ? T.surface : Colors.transparent,
                borderRadius: BorderRadius.circular(9),
                child: InkWell(
                  borderRadius: BorderRadius.circular(9),
                  onTap: () => onChanged(e.key),
                  child: Container(
                    constraints: const BoxConstraints(minHeight: 40),
                    alignment: Alignment.center,
                    padding: const EdgeInsets.symmetric(horizontal: 4),
                    child: Text(
                      e.value,
                      textAlign: TextAlign.center,
                      style: T.s(12, w: FontWeight.w700, color: e.key == value ? T.text : T.muted),
                    ),
                  ),
                ),
              ),
            ),
          ),
      ],
    ),
  );
}

class InfoRow extends StatelessWidget {
  const InfoRow(this.label, this.value, {super.key, this.mono = false, this.color = T.text});
  final String label, value;
  final bool mono;
  final Color color;
  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.symmetric(vertical: 6),
    child: Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Expanded(
          flex: 4,
          child: Text(label, style: T.s(13, color: T.muted)),
        ),
        const SizedBox(width: 12),
        Expanded(
          flex: 6,
          child: Text(
            value,
            textAlign: TextAlign.end,
            style: mono ? T.mono(13, color: color) : T.s(13, w: FontWeight.w600, color: color),
          ),
        ),
      ],
    ),
  );
}

class ProgressBar extends StatelessWidget {
  const ProgressBar(this.percent, {super.key, this.color = T.brand});
  final double percent;
  final Color color;
  @override
  Widget build(BuildContext context) => Column(
    children: [
      Row(
        mainAxisAlignment: MainAxisAlignment.spaceBetween,
        children: [
          Text(
            context.t('c.progress'),
            style: T.s(12, w: FontWeight.w600, color: T.muted),
          ),
          Text('${percent.round()}%', style: T.mono(12, color: color)),
        ],
      ),
      const SizedBox(height: 6),
      ClipRRect(
        borderRadius: BorderRadius.circular(8),
        child: LinearProgressIndicator(value: percent / 100, minHeight: 8, color: T.brand, backgroundColor: T.border),
      ),
    ],
  );
}

/// Перерисовывает содержимое раз в секунду и отдаёт, сколько секунд осталось по часам сервера.
class Countdown extends StatefulWidget {
  const Countdown(this.until, this.builder, {super.key});
  final DateTime until;
  final Widget Function(BuildContext, int secondsLeft) builder;
  @override
  State<Countdown> createState() => _CountdownState();
}

class _CountdownState extends State<Countdown> {
  late final Timer _timer = Timer.periodic(const Duration(seconds: 1), (_) => setState(() {}));
  @override
  void initState() {
    super.initState();
    _timer;
  }

  @override
  void dispose() {
    _timer.cancel();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => widget.builder(context, context.app.serverClock.secondsUntil(widget.until));
}

/// Панель снизу. Клавиатура её не закрывает.
Future<R?> openSheet<R>(BuildContext context, WidgetBuilder builder, {bool dismissible = true}) => showModalBottomSheet<R>(
  context: context,
  isScrollControlled: true,
  useSafeArea: true,
  isDismissible: dismissible,
  enableDrag: dismissible,
  builder: (c) => PopScope(
    canPop: dismissible,
    child: Padding(
      padding: EdgeInsets.only(bottom: MediaQuery.viewInsetsOf(c).bottom),
      child: SafeArea(
        top: false,
        child: SingleChildScrollView(
          padding: const EdgeInsets.fromLTRB(20, 10, 20, 20),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Center(
                child: Container(
                  width: 40,
                  height: 4,
                  decoration: BoxDecoration(color: T.border, borderRadius: BorderRadius.circular(2)),
                ),
              ),
              const SizedBox(height: 16),
              builder(c),
            ],
          ),
        ),
      ),
    ),
  ),
);

OverlayEntry? _toast;
Timer? _toastTimer;

/// Сообщение сверху экрана, как в макете.
void toast(BuildContext context, String text, {bool danger = false}) {
  void hide() {
    _toastTimer?.cancel();
    _toast?.remove();
    _toast = null;
  }

  hide();
  final color = danger ? T.danger : T.brand;
  final entry = OverlayEntry(
    builder: (c) => Positioned(
      top: MediaQuery.paddingOf(c).top + 12,
      left: 16,
      right: 16,
      child: Semantics(
        liveRegion: true,
        child: Material(
          color: T.elevated,
          elevation: 12,
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(12),
            side: BorderSide(color: color.withValues(alpha: 0.6)),
          ),
          child: InkWell(
            onTap: hide,
            child: Padding(
              padding: const EdgeInsets.all(12),
              child: Row(
                children: [
                  Icon(danger ? LucideIcons.circleAlert : LucideIcons.circleCheck, size: 18, color: color),
                  const SizedBox(width: 8),
                  Expanded(
                    child: Text(
                      text,
                      style: T.s(12.5, w: FontWeight.w600, color: danger ? T.text : T.brand, height: 1.35),
                    ),
                  ),
                ],
              ),
            ),
          ),
        ),
      ),
    ),
  );
  _toast = entry;
  Overlay.of(context, rootOverlay: true).insert(entry);
  _toastTimer = Timer(Duration(milliseconds: danger ? 5000 : 2600), hide);
}

class LangSwitch extends StatelessWidget {
  const LangSwitch({super.key});
  @override
  Widget build(BuildContext context) {
    final lang = context.lang;
    return Container(
      padding: const EdgeInsets.all(2),
      decoration: ShapeDecoration(
        color: T.surface,
        shape: const StadiumBorder(side: BorderSide(color: T.border)),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          for (final (code, label) in const [('en', 'EN'), ('ky', 'Кыргызча')])
            Semantics(
              button: true,
              selected: lang == code,
              child: Material(
                color: lang == code ? T.brand : Colors.transparent,
                shape: const StadiumBorder(),
                child: InkWell(
                  customBorder: const StadiumBorder(),
                  onTap: () => context.app.setLanguage(code),
                  child: Padding(
                    padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 9),
                    child: Text(
                      label,
                      style: T.s(12, w: FontWeight.w700, color: lang == code ? Colors.white : T.muted),
                    ),
                  ),
                ),
              ),
            ),
        ],
      ),
    );
  }
}
