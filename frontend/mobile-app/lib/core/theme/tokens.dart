import 'package:material_ui/material_ui.dart';

/// Цвета из макета «Tulpar Mobile App: Commuter & Driver». Тема одна, тёмная, как в макете.
abstract final class T {
  static const canvas = Color(0xFF0B0F17);
  static const surface = Color(0xFF131A26);
  static const elevated = Color(0xFF1C2636);
  static const border = Color(0xFF263348);
  static const text = Color(0xFFF8FAFC);
  static const muted = Color(0xFF94A3B8);
  static const brand = Color(0xFF14B8A6);
  static const accent = Color(0xFF3B82F6);
  static const women = Color(0xFFF472B6);
  static const success = Color(0xFF22C55E);
  static const warning = Color(0xFFF59E0B);
  static const danger = Color(0xFFEF4444);

  static const mapLand = Color(0xFF0B111C);
  static const mapRoad = Color(0xFF27364D);
  static const mapRoadMain = Color(0xFF3A4C69);
  static const mapRoadMinor = Color(0xFF1A2537);
  static const mapBuilding = Color(0xFF0F1622);
  static const mapWater = Color(0xFF12304A);
  static const mapPark = Color(0xFF102722);
  static const mapLabel = Color(0xFF7C8CA3);

  static TextStyle s(double size, {FontWeight w = FontWeight.w400, Color color = text, double? height}) =>
      TextStyle(fontFamily: 'Inter', fontSize: size, fontWeight: w, color: color, height: height);
  static TextStyle mono(double size, {FontWeight w = FontWeight.w700, Color color = text}) =>
      TextStyle(fontFamily: 'JetBrainsMono', fontSize: size, fontWeight: w, color: color);
}

ThemeData buildTheme() {
  const scheme = ColorScheme.dark(
    primary: T.brand,
    onPrimary: Colors.white,
    secondary: T.accent,
    surface: T.surface,
    onSurface: T.text,
    error: T.danger,
    outline: T.border,
  );
  OutlineInputBorder border(Color c) => OutlineInputBorder(
    borderRadius: BorderRadius.circular(12),
    borderSide: BorderSide(color: c),
  );
  return ThemeData(
    colorScheme: scheme,
    scaffoldBackgroundColor: T.canvas,
    fontFamily: 'Inter',
    appBarTheme: AppBarTheme(
      backgroundColor: T.canvas,
      foregroundColor: T.text,
      elevation: 0,
      scrolledUnderElevation: 0,
      titleTextStyle: T.s(18, w: FontWeight.w700),
    ),
    bottomSheetTheme: const BottomSheetThemeData(
      backgroundColor: T.surface,
      shape: RoundedRectangleBorder(
        side: BorderSide(color: T.border),
        borderRadius: BorderRadius.vertical(top: Radius.circular(20)),
      ),
    ),
    inputDecorationTheme: InputDecorationThemeData(
      filled: true,
      fillColor: T.elevated,
      hintStyle: T.s(14, color: T.muted),
      labelStyle: T.s(13, color: T.muted),
      errorMaxLines: 3,
      contentPadding: const EdgeInsets.symmetric(horizontal: 12, vertical: 14),
      enabledBorder: border(T.border),
      focusedBorder: border(T.brand),
      errorBorder: border(T.danger),
      focusedErrorBorder: border(T.danger),
    ),
  );
}
