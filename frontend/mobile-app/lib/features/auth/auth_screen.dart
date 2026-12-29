import 'package:flutter/services.dart';
import 'package:lucide_icons_flutter/lucide_icons.dart';
import 'package:material_ui/material_ui.dart';

import '../../app_services.dart';
import '../../core/models/enums.dart';
import '../../core/network/api_exception.dart';
import '../../core/theme/tokens.dart';
import '../../core/util/format.dart';
import '../../core/widgets/kit.dart';
import '../geo/tulpar_map.dart';
import '../share/track_screen.dart';
import 'auth_models.dart';

enum _Step { welcome, phone, otp, role }

/// Вход в четыре шага, как в макете. Выбор роли видит только новый пользователь: у существующего роль уже есть.
class AuthScreen extends StatefulWidget {
  const AuthScreen({super.key});
  @override
  State<AuthScreen> createState() => _AuthScreenState();
}

class _AuthScreenState extends State<AuthScreen> {
  _Step _step = _Step.welcome;
  final _phone = TextEditingController(), _code = TextEditingController();
  final _first = TextEditingController(), _last = TextEditingController();
  OtpRequestResult? _otp;
  DateTime? _resendAt;
  Object? _error;
  UserRole? _role;
  Gender _gender = Gender.UNSPECIFIED;
  bool _checked = false;

  @override
  void initState() {
    super.initState();
    if (context.app.session.sessionLost) {
      _step = _Step.phone;
      _error = const ApiException(kind: FailureKind.server, status: 401, code: ErrorCode.REFRESH_TOKEN_INVALID);
    }
  }

  @override
  void dispose() {
    for (final c in [_phone, _code, _first, _last]) {
      c.dispose();
    }
    super.dispose();
  }

  void _go(_Step s) => setState(() {
    _step = s;
    _error = null;
  });

