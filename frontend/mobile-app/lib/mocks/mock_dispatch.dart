part of 'mock_server.dart';

/// Сколько секунд длится каждый статус, если поездка идёт сама.
const _phaseSeconds = {
  TripStatus.SEARCHING_DRIVER: 6,
  TripStatus.DRIVER_ASSIGNED: 5,
  TripStatus.DRIVER_EN_ROUTE: 20,
  TripStatus.DRIVER_ARRIVED: 8,
  TripStatus.IN_PROGRESS: 60,
};

/// Комиссия 3 % взята из макета. Настоящую ставку задаёт администратор, она видна в строке журнала.
const _ratePercent = 3;
int _commission(int total) => total * _ratePercent ~/ 100;

const _tariff = {
  // база, за км, за минуту, секунд до подачи, машин рядом
  'ECONOMY': (8000, 1500, 300, 180, 7),
  'COMFORT': (11000, 2000, 400, 240, 5),
  'BUSINESS': (20000, 3300, 600, 360, 2),
  'MINIVAN': (17000, 2800, 500, 420, 3),
};

extension MockDispatch on MockServer {
  // ---------------------------------------------------------------- цена и создание поездки

  Json _fare(String carClass, int meters, int freeFlowSeconds, int stops) {
    final (base, perKm, perMinute, _, _) = _tariff[carClass]!;
    int round(int tyiyn) => (tyiyn + 50) ~/ 100 * 100;
    return {
      'baseFareMinorUnits': base,
      'distanceFareMinorUnits': round(meters * perKm ~/ 1000),
      'timeFareMinorUnits': round(freeFlowSeconds * perMinute ~/ 60),
      'trafficAdjustmentMinorUnits': round(freeFlowSeconds * perMinute * 28 ~/ 6000),
      'multiStopFeeMinorUnits': (stops - 2) * 5000,
    };
  }

  int _sum(Json fare) => fare.values.fold(0, (a, b) => a + (b as int));

  String? _codeOf(Object? entryPointId) => kEntryPoints.where((e) => e.id == entryPointId).firstOrNull?.code;

  Json _newTrip({
    required String orderType,
    required String carClass,
    required bool womenOnly,
    required List<Json> stops,
    required String paymentMethod,
    required TripStatus status,
    String? id,
    String? commuterId,
    String? driverId,
    required Json commuter,
    Json? driver,
    String? comment,
    GeoPoint? driverFrom,
    DateTime? createdAt,
  }) {
    final points = [for (final s in stops) GeoPoint.fromJson(s)];
    final route = mockRoute(points);
    final meters = pathLength(route).round();
    final fare = _fare(carClass, meters, meters ~/ 10, stops.length);
    final from = driverFrom ?? GeoPoint(points.first.lat + 0.009, points.first.lng - 0.011);
    return {
      'id': id ?? MockServer.uuid.v4(),
      'commuterId': commuterId,
      'driverId': driverId,
      'commuter': commuter,
      'driver': driver,
      'status': status.name,
      'orderType': orderType,
      'carClass': carClass,
      'womenOnly': womenOnly,
      'comment': comment,
      'stops': [
        for (final s in stops)
          {
            ...s,
            'id': MockServer.uuid.v4(),
            'status': 'PENDING',
            'barrierCode': _codeOf(s['entryPointId']),
            'driverInstructions': kEntryPoints.where((e) => e.id == s['entryPointId']).firstOrNull?.hint.en,
          },
      ],
      'route': encodePolyline(route),
      'approach': encodePolyline(mockLeg(from, points.first)),
      'planned': meters,
      'covered': 0,
      'total': _sum(fare),
      'paymentMethod': paymentMethod,
      'paymentId': MockServer.uuid.v4(),
      'paymentStatus': 'PENDING',
      'createdAt': MockServer.iso(createdAt ?? now),
      'completedAt': null,
      'times': <String, dynamic>{},
      'organization': orderType == 'B2B_BATCH' ? kDemoOrganization : null,
      'share': null,
      'ratedBy': <dynamic>[],
      'outcome': 'NORMAL',
      'elapsed': 0.0,
      'wall': now.millisecondsSinceEpoch,
      'location': null,
      'eta': null,
    };
  }

