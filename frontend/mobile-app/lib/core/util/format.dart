/// Деньги приходят целым числом тыйынов: 24500 → «245 KGS», 24550 → «245.50 KGS». Дробей в расчётах нет.
String formatMoney(int minor, {String currency = 'KGS', bool sign = false}) {
  final abs = minor.abs();
  final tyiyn = abs % 100;
  final som = (abs ~/ 100).toString().replaceAllMapped(RegExp(r'\B(?=(\d{3})+$)'), (_) => '\u00A0');
  final prefix = minor < 0 ? '−' : (sign && minor > 0 ? '+' : '');
  return '$prefix$som${tyiyn == 0 ? '' : '.${tyiyn.toString().padLeft(2, '0')}'} $currency';
}

/// Раздел 1.3: +996XXXXXXXXX, 996XXXXXXXXX, 0XXXXXXXXX с пробелами, дефисами и скобками.
/// null: формат неверный. Список кодов операторов проверяет сервер, администратор может его менять.
String? normalizeKgPhone(String input) {
  final m = RegExp(r'^(?:\+?996|0)(\d{9})$').firstMatch(input.replaceAll(RegExp(r'[\s\-()]'), ''));
  return m == null ? null : '+996${m[1]}';
}

String prettyPhone(String e164) => e164.replaceFirstMapped(RegExp(r'^(\+996)(\d{3})(\d{3})(\d{3})$'), (m) => '${m[1]} ${m[2]} ${m[3]} ${m[4]}');

String formatMMSS(int seconds) {
  final s = seconds < 0 ? 0 : seconds;
  return '${(s ~/ 60).toString().padLeft(2, '0')}:${(s % 60).toString().padLeft(2, '0')}';
}

const _months = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

/// Сервер отдаёт UTC, показываем время Бишкека (UTC+6 круглый год).
String formatDateTime(DateTime time, String lang) {
  final d = time.toUtc().add(const Duration(hours: 6));
  String p(int n) => n.toString().padLeft(2, '0');
  final hm = '${p(d.hour)}:${p(d.minute)}';
  return lang == 'ky' ? '${p(d.day)}.${p(d.month)}.${d.year} · $hm' : '${d.day} ${_months[d.month - 1]} ${d.year} · $hm';
}

String formatDistance(int meters, String m, String km) => meters < 1000 ? '$meters $m' : '${meters ~/ 1000}.${(meters % 1000) ~/ 100} $km';

int minutesUp(int seconds) => seconds <= 0 ? 0 : (seconds + 59) ~/ 60;
