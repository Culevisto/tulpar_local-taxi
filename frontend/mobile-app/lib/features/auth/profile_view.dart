import 'package:lucide_icons_flutter/lucide_icons.dart';
import 'package:material_ui/material_ui.dart';

import '../../app_services.dart';
import '../../core/theme/tokens.dart';
import '../../core/util/format.dart';
import '../../core/widgets/kit.dart';
import '../share/track_screen.dart';
import '../trips/trip_sheets.dart';
import 'auth_models.dart';

/// Профиль: общая часть для обеих ролей. [extra]: блок машины у водителя.
class ProfileView extends StatelessWidget {
  const ProfileView({super.key, required this.user, this.extra = const [], this.beforeLogout});
  final UserDto user;
  final List<Widget> extra;
  final Future<void> Function()? beforeLogout;

  @override
  Widget build(BuildContext context) {
    final app = context.app;
    final rating = user.ratingAverage;
    return RefreshIndicator(
      color: T.brand,
      onRefresh: () => guard(context, app.session.reload),
      child: ListView(
        physics: const AlwaysScrollableScrollPhysics(),
        padding: const EdgeInsets.all(16),
        children: [
          Text(context.t('nav.profile'), style: T.s(22, w: FontWeight.w700)),
          const SizedBox(height: 12),
          TCard(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Text('${user.firstName} ${user.lastName}'.trim(), style: T.s(17, w: FontWeight.w700)),
                const SizedBox(height: 4),
                Text(prettyPhone(user.phone), style: T.mono(13, color: T.muted)),
                const SizedBox(height: 10),
                InfoRow(
                  context.t('p.rating'),
                  rating == null || user.ratingCount == 0 ? context.t('p.noRating') : '★ ${rating.toStringAsFixed(1)} · ${user.ratingCount}',
                ),
                InfoRow(context.t('auth.gender'), context.t('gender.${user.gender.name}')),
                if (!app.session.isDriver) ...[
                  InfoRow(context.t('p.org'), user.organization?.name ?? context.t('p.noOrg')),
                  InfoRow(context.t('b.womenTitle'), context.t(user.womenOptionEligible ? 'p.yes' : 'p.no')),
                ],
              ],
            ),
          ),
          const SizedBox(height: 8),
          TButton(context.t('p.edit'), icon: LucideIcons.pencil, kind: ButtonKind.outline, onPressed: () => openSheet<void>(context, (_) => _EditName(user))),
          ...extra,
          const SizedBox(height: 16),
          Row(
            children: [
              Expanded(
                child: Text(context.t('p.lang'), style: T.s(14, w: FontWeight.w600)),
              ),
              const LangSwitch(),
            ],
          ),
          const SizedBox(height: 16),
          TButton(context.t('auth.trackLink'), icon: LucideIcons.link, kind: ButtonKind.outline, onPressed: () => openTrackDialog(context)),
          const SizedBox(height: 8),
          TButton(
            context.t('p.logout'),
            icon: LucideIcons.logOut,
            kind: ButtonKind.danger,
            onPressed: () => app.session.signOut(beforeLogout: beforeLogout),
          ),
          const SizedBox(height: 60),
        ],
      ),
    );
  }
}

class _EditName extends StatefulWidget {
  const _EditName(this.user);
  final UserDto user;
  @override
  State<_EditName> createState() => _EditNameState();
}

class _EditNameState extends State<_EditName> {
  late final _first = TextEditingController(text: widget.user.firstName);
  late final _last = TextEditingController(text: widget.user.lastName);
  Object? _error;

  @override
  void dispose() {
    _first.dispose();
    _last.dispose();
    super.dispose();
  }

  Future<void> _save() async {
    final done = context.t('p.saved');
    try {
      await context.app.session.rename(_first.text.trim(), _last.text.trim());
      if (!mounted) return;
      toast(context, done);
      Navigator.of(context).pop();
    } catch (e) {
      if (mounted) setState(() => _error = e);
    }
  }

  @override
  Widget build(BuildContext context) => Column(
    crossAxisAlignment: CrossAxisAlignment.stretch,
    children: [
      sheetTitle(context.t('p.edit')),
      TextField(
        controller: _first,
        onChanged: (_) => setState(() {}),
        style: T.s(15),
        decoration: InputDecoration(labelText: context.t('auth.firstName')),
      ),
      const SizedBox(height: 10),
      TextField(
        controller: _last,
        onChanged: (_) => setState(() {}),
        style: T.s(15),
        decoration: InputDecoration(labelText: context.t('auth.lastName')),
      ),
      if (_error != null) ...[const SizedBox(height: 12), Notice(errorText(context, _error!))],
      const SizedBox(height: 16),
      TButton(context.t('c.save'), onPressed: _first.text.trim().isEmpty || _last.text.trim().isEmpty ? null : _save),
    ],
  );
}