  void _seedHistory(Json data) {
    final trips = data['trips'] as List;
    Json stop(int i, int n, String address, GeoPoint p, String? ep) => {
      'sequence': i,
      'type': i == 0 ? 'PICKUP' : (i == n - 1 ? 'DROPOFF' : 'WAYPOINT_DROPOFF'),
      'lat': p.lat,
      'lng': p.lng,
      'address': address,
      'entryPointId': ep,
    };
    (String, GeoPoint, String?) e(int i) => (kEntryPoints[i].name.en, kEntryPoints[i].point, kEntryPoints[i].id);
    (String, GeoPoint, String?) p(int i) => (kPlaces[i].title.en, kPlaces[i].point, null);
    final rows = <(int, TripStatus, String, List<(String, GeoPoint, String?)>, String)>[
      (2, TripStatus.COMPLETED, 'COMFORT', [e(1), e(0)], 'CASH'),
      (20, TripStatus.COMPLETED, 'MINIVAN', [e(2), e(3), p(12), e(0)], 'ORGANIZATION_INVOICE'),
      (44, TripStatus.CANCELLED, 'ECONOMY', [p(13), p(4)], 'CASH'),
      (70, TripStatus.COMPLETED, 'BUSINESS', [p(8), e(0)], 'MOCK_QR'),
      (96, TripStatus.NO_DRIVER_FOUND, 'ECONOMY', [p(6), p(5)], 'CASH'),
      for (var i = 0; i < 20; i++)
        (120 + i * 31, i % 5 == 3 ? TripStatus.CANCELLED : TripStatus.COMPLETED, CarClass.values[i % 3].name, [p(i * 3 % 15), p((i * 3 + 7) % 15)], 'CASH'),
    ];
    for (final u in (data['users'] as List).cast<Json>()) {
      final isDriver = u['role'] == 'DRIVER';
      var balance = 0;
      final ledger = <Json>[];
      for (final (hoursAgo, status, carClass, places, pay) in rows.reversed) {
        if (isDriver && status == TripStatus.NO_DRIVER_FOUND) continue;
        final women = u['gender'] == 'FEMALE';
        final t = _newTrip(
          orderType: places.length > 2 ? 'B2B_BATCH' : 'SINGLE',
          carClass: isDriver ? 'COMFORT' : carClass,
          womenOnly: false,
          stops: [for (var i = 0; i < places.length; i++) stop(i, places.length, places[i].$1, places[i].$2, places[i].$3)],
          paymentMethod: pay,
          status: status,
          commuterId: isDriver ? null : u['id'] as String,
          driverId: isDriver ? u['id'] as String : null,
          commuter: isDriver ? simulatedCommuter(women) : _person(u),
          driver: isDriver || status == TripStatus.NO_DRIVER_FOUND ? null : simulatedDriver(carClass, false),
          createdAt: now.subtract(Duration(hours: hoursAgo)),
        );
        if (status == TripStatus.COMPLETED) {
          t['paymentStatus'] = 'PAID';
          t['covered'] = t['planned'];
          final started = now.subtract(Duration(hours: hoursAgo));
          String after(int minutes) => MockServer.iso(started.add(Duration(minutes: minutes)));
          t['completedAt'] = after(24);
          t['times'] = {'assignedAt': after(1), 'arrivedAt': after(6), 'startedAt': after(8)};
          t['ratedBy'] = hoursAgo > 24 ? [u['id']] : <dynamic>[];
          for (final s in (t['stops'] as List).cast<Json>()) {
            s['status'] = 'COMPLETED';
          }
          if (isDriver) {
            final entry = _ledgerEntry(t);
            balance += entry['amountMinorUnits'] as int;
            ledger.insert(0, entry);
          }
        }
        if (status == TripStatus.CANCELLED) t['times'] = {'cancelledAt': MockServer.iso(now.subtract(Duration(hours: hoursAgo, minutes: -5)))};
        trips.add(t);
      }
      if (isDriver) {
        (data['ledger'] as Json)[u['id'] as String] = ledger;
        ((data['drivers'] as Json)[u['id']] as Json)['commissionBalanceMinorUnits'] = balance;
      }
    }
  }