  Future<void> _sendOtp() async {
    final phone = normalizeKgPhone(_phone.text);
    if (phone == null) {
      setState(() => _error = const ApiException(kind: FailureKind.server, status: 400, code: ErrorCode.INVALID_KG_PHONE));
      return;
    }
    try {
      final r = await context.app.auth.requestOtp(phone);
      if (!mounted) return;
      _code.clear();
      _otp = r;
      _resendAt = context.app.serverClock.now().add(Duration(seconds: r.resendCooldownSeconds));
      _go(_Step.otp);
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _error = e;
        final wait = e is ApiException ? e.retryAfterSeconds : null;
        if (wait != null) _resendAt = context.app.serverClock.now().add(Duration(seconds: wait));
      });
    }
  }

  Future<void> _verify() async {
    final otp = _otp!;
    if (!otp.isExistingUser && _step == _Step.otp) return _go(_Step.role);
    final isNew = !otp.isExistingUser;
    if (isNew) {
      setState(() => _checked = true);
      if (_role == null || _first.text.trim().isEmpty || _last.text.trim().isEmpty) return;
    }
    try {
      final (tokens, user) = await context.app.auth.verifyOtp(
        phone: otp.normalizedPhone,
        code: _code.text,
        role: isNew ? _role : null,
        firstName: isNew ? _first.text.trim() : null,
        lastName: isNew ? _last.text.trim() : null,
        gender: isNew ? _gender : null,
      );
      if (mounted) await context.app.session.signIn(tokens, user);
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _error = e;
        if (e is ApiException && (e.code == ErrorCode.OTP_INVALID || e.code == ErrorCode.OTP_EXPIRED)) {
          _step = _Step.otp;
          _code.clear();
        }
      });
    }
  }

  @override
  Widget build(BuildContext context) => PopScope(
    canPop: _step == _Step.welcome,
    onPopInvokedWithResult: (didPop, _) {
      if (!didPop) _go(_step == _Step.role ? _Step.otp : (_step == _Step.otp ? _Step.phone : _Step.welcome));
    },
    child: Scaffold(
      body: Stack(
        fit: StackFit.expand,
        children: [
          if (_step == _Step.welcome) ...[
            const Opacity(
              opacity: 0.5,
              child: IgnorePointer(child: ExcludeSemantics(child: TulparMap(traffic: false))),
            ),
            const DecoratedBox(
              decoration: BoxDecoration(
                gradient: LinearGradient(
                  begin: Alignment.bottomCenter,
                  end: Alignment.topCenter,
                  stops: [0.2, 0.6, 1],
                  colors: [T.canvas, Color(0xCC0B0F17), Color(0x4D0B0F17)],
                ),
              ),
            ),
          ],
          SafeArea(
            child: LayoutBuilder(
              builder: (context, box) => SingleChildScrollView(
                child: ConstrainedBox(
                  constraints: BoxConstraints(minHeight: box.maxHeight),
                  child: Column(
                    mainAxisAlignment: MainAxisAlignment.spaceBetween,
                    children: [
                      const Padding(padding: EdgeInsets.all(20), child: _Header()),
                      Padding(
                        padding: const EdgeInsets.fromLTRB(20, 12, 20, 24),
                        child: Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: _stepContent()),
                      ),
                    ],
                  ),
                ),
              ),
            ),
          ),
        ],
      ),
    ),
  );

  List<Widget> _stepContent() => switch (_step) {
    _Step.welcome => [
      const Align(
        alignment: Alignment.centerLeft,
        child: Pill('Bishkek · 42.8746° N', color: T.brand, dot: T.brand),
      ),
      const SizedBox(height: 12),
      Text(context.t('auth.welcomeTitle'), style: T.s(30, w: FontWeight.w700, height: 1.15)),
      const SizedBox(height: 10),
      Text(context.t('auth.welcomeSub'), style: T.s(14, color: T.muted, height: 1.45)),
      const SizedBox(height: 20),
      TButton(context.t('auth.continue'), icon: LucideIcons.arrowRight, height: 56, fontSize: 16, onPressed: () => _go(_Step.phone)),
      const SizedBox(height: 10),
      TButton(context.t('auth.trackLink'), icon: LucideIcons.link, kind: ButtonKind.outline, onPressed: () => openTrackDialog(context)),
    ],
    _Step.phone => [
      ..._title('auth.phoneTitle', context.t('auth.phoneSub')),
      ..._errorBox(),
      TextField(
        controller: _phone,
        autofocus: true,
        keyboardType: TextInputType.phone,
        autofillHints: const [AutofillHints.telephoneNumber],
        inputFormatters: [FilteringTextInputFormatter.allow(RegExp(r'[\d+\-() ]')), LengthLimitingTextInputFormatter(22)],
        style: T.mono(18),
        onSubmitted: (_) => _sendOtp(),
        decoration: InputDecoration(
          labelText: context.t('auth.phone'),
          hintText: '0700 12-34-56',
          hintStyle: T.mono(18, color: T.muted),
          prefixIcon: const Icon(LucideIcons.phone, size: 18, color: T.brand),
        ),
      ),
      const SizedBox(height: 16),
      _resendAt == null ? _sendButton(0) : Countdown(_resendAt!, (_, left) => _sendButton(left)),
      ..._testHint(),
    ],
    _Step.otp => [
      ..._title('auth.otpTitle', '${context.t('auth.otpSub')} ${prettyPhone(_otp!.normalizedPhone)}'),
      ..._errorBox(),
      _OtpField(controller: _code, onChanged: () => setState(() {}), onDone: _verify),
      const SizedBox(height: 8),
      Row(
        mainAxisAlignment: MainAxisAlignment.spaceBetween,
        children: [
          TextButton(
            onPressed: () => _go(_Step.phone),
            child: Text(
              context.t('c.back'),
              style: T.s(13, w: FontWeight.w600, color: T.muted),
            ),
          ),
          Countdown(
            _resendAt!,
            (_, left) => TextButton(
              onPressed: left > 0 ? null : _sendOtp,
              child: Text(
                left > 0 ? '${context.t('auth.resendIn')} $left ${context.t('c.sec')}' : context.t('auth.resendNow'),
                style: T.s(13, w: FontWeight.w600, color: left > 0 ? T.muted : T.brand),
              ),
            ),
          ),
        ],
      ),
      const SizedBox(height: 8),
      TButton(context.t('auth.verify'), height: 56, onPressed: _code.text.length == 6 ? _verify : null),
      ..._testHint(),
    ],
    _Step.role => [
      ..._title('auth.roleTitle', context.t('auth.roleSub')),
      ..._errorBox(),
      _RoleCard('commuter', LucideIcons.mapPin, T.brand, selected: _role == UserRole.COMMUTER, onTap: () => setState(() => _role = UserRole.COMMUTER)),
      const SizedBox(height: 10),
      _RoleCard('driver', LucideIcons.car, T.success, selected: _role == UserRole.DRIVER, onTap: () => setState(() => _role = UserRole.DRIVER)),
      if (_checked && _role == null)
        Padding(
          padding: const EdgeInsets.only(top: 6),
          child: Text(context.t('auth.roleTitle'), style: T.s(12, color: T.danger)),
        ),
      const SizedBox(height: 14),
      _nameField(_first, 'auth.firstName', AutofillHints.givenName),
      const SizedBox(height: 10),
      _nameField(_last, 'auth.lastName', AutofillHints.familyName),
      const SizedBox(height: 14),
      Text(
        context.t('auth.gender'),
        style: T.s(12, w: FontWeight.w600, color: T.muted),
      ),
      const SizedBox(height: 6),
      Segments<Gender>(items: {for (final g in Gender.values) g: context.t('gender.${g.name}')}, value: _gender, onChanged: (g) => setState(() => _gender = g)),
      const SizedBox(height: 8),
      Text(context.t('auth.genderHint'), style: T.s(12, color: T.muted, height: 1.4)),
      const SizedBox(height: 16),
      TButton(context.t('auth.create'), height: 56, onPressed: _verify),
    ],
  };

  List<Widget> _title(String key, String sub) => [
    Text(context.t(key), style: T.s(24, w: FontWeight.w700)),
    const SizedBox(height: 6),
    Text(sub, style: T.s(13, color: T.muted, height: 1.4)),
    const SizedBox(height: 16),
  ];

  List<Widget> _errorBox() => [
    if (_error != null) ...[Notice(errorText(context, _error!)), const SizedBox(height: 14)],
  ];

  List<Widget> _testHint() => [
    if (context.app.config.isMock) ...[const SizedBox(height: 16), Notice(context.t('auth.testHint'), color: T.accent, icon: LucideIcons.flaskConical)],
  ];

  Widget _sendButton(int left) => TButton(
    left > 0 && _error != null ? '${context.t('auth.resendIn')} $left ${context.t('c.sec')}' : context.t('auth.sendOtp'),
    height: 56,
    onPressed: left > 0 && _error != null ? null : _sendOtp,
  );

  Widget _nameField(TextEditingController c, String key, String hint) => TextField(
    controller: c,
    textCapitalization: TextCapitalization.words,
    autofillHints: [hint],
    onChanged: (_) => setState(() {}),
    style: T.s(15),
    decoration: InputDecoration(labelText: context.t(key), errorText: _checked && c.text.trim().isEmpty ? context.t('auth.required') : null),
  );
}

