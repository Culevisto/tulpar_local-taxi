import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../../app_services.dart';
import '../../core/theme/tokens.dart';
import '../../core/util/format.dart';
import '../../core/widgets/kit.dart';
import '../trips/trip_controller.dart';
import '../trips/trip_sheets.dart';
import 'share_api.dart';
import 'track_screen.dart';

Future<void> openShareSheet(BuildContext context, TripController trips) => openSheet<void>(context, (_) => _ShareSheet(trips));

class _ShareSheet extends StatefulWidget {
  const _ShareSheet(this.trips);
  final TripController trips;
  @override
  State<_ShareSheet> createState() => _ShareSheetState();
}

class _ShareSheetState extends State<_ShareSheet> {
  late final String _tripId = widget.trips.trip!.id;
  Object? _error;

  Future<void> _do(Future<void> Function() action) async {
    try {
      setState(() => _error = null);
      await action();
      await widget.trips.refresh();
    } catch (e) {
      if (mounted) setState(() => _error = e);
    }
  }

  @override
  Widget build(BuildContext context) => ListenableBuilder(
    listenable: widget.trips,
    builder: (context, _) {
      final share = widget.trips.trip?.share;
      final active = share?.active ?? false, url = share?.shareUrl;
      return Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          sheetTitle(context.t('a.share')),
          Text(
            context.t('s.desc'),
            textAlign: TextAlign.center,
            style: T.s(13, color: T.muted, height: 1.4),
          ),
          const SizedBox(height: 16),
          if (active) ...[
            TCard(
              color: T.elevated,
              child: url == null ? Text(context.t('s.hidden'), style: T.s(13, color: T.muted, height: 1.4)) : SelectableText(url, style: T.mono(12.5)),
            ),
            if (share!.expiresAt != null)
              Padding(
                padding: const EdgeInsets.only(top: 8),
                child: Text('${context.t('s.until')} ${formatDateTime(share.expiresAt!, context.lang)}', style: T.s(12, color: T.muted)),
              ),
            const SizedBox(height: 14),
          ],
          if (_error != null) ...[Notice(errorText(context, _error!)), const SizedBox(height: 12)],
          if (!active || url == null) TButton(context.t('s.create'), onPressed: () => _do(() => context.app.share.create(_tripId))),
          if (active && url != null)
            Row(
              children: [
                Expanded(
                  child: TButton(
                    context.t('s.copy'),
                    onPressed: () async {
                      final done = context.t('s.copied');
                      await Clipboard.setData(ClipboardData(text: url));
                      if (context.mounted) toast(context, done);
                    },
                  ),
                ),
                const SizedBox(width: 8),
                Expanded(
                  child: TButton(
                    context.t('s.open'),
                    kind: ButtonKind.outline,
                    onPressed: () {
                      final token = shareTokenFrom(url);
                      if (token == null) return;
                      final nav = Navigator.of(context)..pop();
                      nav.push(MaterialPageRoute<void>(builder: (_) => TrackScreen(token: token)));
                    },
                  ),
                ),
              ],
            ),
          if (active) ...[
            const SizedBox(height: 8),
            TButton(
              context.t('s.revoke'),
              kind: ButtonKind.danger,
              onPressed: () async {
                final done = context.t('s.revoked');
                await _do(() => context.app.share.revoke(_tripId));
                if (context.mounted && _error == null) toast(context, done);
              },
            ),
          ],
          const SizedBox(height: 8),
          TButton(context.t('c.close'), kind: ButtonKind.outline, onPressed: () => Navigator.of(context).pop()),
        ],
      );
    },
  );
}