  Json _person(Json u) => {'id': u['id'], 'firstName': u['firstName'], 'ratingAverage': u['ratingAverage'], 'phone': u['phone']};

  Json _ledgerEntry(Json t) {
    final total = t['total'] as int, fee = _commission(total);
    final (type, amount) = switch (t['paymentMethod']) {
      'CASH' => ('CASH_COMMISSION_DEBIT', -fee),
      'MOCK_QR' => ('QR_TRIP_CREDIT', total - fee),
      _ => ('B2B_TRIP_CREDIT', total - fee),
    };
    return {
      'id': MockServer.uuid.v4(),
      'type': type,
      'amountMinorUnits': amount,
      'tripId': t['id'],
      'commissionRatePercent': _ratePercent.toDouble(),
      'tripFareMinorUnits': total,
      'createdAt': t['completedAt'] ?? MockServer.iso(now),
      // Служебное, наружу не отдаём: из этого считаются итоги дня.
      'fee': fee,
    };
  }

  void _settle(Json t) {
    final driverId = t['driverId'];
    if (driverId == null) return;
    final entry = {..._ledgerEntry(t), 'createdAt': MockServer.iso(now)};
    ((db['ledger'] as Json).putIfAbsent(driverId as String, () => <dynamic>[]) as List).insert(0, entry);
    final d = drivers[driverId] as Json;
    d['commissionBalanceMinorUnits'] = (d['commissionBalanceMinorUnits'] as int) + (entry['amountMinorUnits'] as int);
  }

  // ---------------------------------------------------------------- движение во времени

  TripStatus _statusOf(Json t) => TripStatus.values.byName(t['status'] as String);

  void _setStatus(Json t, TripStatus s) {
    t['status'] = s.name;
    t['elapsed'] = 0.0;
    t['wall'] = now.millisecondsSinceEpoch;
    final moment = switch (s) {
      TripStatus.DRIVER_ASSIGNED => 'assignedAt',
      TripStatus.DRIVER_ARRIVED => 'arrivedAt',
      TripStatus.IN_PROGRESS => 'startedAt',
      TripStatus.CANCELLED => 'cancelledAt',
      _ => null,
    };
    if (moment != null) (t['times'] as Json)[moment] = MockServer.iso(now);
    if (s == TripStatus.IN_PROGRESS) ((t['stops'] as List).first as Json)['status'] = 'COMPLETED';
    if (s.isTerminal) {
      t['location'] = null;
      t['eta'] = null;
      if (s == TripStatus.COMPLETED) {
        t['covered'] = t['planned'];
        t['completedAt'] = MockServer.iso(now);
        for (final stop in (t['stops'] as List).cast<Json>()) {
          stop['status'] = 'COMPLETED';
        }
        if (t['paymentMethod'] == 'ORGANIZATION_INVOICE') _settle(t);
      }
    }
  }

  void advance() {
    for (final t in trips) {
      final wall = t['wall'] as int, ms = now.millisecondsSinceEpoch;
      if (_statusOf(t).isTerminal) {
        _payAfterTrip(t, ms - wall);
        continue;
      }
      var left = math.max(0, ms - wall) / 1000 * settings.speed;
      t['wall'] = ms;
      final auto = t['driverId'] == null || settings.autopilot;
      while (true) {
        final s = _statusOf(t), limit = _phaseSeconds[s]!.toDouble();
        final elapsed = (t['elapsed'] as num) + left;
        final cancelsNow = t['outcome'] == 'DRIVER_CANCELS' && s == TripStatus.DRIVER_EN_ROUTE && elapsed > limit / 2;
        if (cancelsNow) {
          _setStatus(t, TripStatus.CANCELLED);
          break;
        }
        if (!auto || elapsed < limit) {
          t['elapsed'] = elapsed;
          break;
        }
        left = elapsed - limit;
        _setStatus(t, switch (s) {
          TripStatus.SEARCHING_DRIVER => t['outcome'] == 'NO_DRIVER' ? TripStatus.NO_DRIVER_FOUND : TripStatus.DRIVER_ASSIGNED,
          _ => s.nextForDriver!,
        });
        if (_statusOf(t).isTerminal) break;
        if (_statusOf(t) == TripStatus.DRIVER_ASSIGNED) t['driver'] ??= simulatedDriver(t['carClass'] as String, t['womenOnly'] as bool);
      }
      _move(t, auto: auto);
    }
  }

