import 'package:clock/clock.dart';

const _days = r'(?:Mon|Tue|Wed|Thu|Fri|Sat|Sun)';
const _months = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
final _httpDate = RegExp('^$_days, (\\d{2}) (\\w{3}) (\\d{4}) (\\d{2}):(\\d{2}):(\\d{2}) GMT\$');

DateTime? parseHttpDate(String? s) {
  final m = s == null ? null : _httpDate.firstMatch(s);
  final month = m == null ? -1 : _months.indexOf(m[2]!);
  if (month < 0) return null;
  return DateTime.utc(int.parse(m![3]!), month + 1, int.parse(m[1]!), int.parse(m[4]!), int.parse(m[5]!), int.parse(m[6]!));
}

/// Часы сервера по заголовку Date (раздел 1.2): отсчёт цены и оффера не зависит от неверных часов телефона.
class ServerClock {
  Duration _offset = Duration.zero;

  DateTime now() => clock.now().toUtc().add(_offset);

  int secondsUntil(DateTime t) {
    final ms = t.difference(now()).inMilliseconds;
    return ms <= 0 ? 0 : (ms + 999) ~/ 1000;
  }

  void sync(String? dateHeader, DateTime sentAt, DateTime receivedAt) {
    final t = parseHttpDate(dateHeader);
    if (t == null) return;
    // Date округлён до секунды и поставлен между отправкой и получением. Если он туда попадает, часы телефона верны.
    final fits = !t.isBefore(sentAt.subtract(const Duration(seconds: 1))) && !t.isAfter(receivedAt);
    final middle = sentAt.add(receivedAt.difference(sentAt) ~/ 2);
    _offset = fits ? Duration.zero : t.add(const Duration(milliseconds: 500)).difference(middle);
  }
}