class _Header extends StatelessWidget {
  const _Header();
  @override
  Widget build(BuildContext context) => Row(
    children: [
      Container(
        width: 34,
        height: 34,
        decoration: BoxDecoration(
          color: T.brand.withValues(alpha: 0.2),
          borderRadius: BorderRadius.circular(10),
          border: Border.all(color: T.brand.withValues(alpha: 0.4)),
        ),
        child: const Icon(LucideIcons.navigation, size: 17, color: T.brand),
      ),
      const SizedBox(width: 8),
      Text('Tulpar', style: T.s(17, w: FontWeight.w700)),
      const Spacer(),
      const LangSwitch(),
    ],
  );
}

/// Шесть ячеек поверх одного поля ввода: так работают вставка кода и автозаполнение из SMS.
class _OtpField extends StatelessWidget {
  const _OtpField({required this.controller, required this.onChanged, required this.onDone});
  final TextEditingController controller;
  final VoidCallback onChanged, onDone;
  @override
  Widget build(BuildContext context) => SizedBox(
    height: 56,
    child: Stack(
      children: [
        ExcludeSemantics(
          child: Row(
            children: [
              for (var i = 0; i < 6; i++) ...[
                if (i > 0) const SizedBox(width: 8),
                Expanded(
                  child: Container(
                    alignment: Alignment.center,
                    decoration: BoxDecoration(
                      color: T.surface,
                      borderRadius: BorderRadius.circular(12),
                      border: Border.all(color: i == controller.text.length ? T.brand : T.border, width: i == controller.text.length ? 1.5 : 1),
                    ),
                    child: Text(i < controller.text.length ? controller.text[i] : '', style: T.mono(20)),
                  ),
                ),
              ],
            ],
          ),
        ),
        Positioned.fill(
          child: TextField(
            controller: controller,
            autofocus: true,
            showCursor: false,
            enableInteractiveSelection: false,
            keyboardType: TextInputType.number,
            autofillHints: const [AutofillHints.oneTimeCode],
            inputFormatters: [FilteringTextInputFormatter.digitsOnly, LengthLimitingTextInputFormatter(6)],
            onChanged: (_) => onChanged(),
            onSubmitted: (_) {
              if (controller.text.length == 6) onDone();
            },
            style: const TextStyle(color: Colors.transparent, fontSize: 1),
            decoration: InputDecoration(
              filled: false,
              border: InputBorder.none,
              enabledBorder: InputBorder.none,
              focusedBorder: InputBorder.none,
              hintText: context.t('auth.otpTitle'),
              hintStyle: const TextStyle(color: Colors.transparent),
            ),
          ),
        ),
      ],
    ),
  );
}

class _RoleCard extends StatelessWidget {
  const _RoleCard(this.textKey, this.icon, this.color, {required this.selected, required this.onTap});
  final String textKey;
  final IconData icon;
  final Color color;
  final bool selected;
  final VoidCallback onTap;
  @override
  Widget build(BuildContext context) => Semantics(
    selected: selected,
    button: true,
    child: TCard(
      border: selected ? color : T.border,
      color: selected ? Color.alphaBlend(color.withValues(alpha: 0.1), T.surface) : T.surface,
      onTap: onTap,
      child: Row(
        children: [
          Container(
            width: 46,
            height: 46,
            decoration: BoxDecoration(color: color.withValues(alpha: 0.15), borderRadius: BorderRadius.circular(12)),
            child: Icon(icon, color: color, size: 23),
          ),
          const SizedBox(width: 14),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(context.t('auth.$textKey'), style: T.s(16, w: FontWeight.w700)),
                const SizedBox(height: 2),
                Text(context.t('auth.${textKey}Desc'), style: T.s(12, color: T.muted)),
              ],
            ),
          ),
          if (selected) Icon(LucideIcons.circleCheck, color: color, size: 20),
        ],
      ),
    ),
  );
}