  void _payAfterTrip(Json t, int msSinceEnd) {
    if (t['status'] != 'COMPLETED' || t['paymentStatus'] != 'PENDING' || msSinceEnd < 5000) return;
    // Вторая сторона поездки выдуманная: водитель сам подтверждает наличные, пассажир сам платит по QR.
    if (t['driverId'] == null && t['paymentMethod'] == 'CASH') t['paymentStatus'] = 'PAID';
    if (t['driverId'] != null && t['paymentMethod'] == 'MOCK_QR') {
      t['paymentStatus'] = 'PAID';
      _settle(t);
    }
  }

  void _move(Json t, {required bool auto}) {
    final s = _statusOf(t);
    if (s.isTerminal || s == TripStatus.SEARCHING_DRIVER) return;
    final k = math.min(1.0, (t['elapsed'] as num) / _phaseSeconds[s]!);
    final approach = decodePolyline(t['approach'] as String)!, route = decodePolyline(t['route'] as String)!;
    final (point, heading) = switch (s) {
      TripStatus.DRIVER_ASSIGNED => pointAlong(approach, 0),
      TripStatus.DRIVER_EN_ROUTE => pointAlong(approach, k),
      TripStatus.DRIVER_ARRIVED => pointAlong(approach, 1),
      _ => pointAlong(route, k),
    };
    t['location'] = {
      'lat': point.lat,
      'lng': point.lng,
      'heading': heading,
      'speedKmh': s == TripStatus.DRIVER_EN_ROUTE || s == TripStatus.IN_PROGRESS ? 34.0 : 0.0,
      'updatedAt': MockServer.iso(now),
    };
    if (s == TripStatus.IN_PROGRESS) {
      t['covered'] = ((t['planned'] as int) * k).round();
      t['eta'] = ((t['planned'] as int) / 8 * (1 - k)).round();
      for (final stop in (t['stops'] as List).cast<Json>()) {
        if (!(stop['type'] as String).startsWith('WAYPOINT') || stop['status'] == 'COMPLETED') continue;
        if (fractionAt(route, GeoPoint.fromJson(stop)) <= k) stop['status'] = auto ? 'COMPLETED' : 'REACHED';
      }
    } else {
      // Как у настоящего сервера: до начала поездки это длительность всей поездки, а не время подачи.
      t['eta'] = (t['planned'] as int) ~/ 8;
    }
  }

  bool _canCancel(Json t) {
    final s = _statusOf(t);
    return !s.isTerminal && (s != TripStatus.IN_PROGRESS || (t['covered'] as int) * 2 < (t['planned'] as int));
  }

  double _progress(Json t) => ((t['covered'] as int) * 1000 / (t['planned'] as int)).round() / 10;

  /// Где сейчас машина водителя: отсюда берёт координаты выдуманный GPS.
  (GeoPoint, double, double) simulatedPosition(String userId) {
    advance();
    final t = trips.where((t) => t['driverId'] == userId && !_statusOf(t).isTerminal).firstOrNull;
    final l = t?['location'] as Json?;
    if (l != null) {
      final moving = t!['status'] == 'IN_PROGRESS' || t['status'] == 'DRIVER_EN_ROUTE';
      return (GeoPoint.fromJson(l), (l['heading'] as num).toDouble(), moving ? 34 : 0);
    }
    final saved = (drivers[userId] as Json?)?['location'] as Json?;
    return (saved == null ? GeoPoint.center : GeoPoint.fromJson(saved), 0, 0);
  }

  // ---------------------------------------------------------------- STOMP

  void Function() addSubscriber(String? userId, String destination, void Function(Json) deliver) {
    final s = _Subscriber(userId, destination, deliver);
    _subscribers.add(s);
    _timer ??= Timer.periodic(const Duration(seconds: 1), (_) => tick());
    return () {
      _subscribers.remove(s);
      if (_subscribers.isEmpty) {
        _timer?.cancel();
        _timer = null;
      }
    };
  }

