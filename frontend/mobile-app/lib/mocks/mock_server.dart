import 'dart:async';
import 'dart:convert';
import 'dart:math' as math;
import 'dart:typed_data';

import 'package:clock/clock.dart' show clock;
import 'package:uuid/uuid.dart';

import '../core/models/enums.dart';
import '../core/models/json.dart';
import '../core/network/api_exception.dart' show ErrorCode;
import '../core/util/format.dart';
import '../core/util/geo.dart';
import 'mock_data.dart';
import 'mock_routes.dart';

part 'mock_dispatch.dart';
part 'mock_rest.dart';

/// Настройки пульта Test mode.
class MockSettings {
  /// NORMAL, NO_DRIVER или DRIVER_CANCELS: чем закончится следующий заказ пассажира.
  String nextTrip = 'NORMAL';

  /// CYCLE (по очереди), CASH, B2B или QR: какой оффер придёт водителю следующим.
  String nextOffer = 'CYCLE';
  int speed = 1;
  int quoteTtlSeconds = 300;
  ErrorCode? nextError;
  bool offline = false;

  /// Поездка водителя сама проходит все статусы, кнопки нажимать не нужно.
  bool autopilot = false;
}

class MockResponse {
  const MockResponse(this.status, {this.json, this.bytes, this.headers = const {}});
  final int status;
  final Object? json;
  final Uint8List? bytes;
  final Map<String, String> headers;
}

class _Subscriber {
  _Subscriber(this.userId, this.destination, this.deliver);
  final String? userId;
  final String destination;
  final void Function(Json) deliver;
}

/// Тестовый сервер внутри приложения. Отвечает на те же адреса и по тем же правилам контракта, что и настоящий.
///
/// Состояние хранится обычным JSON, чтобы пережить перезапуск приложения. Ход поездки зависит только от времени.
/// REST описан в mock_rest.dart, движение машин, офферы и события STOMP в mock_dispatch.dart.
class MockServer {
  MockServer({this.saved, this.persist}) {
    final raw = saved;
    if (raw != null) {
      try {
        db = jsonDecode(raw) as Json;
        // Данные прошлых версий приложения устроены иначе, их не переносим.
        if (db['version'] == _version) return;
      } catch (_) {
        // Испорченные данные: начинаем заново.
      }
    }
    db = _seed();
  }

  final String? saved;
  final void Function(String? json)? persist;
  final settings = MockSettings();
  static const _version = 2;
  late Json db;

  static const uuid = Uuid();
  final _random = math.Random(7);
  final List<_Subscriber> _subscribers = [];

  /// Что уже объявлено подписчикам: статус поездки и статус оплаты.
  final Map<String, (String, String)> _announced = {};

  /// Текущий оффер каждого водителя и время следующего.
  final Map<String, Json> _offers = {};
  final Map<String, DateTime> _nextOfferAt = {};
  int _offerNumber = 0, _ticks = 0;
  Timer? _timer;

  /// Соединения закрываются, когда на пульте выключают интернет.
  final Set<void Function()> closeLinks = {};

  /// Последняя телеметрия, которую прислало приложение водителя (видно на пульте).
  int telemetryCount = 0;

  DateTime get now => clock.now().toUtc();
  static String iso(DateTime t) => t.toUtc().toIso8601String().replaceFirst(RegExp(r'\.\d+Z$'), 'Z');

  List<Json> get users => (db['users'] as List).cast<Json>();
  List<Json> get trips => (db['trips'] as List).cast<Json>();
  Json get drivers => db['drivers'] as Json;

  Json _seed() {
    final users = seedUsers();
    return {
      'version': _version,
      'users': users,
      'drivers': {
        for (final u in users)
          if (u['role'] == 'DRIVER') u['id'] as String: seedDriver(u['id'] as String, women: u['gender'] == 'FEMALE'),
      },
      'otp': <String, dynamic>{},
      'access': <String, dynamic>{},
      'refresh': <String, dynamic>{},
      'quotes': <String, dynamic>{},
      'idem': <String, dynamic>{},
      'push': <String, dynamic>{},
      'ledger': <String, dynamic>{},
      'trips': <dynamic>[],
    }..let(_seedHistory);
  }

  void save() => persist?.call(jsonEncode(db));

  void reset() {
    db = _seed();
    _announced.clear();
    _offers.clear();
    _nextOfferAt.clear();
    telemetryCount = 0;
    save();
  }

  void setOffline(bool v) {
    settings.offline = v;
    if (v) {
      for (final close in [...closeLinks]) {
        close();
      }
    }
  }

  void expireAccessTokens() {
    for (final a in (db['access'] as Json).values) {
      (a as Json)['expiresAt'] = 0;
    }
  }

  void setVerification(String driverId, DriverVerification status) {
    final d = drivers[driverId] as Json;
    final ok = status == DriverVerification.VERIFIED;
    d['verificationStatus'] = status.name;
    d['rejectionReason'] = status == DriverVerification.REJECTED ? 'Vehicle plate photo blurry' : null;
    if (d['vehicle'] != null) (d['vehicle'] as Json)['approved'] = ok;
    if (!ok) d['online'] = false;
    save();
  }

  bool mayReceiveOffers(String? userId) => (drivers[userId] as Json?)?['verificationStatus'] == 'VERIFIED';

  void dispose() => _timer?.cancel();
}

extension _Let<T> on T {
  void let(void Function(T) f) => f(this);
}