  void _publish(String? userId, String destination, Json event) {
    for (final s in [..._subscribers]) {
      if (s.destination == destination && s.userId == userId) s.deliver((jsonDecode(jsonEncode(event)) as Map).cast<String, dynamic>());
    }
  }

  void tick() {
    if (settings.offline) return;
    advance();
    announce();
    _ticks++;
    for (final t in trips) {
      if (_statusOf(t).isTerminal || t['location'] == null || _ticks.isOdd) continue;
      final l = t['location'] as Json;
      final common = {
        'lat': l['lat'],
        'lng': l['lng'],
        'heading': l['heading'],
        'etaSeconds': t['eta'],
        'progressPercent': _progress(t),
        'timestamp': MockServer.iso(now),
      };
      if (t['commuterId'] != null) {
        _publish(t['commuterId'] as String, '/user/queue/trips/${t['id']}', {
          'eventType': 'DRIVER_LOCATION_UPDATED',
          'tripId': t['id'],
          ...common,
          'speedKmh': 34,
          'coveredDistanceMeters': t['covered'],
          'cancellationAllowed': _canCancel(t),
        });
      }
      final token = (t['share'] as Json?)?['token'];
      if (token != null) _publish(null, '/topic/track/$token', {'eventType': 'TRACK_UPDATE', 'status': t['status'], ...common});
    }
    _dispatchOffers();
    if (_ticks % 5 == 0) save();
  }

  /// Рассылает события о переменах с прошлого раза.
  void announce() {
    for (final t in trips) {
      final id = t['id'] as String, status = t['status'] as String, payment = t['paymentStatus'] as String;
      final before = _announced[id];
      _announced[id] = (status, payment);
      if (before == null) continue;
      final destination = '/user/queue/trips/$id';
      final receivers = [t['commuterId'], t['driverId']].whereType<String>();
      if (before.$1 != status) {
        for (final u in receivers) {
          _publish(u, destination, {
            'eventType': 'TRIP_STATUS_CHANGED',
            'tripId': id,
            'previousStatus': before.$1,
            'status': status,
            'cancellationAllowed': _canCancel(t),
            'progressPercent': _progress(t),
            'timestamp': MockServer.iso(now),
          });
        }
        if (_statusOf(t).isTerminal) _terminateShare(t, status);
      }
      if (before.$2 != payment) {
        for (final u in receivers) {
          _publish(u, destination, {
            'eventType': 'PAYMENT_STATUS_CHANGED',
            'tripId': id,
            'paymentId': t['paymentId'],
            'paymentStatus': payment,
            'timestamp': MockServer.iso(now),
          });
        }
      }
    }
  }

  void _terminateShare(Json t, String status) {
    final share = t['share'] as Json?;
    if (share == null) return;
    _publish(null, '/topic/track/${share['token']}', {'eventType': 'TRACK_TERMINATED', 'status': status, 'completedAt': t['completedAt']});
  }

  void receive(String userId, String destination, Json body) {
    if (destination != '/app/driver/telemetry') return;
    final d = drivers[userId] as Json?;
    if (d == null || d['online'] != true || d['verificationStatus'] != 'VERIFIED') return;
    final p = GeoPoint.fromJson(body);
    if (!p.inServiceArea) return;
    for (final k in ['heading', 'speedKmh', 'accuracyMeters']) {
      if (body[k] != null) body.number(k);
    }
    body.time('recordedAt');
    if ((body.numOrNull('accuracyMeters') ?? 0) > 100) return;
    d['location'] = {'lat': p.lat, 'lng': p.lng};
    telemetryCount++;
  }

  // ---------------------------------------------------------------- офферы

  void sendOfferNow(String driverId) {
    _withdraw(driverId, 'TIMEOUT');
    _nextOfferAt[driverId] = now;
    _dispatchOffers();
  }

  void _withdraw(String driverId, String reason) {
    final o = _offers.remove(driverId);
    if (o != null) _publish(driverId, _offersQueue, {'eventType': 'DISPATCH_OFFER_CANCELLED', 'offerId': o['offerId'], 'reason': reason});
  }

  static const _offersQueue = '/user/queue/driver/offers';

  void _dispatchOffers() {
    for (final s in [..._subscribers]) {
      final id = s.userId;
      if (s.destination != _offersQueue || id == null) continue;
      final d = drivers[id] as Json?;
      final busy = trips.any((t) => t['driverId'] == id && !_statusOf(t).isTerminal);
      final ready = d != null && d['online'] == true && d['verificationStatus'] == 'VERIFIED' && (d['vehicle'] as Json?)?['approved'] == true && !busy;
      if (!ready) {
        _withdraw(id, 'TIMEOUT');
        _nextOfferAt.remove(id);
        continue;
      }
      final current = _offers[id];
      if (current != null) {
        if (now.isBefore(DateTime.parse(current['expiresAt'] as String))) continue;
        _withdraw(id, 'TIMEOUT');
        _nextOfferAt[id] = now.add(const Duration(seconds: 15));
        continue;
      }
      final at = _nextOfferAt.putIfAbsent(id, () => now.add(const Duration(seconds: 6)));
      if (now.isBefore(at)) continue;
      _offers[id] = _makeOffer(id, d);
      _nextOfferAt.remove(id);
      _publish(id, _offersQueue, (_offers[id]!['event'] as Json));
    }
  }

  Json _makeOffer(String driverId, Json d) {
    final kind = settings.nextOffer == 'CYCLE' ? const ['CASH', 'B2B', 'QR'][_offerNumber++ % 3] : settings.nextOffer;
    Json stop(int seq, String type, MockEntryPoint e) => {
      'sequence': seq,
      'type': type,
      'lat': e.point.lat,
      'lng': e.point.lng,
      'address': e.name.en,
      'entryPointId': e.id,
    };
    final e = kEntryPoints;
    final stops = switch (kind) {
      'B2B' => [stop(0, 'PICKUP', e[3]), stop(1, 'WAYPOINT_DROPOFF', e[2]), stop(2, 'WAYPOINT_PICKUP', e[1]), stop(3, 'DROPOFF', e[0])],
      'QR' => [stop(0, 'PICKUP', e[1]), stop(1, 'DROPOFF', e[3])],
      _ => [stop(0, 'PICKUP', e[0]), stop(1, 'DROPOFF', e[2])],
    };
    final women = d['womenVerified'] == true && kind != 'B2B';
    final from = d['location'] == null ? GeoPoint.center : GeoPoint.fromJson(d['location'] as Json);
    final (carClass, first) = ((d['vehicle'] as Json)['carClass'] as String, stops.first);
    final trip = _newTrip(
      orderType: kind == 'B2B' ? 'B2B_BATCH' : 'SINGLE',
      carClass: carClass,
      womenOnly: women,
      stops: stops,
      paymentMethod: switch (kind) {
        'B2B' => 'ORGANIZATION_INVOICE',
        'QR' => 'MOCK_QR',
        _ => 'CASH',
      },
      status: TripStatus.SEARCHING_DRIVER,
      driverId: driverId,
      commuter: simulatedCommuter(women || _random.nextBool()),
      driverFrom: from,
    );
    final approach = pathLength(decodePolyline(trip['approach'] as String)!).round();
    final offerId = MockServer.uuid.v4(), expiresAt = MockServer.iso(now.add(const Duration(seconds: 20)));
    return {
      'offerId': offerId,
      'expiresAt': expiresAt,
      'trip': trip,
      'event': {
        'eventType': 'DISPATCH_OFFER',
        'offerId': offerId,
        'tripId': trip['id'],
        'orderType': trip['orderType'],
        'carClass': carClass,
        'womenOnly': women,
        'lockedFareMinorUnits': trip['total'],
        'currency': 'KGS',
        'pickupDistanceMeters': approach,
        'pickupEtaSeconds': approach ~/ 8,
        'tripDistanceMeters': trip['planned'],
        'pickup': {'address': first['address'], 'barrierCode': _codeOf(first['entryPointId']), 'lat': first['lat'], 'lng': first['lng']},
        'stopsCount': stops.length,
        'expiresAt': expiresAt,
      },
    };
  }
}
