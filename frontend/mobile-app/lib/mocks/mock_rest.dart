part of 'mock_server.dart';

class _Fail implements Exception {
  const _Fail(this.status, this.code, this.detail, {this.fields = const [], this.retryAfter});
  final int status;
  final ErrorCode code;
  final String detail;
  final List<Json> fields;
  final int? retryAfter;
}

/// HTTP-статус каждого кода, раздел 2.
int mockStatusOf(ErrorCode c) => switch (c) {
  ErrorCode.VALIDATION_ERROR || ErrorCode.INVALID_KG_PHONE || ErrorCode.OUTSIDE_SERVICE_AREA => 400,
  ErrorCode.UNAUTHORIZED || ErrorCode.INVALID_CREDENTIALS || ErrorCode.OTP_INVALID || ErrorCode.OTP_EXPIRED || ErrorCode.REFRESH_TOKEN_INVALID => 401,
  ErrorCode.FORBIDDEN ||
  ErrorCode.ACCOUNT_BLOCKED ||
  ErrorCode.WOMEN_OPTION_NOT_ELIGIBLE ||
  ErrorCode.DRIVER_NOT_VERIFIED ||
  ErrorCode.B2B_ORG_MEMBERSHIP_REQUIRED => 403,
  ErrorCode.RESOURCE_NOT_FOUND => 404,
  ErrorCode.SHARE_LINK_REVOKED_OR_EXPIRED => 410,
  ErrorCode.RATE_LIMIT_EXCEEDED => 429,
  ErrorCode.INTERNAL_SERVER_ERROR => 500,
  ErrorCode.ROUTING_SERVICE_UNAVAILABLE => 502,
  _ => 409,
};

Never _fail(ErrorCode code, String detail, {List<Json> fields = const [], int? retryAfter}) =>
    throw _Fail(mockStatusOf(code), code, detail, fields: fields, retryAfter: retryAfter);

Never _invalid(String field, String message) => _fail(
  ErrorCode.VALIDATION_ERROR,
  message,
  fields: [
    {'field': field, 'code': 'INVALID', 'message': message},
  ],
);

final _uuidV4 = RegExp(r'^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$', caseSensitive: false);

class _Request {
  _Request(this.method, this.path, this.query, this.headers, this.body, this.lang);
  final String method, path, lang;
  final Map<String, String> query, headers;
  final Json body;
  String get at => '$method $path';
}

extension MockRest on MockServer {
  /// Точка входа для MockHttpClient. [path]: адрес после /api/v1.
  Future<MockResponse> handle(String method, String path, Map<String, String> query, Map<String, String> headers, String body) async {
    final requestId = headers['x-request-id'] ?? MockServer.uuid.v4();
    try {
      advance();
      final injected = settings.nextError;
      if (injected != null && !path.startsWith('/traffic') && path != '/auth/refresh') {
        settings.nextError = null;
        _fail(injected, 'Simulated error from the test panel.', retryAfter: injected == ErrorCode.RATE_LIMIT_EXCEEDED ? 30 : null);
      }
      final decoded = body.isEmpty ? <String, dynamic>{} : (jsonDecode(body) as Map).cast<String, dynamic>();
      final r = _route(_Request(method, path, query, headers, decoded, headers['accept-language'] == 'ky' ? 'ky' : 'en'));
      if (method != 'GET') {
        save();
        // Событие STOMP приходит чуть позже ответа, как с настоящего сервера.
        Timer(const Duration(milliseconds: 100), announce);
      }
      return r;
    } on _Fail catch (f) {
      return MockResponse(
        f.status,
        headers: {'content-type': 'application/problem+json', if (f.retryAfter != null) 'retry-after': '${f.retryAfter}'},
        json: {
          'type': 'https://tulpar.kg/errors/${f.code.name.toLowerCase().replaceAll('_', '-')}',
          'title': f.code.name,
          'status': f.status,
          'detail': f.detail,
          'errorCode': f.code.name,
          'traceId': requestId,
          'timestamp': MockServer.iso(now),
          if (f.fields.isNotEmpty) 'fieldErrors': f.fields,
        },
      );
    }
  }

  MockResponse _ok(Object? json, [int status = 200]) => MockResponse(status, json: json);
  static const _noContent = MockResponse(204);

  /// Пользователь по access-токену, null: токена нет или он истёк.
  Json? userByToken(String? header) {
    final a = (db['access'] as Json)[(header ?? '').replaceFirst('Bearer ', '')] as Json?;
    if (a == null || (a['expiresAt'] as int) <= now.millisecondsSinceEpoch) return null;
    return users.where((u) => u['id'] == a['userId']).firstOrNull;
  }

  Json? tripByShareToken(String token) => trips.where((t) => (t['share'] as Json?)?['token'] == token).firstOrNull;

  bool shareIsLive(Json t) {
    final s = t['share'] as Json;
    return s['active'] == true && now.isBefore(DateTime.parse(s['expiresAt'] as String));
  }

  Json _tokens(String userId, [String? family]) {
    final access = 'mock.${MockServer.uuid.v4()}', refresh = 'rt_mock_${MockServer.uuid.v4()}';
    final accessEnd = now.add(const Duration(minutes: 15)), refreshEnd = now.add(const Duration(days: 30));
    (db['access'] as Json)
      ..removeWhere((_, v) => ((v as Json)['expiresAt'] as int) < now.millisecondsSinceEpoch)
      ..[access] = {'userId': userId, 'expiresAt': accessEnd.millisecondsSinceEpoch};
    (db['refresh'] as Json)[refresh] = {
      'userId': userId,
      'family': family ?? MockServer.uuid.v4(),
      'used': false,
      'expiresAt': refreshEnd.millisecondsSinceEpoch,
    };
    return {
      'accessToken': access,
      'accessTokenExpiresAt': MockServer.iso(accessEnd),
      'refreshToken': refresh,
      'refreshTokenExpiresAt': MockServer.iso(refreshEnd),
    };
  }

  String _phone(Object? raw) {
    final p = normalizeKgPhone('${raw ?? ''}');
    if (p == null || !kPhonePrefixes.contains(p.substring(4, 7))) {
      const message = 'Phone number must be a valid Kyrgyz mobile number.';
      _fail(
        ErrorCode.INVALID_KG_PHONE,
        message,
        fields: [
          {'field': 'phone', 'code': 'INVALID_KG_PHONE', 'message': message},
        ],
      );
    }
    return p;
  }

  MockResponse _idempotent(_Request r, String userId, MockResponse Function() run) {
    final key = r.headers['idempotency-key'] ?? '';
    if (!_uuidV4.hasMatch(key)) _invalid('Idempotency-Key', 'Idempotency-Key header must be a UUID v4.');
    final idem = db['idem'] as Json, slot = '$userId:$key', hash = '${r.at} ${jsonEncode(r.body)}';
    final hit = idem[slot] as Json?;
    if (hit != null) {
      if (hit['hash'] != hash) _fail(ErrorCode.IDEMPOTENCY_CONFLICT, 'Idempotency-Key was reused with a different payload.');
      return _ok(hit['body'], hit['status'] as int);
    }
    final res = run();
    idem[slot] = {'hash': hash, 'status': res.status, 'body': res.json};
    return res;
  }

  GeoPoint _point(Map<String, String> q) {
    final lat = double.tryParse(q['lat'] ?? ''), lng = double.tryParse(q['lng'] ?? '');
    if (lat == null || lng == null) _invalid('lat', 'lat and lng are required.');
    return GeoPoint(lat, lng);
  }

  MockResponse _page(List<Json> all, Map<String, String> q, {Json extra = const {}, Json Function(Json)? view}) {
    final limit = int.parse(q['limit'] ?? '20');
    final cursor = q['cursor'];
    final from = cursor == null ? 0 : all.indexWhere((x) => x['id'] == utf8.decode(base64.decode(cursor))) + 1;
    final items = all.skip(from).take(limit).toList(), hasNext = from + limit < all.length;
    return _ok({
      ...extra,
      'items': [for (final i in items) view == null ? i : view(i)],
      'pageInfo': {'nextCursor': hasNext ? base64.encode(utf8.encode(items.last['id'] as String)) : null, 'hasNext': hasNext, 'limit': limit},
    });
  }

  // ---------------------------------------------------------------- ответы о поездке

  /// TripView.
  Json _tripDto(Json t, String viewer) {
    final s = _statusOf(t), share = t['share'] as Json?, times = t['times'] as Json;
    String? phone(Json p) => s.phonesVisible ? p['phone'] as String? : null;
    final c = t['commuter'] as Json;
    final d = t['driverId'] == null ? t['driver'] as Json? : _selfDriver(t['driverId'] as String);
    return {
      for (final k in ['id', 'status', 'orderType', 'carClass', 'womenOnly', 'paymentMethod', 'paymentStatus']) k: t[k],
      'currency': 'KGS',
      'lockedFareMinorUnits': t['total'],
      'plannedDistanceMeters': t['planned'],
      'coveredDistanceMeters': t['covered'],
      'progressPercent': _progress(t),
      'cancellationAllowed': _canCancel(t),
      'trafficSource': 'TOMTOM_LIVE',
      'routePolyline': t['route'],
      'stops': [
        for (final x in (t['stops'] as List).cast<Json>())
          {
            for (final k in ['id', 'sequence', 'type', 'status', 'lat', 'lng', 'address', 'barrierCode', 'driverInstructions']) k: x[k],
            'contactNote': null,
          },
      ],
      'commuter': {'id': c['id'], 'firstName': c['firstName'], 'ratingAverage': c['ratingAverage'], 'phone': phone(c)},
      'driver': d == null
          ? null
          : {
              for (final k in ['id', 'firstName', 'ratingAverage', 'womenVerified']) k: d[k],
              'phone': phone(d),
              'vehicle': {
                for (final k in ['make', 'model', 'color', 'plateNumber', 'carClass']) k: (d['vehicle'] as Json)[k],
              },
              'currentLocation': s.isTerminal ? null : t['location'],
            },
      'organization': t['organization'],
      'shareTrip': share == null || s.isTerminal || !shareIsLive(t) ? null : {'active': true, 'shareUrl': share['url'], 'expiresAt': share['expiresAt']},
      'myRatingSubmitted': (t['ratedBy'] as List).contains(viewer),
      'timestamps': {
        'createdAt': t['createdAt'],
        for (final k in ['assignedAt', 'arrivedAt', 'startedAt']) k: times[k],
        'completedAt': t['completedAt'],
        'cancelledAt': times['cancelledAt'],
      },
    };
  }

  Json _selfDriver(String id) => {
    ..._person(users.firstWhere((u) => u['id'] == id)),
    'womenVerified': (drivers[id] as Json)['womenVerified'],
    'vehicle': (drivers[id] as Json)['vehicle'],
  };

  /// TripSummaryView.
  Json _summaryDto(Json t, String viewer) => {
    for (final k in ['id', 'status', 'orderType', 'carClass']) k: t[k],
    'lockedFareMinorUnits': t['total'],
    'currency': 'KGS',
    'pickupAddress': ((t['stops'] as List).first as Json)['address'],
    'finalDropoffAddress': ((t['stops'] as List).last as Json)['address'],
    'createdAt': t['createdAt'],
    'completedAt': t['completedAt'],
    'myRatingSubmitted': (t['ratedBy'] as List).contains(viewer),
  };

  /// PublicTrackResponse: без фамилии, телефонов и цены.
  Json _trackDto(Json t) {
    final s = _statusOf(t), done = s.isTerminal, d = t['driver'] as Json?, l = t['location'] as Json?;
    final v = d?['vehicle'] as Json?;
    return {
      'status': t['status'],
      'driverFirstName': d?['firstName'],
      'vehicle': v == null
          ? null
          : {
              for (final k in ['make', 'model', 'color', 'plateNumber']) k: v[k],
            },
      'pickupAddress': ((t['stops'] as List).first as Json)['address'],
      'dropoffAddress': ((t['stops'] as List).last as Json)['address'],
      'progressPercent': _progress(t),
      'etaSeconds': done ? null : t['eta'],
      'routePolyline': done ? null : t['route'],
      'driverLocation': done || l == null ? null : ({...l}..remove('speedKmh')),
      'completedAt': t['completedAt'],
    };
  }

  // ---------------------------------------------------------------- маршруты

  MockResponse _route(_Request r) => _public(r) ?? _private(r, _auth(r));

  Json _auth(_Request r) {
    final u = userByToken(r.headers['authorization']);
    if (u == null) _fail(ErrorCode.UNAUTHORIZED, 'Access token is missing or expired.');
    if (u['status'] != 'ACTIVE') _fail(ErrorCode.ACCOUNT_BLOCKED, 'Account is blocked.');
    return u;
  }

  MockResponse? _public(_Request r) {
    final body = r.body;
    if (r.at == 'POST /auth/otp/request') {
      final phone = _phone(body['phone']);
      final rec = (db['otp'] as Json).putIfAbsent(phone, () => <String, dynamic>{'attempts': 0, 'expiresAt': 0, 'sent': <dynamic>[]}) as Json;
      final ms = now.millisecondsSinceEpoch;
      final sent = (rec['sent'] as List)..removeWhere((t) => ms - (t as int) > 3600000);
      if (sent.isNotEmpty && ms - (sent.last as int) < 60000) {
        _fail(ErrorCode.RATE_LIMIT_EXCEEDED, 'OTP cooldown is active.', retryAfter: (60000 - (ms - (sent.last as int)) + 999) ~/ 1000);
      }
      if (sent.length >= 5) _fail(ErrorCode.RATE_LIMIT_EXCEEDED, 'Hourly OTP limit reached.', retryAfter: (3600000 - (ms - (sent.first as int)) + 999) ~/ 1000);
      sent.add(ms);
      rec
        ..['attempts'] = 0
        ..['expiresAt'] = ms + 300000;
      return _ok({'normalizedPhone': phone, 'expiresInSeconds': 300, 'resendCooldownSeconds': 60, 'isExistingUser': users.any((u) => u['phone'] == phone)});
    }
    if (r.at == 'POST /auth/otp/verify') {
      final phone = _phone(body['phone']);
      final rec = (db['otp'] as Json)[phone] as Json?;
      if (rec == null || rec['expiresAt'] == 0 || (rec['attempts'] as int) >= 5) _fail(ErrorCode.OTP_INVALID, 'OTP code is missing or exhausted.');
      if ((rec['expiresAt'] as int) < now.millisecondsSinceEpoch) _fail(ErrorCode.OTP_EXPIRED, 'OTP code has expired.');
      if (body['otpCode'] != '123456') {
        rec['attempts'] = (rec['attempts'] as int) + 1;
        _fail(ErrorCode.OTP_INVALID, 'OTP code is wrong.');
      }
      var user = users.where((u) => u['phone'] == phone).firstOrNull;
      if (user == null) {
        final missing = [
          for (final f in ['role', 'firstName', 'lastName'])
            if ('${body[f] ?? ''}'.trim().isEmpty) f,
        ];
        if (missing.isNotEmpty) {
          _fail(
            ErrorCode.VALIDATION_ERROR,
            'New users must send role, firstName and lastName.',
            fields: [
              for (final f in missing) {'field': f, 'code': 'REQUIRED', 'message': '$f is required.'},
            ],
          );
        }
        if (body['role'] != 'COMMUTER' && body['role'] != 'DRIVER') _invalid('role', 'role must be COMMUTER or DRIVER.');
        final gender = body['gender'] ?? 'UNSPECIFIED';
        user = {
          'id': MockServer.uuid.v4(),
          'phone': phone,
          'role': body['role'],
          'firstName': body['firstName'],
          'lastName': body['lastName'],
          'gender': gender,
          'womenOptionEligible': body['role'] == 'COMMUTER' && gender == 'FEMALE',
          'status': 'ACTIVE',
          'ratingAverage': 0,
          'ratingCount': 0,
          'organization': null,
        };
        (db['users'] as List).add(user);
        if (user['role'] == 'DRIVER') {
          drivers[user['id'] as String] = <String, dynamic>{
            'driverId': user['id'],
            'verificationStatus': 'UNSUBMITTED',
            'rejectionReason': null,
            'online': false,
            'womenVerified': false,
            'licenseNumber': null,
            'commissionBalanceMinorUnits': 0,
            'vehicle': null,
            'location': null,
          };
        }
      }
      rec['expiresAt'] = 0;
      return _ok({..._tokens(user['id'] as String), 'user': user});
    }
    if (r.at == 'POST /auth/refresh') {
      final all = db['refresh'] as Json, token = all[body['refreshToken']] as Json?;
      if (token == null || (token['expiresAt'] as int) < now.millisecondsSinceEpoch) _fail(ErrorCode.REFRESH_TOKEN_INVALID, 'Refresh token is invalid.');
      if (token['used'] == true) {
        all.removeWhere((_, v) => (v as Json)['family'] == token['family']);
        _fail(ErrorCode.REFRESH_TOKEN_INVALID, 'Refresh token was reused; the token family is revoked.');
      }
      token['used'] = true;
      return _ok(_tokens(token['userId'] as String, token['family'] as String));
    }
    final track = RegExp(r'^GET /trips/track/([^/]+)$').firstMatch(r.at);
    if (track != null) {
      final t = tripByShareToken(Uri.decodeComponent(track[1]!));
      if (t == null) _fail(ErrorCode.RESOURCE_NOT_FOUND, 'Share token does not exist.');
      if (!shareIsLive(t)) _fail(ErrorCode.SHARE_LINK_REVOKED_OR_EXPIRED, 'Share link was revoked or expired.');
      return _ok(_trackDto(t));
    }
    return null;
  }

  MockResponse _private(_Request r, Json user) {
    final body = r.body, userId = user['id'] as String;
    switch (r.at) {
      case 'POST /auth/logout':
        (db['refresh'] as Json).remove(body['refreshToken']);
        (db['push'] as Json).remove(body['deviceId']);
        return _noContent;
      case 'GET /users/me':
        return _ok(user);
      case 'PATCH /users/me':
        for (final f in ['firstName', 'lastName']) {
          if (!body.containsKey(f)) continue;
          if ('${body[f]}'.trim().isEmpty) _invalid(f, '$f must not be blank.');
          user[f] = body[f];
        }
        final locale = body['preferredLocale'];
        if (locale != null && locale != 'en' && locale != 'ky') _invalid('preferredLocale', 'preferredLocale must be en or ky.');
        return _ok(user);
      case 'POST /devices/push-token':
        for (final f in ['deviceId', 'platform', 'pushToken', 'appVersion']) {
          if ('${body[f] ?? ''}'.isEmpty) _invalid(f, '$f is required.');
        }
        (db['push'] as Json)[body['deviceId'] as String] = {...body, 'userId': userId};
        return _noContent;
    }
    return _geo(r) ?? (user['role'] == 'DRIVER' ? _driver(r, userId) : _commuter(r, user)) ?? _trip(r, userId);
  }

  MockResponse? _geo(_Request r) {
    final lang = r.lang;
    List<(MockEntryPoint, int)> near(GeoPoint p) => [for (final e in kEntryPoints) (e, e.point.distanceTo(p).round())]..sort((a, b) => a.$2.compareTo(b.$2));
    Json entry(MockEntryPoint e) => {'id': e.id, 'name': e.name.of(lang), 'barrierCode': e.code, 'lat': e.point.lat, 'lng': e.point.lng};
    switch (r.at) {
      case 'GET /geo/search':
        final q = (r.query['q'] ?? '').trim().toLowerCase();
        if (q.length < 2) _invalid('q', 'q must have at least 2 characters.');
        final found = kPlaces.where((p) => '${p.title.en} ${p.title.ky} ${p.subtitle.en} ${p.subtitle.ky} ${p.keywords}'.toLowerCase().contains(q));
        return _ok({
          'items': [
            for (final p in found.take(int.parse(r.query['limit'] ?? '6')))
              {
                'placeId': p.id,
                'title': p.title.of(lang),
                'subtitle': p.subtitle.of(lang),
                'lat': p.point.lat,
                'lng': p.point.lng,
                'matchedEntryPoints': [
                  for (final e in kEntryPoints)
                    if (e.point.distanceTo(p.point) < 150) entry(e),
                ],
              },
          ],
        });
      case 'GET /geo/reverse':
        final p = _point(r.query);
        if (!p.inServiceArea) _fail(ErrorCode.OUTSIDE_SERVICE_AREA, 'Point is outside the Bishkek service area.');
        final (e, d) = near(p).first;
        final place = kPlaces.reduce((a, b) => a.point.distanceTo(p) < b.point.distanceTo(p) ? a : b);
        return _ok({
          'formattedAddress': place.point.distanceTo(p) < 120 ? place.title.of(lang) : nearestCorner(p, lang),
          'lat': p.lat,
          'lng': p.lng,
          'nearestEntryPoint': d <= 500 ? {...entry(e), 'distanceMeters': d} : null,
        });
      case 'GET /entry-points/nearby':
        final p = _point(r.query), radius = int.parse(r.query['radiusMeters'] ?? '500');
        if (radius > 2000) _invalid('radiusMeters', 'radiusMeters must be at most 2000.');
        return _ok({
          'items': [
            for (final (e, d) in near(p))
              if (d <= radius) {...entry(e), 'address': e.address.of(lang), 'driverInstructions': e.hint.of(lang), 'distanceMeters': d},
          ],
        });
    }
    return null;
  }

  MockResponse? _commuter(_Request r, Json user) {
    final body = r.body, userId = user['id'] as String;
    if (r.at == 'POST /pricing/quote') {
      final stops = (body['stops'] as List? ?? []).cast<Json>(), b2b = body['orderType'] == 'B2B_BATCH';
      if (b2b ? stops.length < 3 || stops.length > 4 : stops.length != 2) {
        _invalid('stops', b2b ? 'B2B_BATCH requires 3 or 4 stops.' : 'SINGLE requires exactly 2 stops.');
      }
      for (final (i, s) in stops.indexed) {
        final type = '${s['type']}';
        final ok = i == 0 ? type == 'PICKUP' : (i == stops.length - 1 ? type == 'DROPOFF' : type.startsWith('WAYPOINT_'));
        if (!ok || s['sequence'] != i) _invalid('stops', 'Stop types or sequence are invalid.');
        final extra = s.keys.where((k) => !const ['sequence', 'type', 'lat', 'lng', 'address', 'entryPointId'].contains(k));
        if (extra.isNotEmpty) _invalid('stops.${extra.first}', 'Unknown stop field.');
        if (!GeoPoint.fromJson(s).inServiceArea) _fail(ErrorCode.OUTSIDE_SERVICE_AREA, 'A stop is outside the Bishkek service area.');
      }
      final women = body['womenOnly'] == true;
      if (women && user['womenOptionEligible'] != true) _fail(ErrorCode.WOMEN_OPTION_NOT_ELIGIBLE, 'Commuter is not eligible for womenOnly.');
      if (b2b && (user['organization'] as Json?)?['id'] != body['organizationId'] || b2b && body['organizationId'] == null) {
        _fail(ErrorCode.B2B_ORG_MEMBERSHIP_REQUIRED, 'Active organization membership is required.');
      }
      final route = mockRoute([for (final s in stops) GeoPoint.fromJson(s)]);
      final meters = pathLength(route).round();
      if (meters < 50) _invalid('stops', 'Stops are too close to each other.');
      final free = meters ~/ 10, expires = now.add(Duration(seconds: settings.quoteTtlSeconds));
      final saved = db['quotes'] as Json;
      saved.removeWhere((_, q) => now.difference(DateTime.parse((q as Json)['expiresAt'] as String)).inMinutes > 10);
      return _ok({
        'pricingVersion': 'mock-1',
        'distanceMeters': meters,
        'freeFlowDurationSeconds': free,
        'trafficAdjustedDurationSeconds': free * 128 ~/ 100,
        'congestionRatio': 1.28,
        'congestionLevel': 'MODERATE',
        'trafficSource': 'TOMTOM_LIVE',
        'routePolyline': encodePolyline(route),
        'expiresAt': MockServer.iso(expires),
        'quotes': [
          for (final c in CarClass.values)
            if (body['carClass'] == null || body['carClass'] == c.name)
              () {
                final fare = _fare(c.name, meters, free, stops.length), id = MockServer.uuid.v4();
                final (_, _, _, pickup, cars) = _tariff[c.name]!;
                saved[id] = {
                  'userId': userId,
                  'expiresAt': MockServer.iso(expires),
                  'carClass': c.name,
                  'orderType': body['orderType'],
                  'womenOnly': women,
                  'stops': stops,
                  'noCars': women && c.index >= 2,
                };
                return {
                  'quoteId': id,
                  'carClass': c.name,
                  'availableDriversNearby': women ? (c.index < 2 ? 1 : 0) : cars,
                  'estimatedPickupSeconds': women ? pickup + 120 : pickup,
                  'currency': 'KGS',
                  'totalAmountMinorUnits': _sum(fare),
                  'breakdown': fare,
                };
              }(),
        ],
      });
    }
    if (r.at == 'POST /trips') {
      return _idempotent(r, userId, () {
        if (trips.any((t) => t['commuterId'] == userId && !_statusOf(t).isTerminal)) {
          _fail(ErrorCode.ACTIVE_TRIP_ALREADY_EXISTS, 'Commuter already has an active trip.');
        }
        if ('${body['comment'] ?? ''}'.length > 300) _invalid('comment', 'comment must be at most 300 characters.');
        final q = (db['quotes'] as Json)[body['quoteId']] as Json?;
        if (q == null || q['userId'] != userId) _fail(ErrorCode.RESOURCE_NOT_FOUND, 'Quote does not exist.');
        if (now.isAfter(DateTime.parse(q['expiresAt'] as String))) _fail(ErrorCode.QUOTE_EXPIRED, 'Quote has expired.');
        final allowed = q['orderType'] == 'B2B_BATCH' ? const ['ORGANIZATION_INVOICE'] : const ['CASH', 'MOCK_QR'];
        if (!allowed.contains(body['paymentMethod'])) _invalid('paymentMethod', 'Payment method is not allowed for this order type.');
        final t = _newTrip(
          orderType: q['orderType'] as String,
          carClass: q['carClass'] as String,
          womenOnly: q['womenOnly'] as bool,
          stops: (q['stops'] as List).cast<Json>(),
          paymentMethod: body['paymentMethod'] as String,
          status: TripStatus.SEARCHING_DRIVER,
          commuterId: userId,
          commuter: _person(user),
          comment: body['comment'] as String?,
        )..['outcome'] = q['noCars'] == true ? 'NO_DRIVER' : settings.nextTrip;
        settings.nextTrip = 'NORMAL';
        (db['trips'] as List).add(t);
        _announced[t['id'] as String] = (t['status'] as String, 'PENDING');
        return _ok(_tripDto(t, userId), 201);
      });
    }
    final pay = RegExp(r'^POST /payments/([^/]+)/mock-confirm$').firstMatch(r.at);
    if (pay != null) {
      final t = trips.where((t) => t['paymentId'] == pay[1] && t['commuterId'] == userId).firstOrNull;
      if (t == null) _fail(ErrorCode.RESOURCE_NOT_FOUND, 'Payment does not exist.');
      return _idempotent(r, userId, () {
        if (body['outcome'] != 'SUCCESS' && body['outcome'] != 'FAILED') _invalid('outcome', 'outcome must be SUCCESS or FAILED.');
        if (t['paymentStatus'] == 'PAID') _fail(ErrorCode.INVALID_TRIP_TRANSITION, 'Payment is already completed.');
        final paid = body['outcome'] == 'SUCCESS';
        t['paymentStatus'] = paid ? 'PAID' : 'FAILED';
        return _ok({'paymentId': t['paymentId'], 'status': t['paymentStatus'], 'paidAt': paid ? MockServer.iso(now) : null});
      });
    }
    return null;
  }

  Json _profileDto(String userId) {
    final d = drivers[userId] as Json, u = users.firstWhere((u) => u['id'] == userId);
    return {...d, 'ratingAverage': u['ratingAverage'], 'ratingCount': u['ratingCount'], 'currency': 'KGS'}..remove('location');
  }

  MockResponse? _driver(_Request r, String userId) {
    final body = r.body, d = drivers[userId] as Json;
    switch (r.at) {
      case 'GET /drivers/me':
        return _ok(_profileDto(userId));
      case 'PUT /drivers/me/profile':
        final v = (body['vehicle'] as Map?)?.cast<String, dynamic>() ?? {};
        final bad = [
          if ('${body['licenseNumber'] ?? ''}'.trim().isEmpty) 'licenseNumber',
          for (final f in ['make', 'model', 'color', 'plateNumber'])
            if ('${v[f] ?? ''}'.trim().isEmpty) 'vehicle.$f',
          if (v['year'] is! int || (v['year'] as int) < 1990 || (v['year'] as int) > 2035) 'vehicle.year',
          if (v.enumOrNull('carClass', CarClass.values) == null) 'vehicle.carClass',
        ];
        if (bad.isNotEmpty) {
          _fail(
            ErrorCode.VALIDATION_ERROR,
            'Profile is not valid.',
            fields: [
              for (final f in bad) {'field': f, 'code': 'INVALID', 'message': '$f is not valid.'},
            ],
          );
        }
        final plate = '${v['plateNumber']}'.toLowerCase();
        if (drivers.entries.any((e) => e.key != userId && '${((e.value as Json)['vehicle'] as Json?)?['plateNumber']}'.toLowerCase() == plate)) {
          const message = 'Vehicle plate number is already registered.';
          _fail(
            ErrorCode.VALIDATION_ERROR,
            message,
            fields: [
              {'field': 'vehicle.plateNumber', 'code': 'DUPLICATE_PLATE', 'message': message},
            ],
          );
        }
        d
          ..['licenseNumber'] = body['licenseNumber']
          ..['vehicle'] = {'id': (d['vehicle'] as Json?)?['id'] ?? MockServer.uuid.v4(), ...v, 'approved': false}
          ..['verificationStatus'] = 'PENDING_VERIFICATION'
          ..['rejectionReason'] = null
          ..['online'] = false;
        return _ok(_profileDto(userId));
      case 'POST /drivers/me/availability':
        final online = body['online'];
        if (online is! bool) _invalid('online', 'online is required.');
        if (online) {
          if (d['verificationStatus'] != 'VERIFIED' || (d['vehicle'] as Json?)?['approved'] != true) {
            _fail(ErrorCode.DRIVER_NOT_VERIFIED, 'Driver is not verified.');
          }
          if (body['lat'] == null || body['lng'] == null) {
            if (d['location'] == null) _invalid('lat', 'lat and lng are required for the first online.');
          } else {
            final p = GeoPoint.fromJson(body);
            if (!p.inServiceArea) _fail(ErrorCode.OUTSIDE_SERVICE_AREA, 'Driver is outside the Bishkek service area.');
            d['location'] = {'lat': p.lat, 'lng': p.lng};
          }
        }
        d['online'] = online;
        return _ok({'online': online, 'updatedAt': MockServer.iso(now)});
      case 'GET /drivers/me/ledger':
        final all = ((db['ledger'] as Json)[userId] as List? ?? []).cast<Json>();
        bool inRange(Json e) {
          final t = DateTime.parse(e['createdAt'] as String), from = r.query['from'], to = r.query['to'];
          return (from == null || !t.isBefore(DateTime.parse(from))) && (to == null || !t.isAfter(DateTime.parse(to)));
        }
        const bishkek = Duration(hours: 6);
        final today = now.add(bishkek);
        final todays = all.where((e) {
          final t = DateTime.parse(e['createdAt'] as String).add(bishkek);
          return t.year == today.year && t.month == today.month && t.day == today.day;
        });
        return _page(
          all.where(inRange).toList(),
          r.query,
          extra: {
            'summary': {
              'currentBalanceMinorUnits': d['commissionBalanceMinorUnits'],
              'todayEarningsMinorUnits': todays.fold(0, (a, e) => a + (e['amountMinorUnits'] as int)),
              'todayCommissionMinorUnits': todays.fold(0, (a, e) => a + (e['fee'] as int)),
              'todayCompletedTrips': todays.length,
              'currency': 'KGS',
            },
          },
          view: (e) => {...e}..remove('fee'),
        );
    }
    final m = RegExp(r'^POST /trips/([^/]+)/offers/([^/]+)/(accept|decline)$').firstMatch(r.at);
    if (m == null) return null;
    MockResponse take() {
      final o = _offers[userId];
      if (o == null || o['offerId'] != m[2] || (o['trip'] as Json)['id'] != m[1] || now.isAfter(DateTime.parse(o['expiresAt'] as String))) {
        _fail(ErrorCode.OFFER_EXPIRED_OR_TAKEN, 'Offer expired or was taken by another driver.');
      }
      _offers.remove(userId);
      if (m[3] == 'decline') {
        _nextOfferAt[userId] = now.add(const Duration(seconds: 12));
        return _noContent;
      }
      final t = o['trip'] as Json;
      (db['trips'] as List).add(t);
      _setStatus(t, TripStatus.DRIVER_ASSIGNED);
      _move(t, auto: settings.autopilot);
      _announced[t['id'] as String] = (t['status'] as String, 'PENDING');
      return _ok(_tripDto(t, userId));
    }

    if (m[3] == 'decline') return take();
    if (d['verificationStatus'] != 'VERIFIED' || d['online'] != true) _fail(ErrorCode.DRIVER_NOT_VERIFIED, 'Driver must be verified and online.');
    return _idempotent(r, userId, take);
  }

  MockResponse _trip(_Request r, String userId) {
    final body = r.body;
    final mine = trips.where((t) => t['commuterId'] == userId || t['driverId'] == userId).toList();
    if (r.at == 'GET /trips/active') {
      final t = mine.where((t) => !_statusOf(t).isTerminal).firstOrNull;
      return t == null ? _noContent : _ok(_tripDto(t, userId));
    }
    if (r.at == 'GET /trips') {
      final status = r.query['status'];
      final list = mine.where((t) => status == null || t['status'] == status).toList()
        ..sort((a, b) => (b['createdAt'] as String).compareTo(a['createdAt'] as String));
      return _page(list, r.query, view: (t) => _summaryDto(t, userId));
    }
    if (r.at == 'POST /complaints') {
      final text = '${body['description'] ?? ''}';
      if (text.length < 5 || text.length > 2000) _invalid('description', 'description must be 5..2000 characters.');
      if ('${body['category'] ?? ''}'.isEmpty) _invalid('category', 'category is required.');
      if (!mine.any((t) => t['id'] == body['tripId'])) _fail(ErrorCode.RESOURCE_NOT_FOUND, 'Trip does not exist.');
      return _ok({'id': MockServer.uuid.v4(), 'status': 'OPEN', 'createdAt': MockServer.iso(now)}, 201);
    }
    final m = RegExp(r'^(GET|POST|DELETE) /trips/([^/]+)(/.+)?$').firstMatch(r.at);
    final t = m == null ? null : trips.where((t) => t['id'] == m[2]).firstOrNull;
    if (t == null) _fail(ErrorCode.RESOURCE_NOT_FOUND, 'No such resource: ${r.at}');
    if (!mine.contains(t)) _fail(ErrorCode.FORBIDDEN, 'Trip belongs to another user.');
    final s = _statusOf(t), isDriver = t['driverId'] == userId, action = '${m![1]} ${m[3] ?? ''}'.trim();
    final stop = RegExp(r'^POST /stops/([^/]+)/complete$').firstMatch(action);
    if (stop != null) {
      if (!isDriver) _fail(ErrorCode.FORBIDDEN, 'Only the assigned driver can do this.');
      final target = (t['stops'] as List).cast<Json>().where((x) => x['id'] == stop[1]).firstOrNull;
      if (target == null) _fail(ErrorCode.RESOURCE_NOT_FOUND, 'Stop does not exist.');
      if (s != TripStatus.IN_PROGRESS || t['orderType'] != 'B2B_BATCH' || target['status'] == 'COMPLETED') {
        _fail(ErrorCode.INVALID_TRIP_TRANSITION, 'Stop cannot be completed now.');
      }
      target['status'] = 'COMPLETED';
      return _ok(_tripDto(t, userId));
    }
    switch (action) {
      case 'GET':
        return _ok(_tripDto(t, userId));
      case 'POST /cancel':
        final reason = '${body['reason'] ?? ''}'.trim();
        if (reason.isEmpty || reason.length > 300) _invalid('reason', 'reason must be 1..300 characters.');
        if (s.isTerminal) _fail(ErrorCode.INVALID_TRIP_TRANSITION, 'Trip is already finished.');
        if (!_canCancel(t)) _fail(ErrorCode.TRIP_CANCELLATION_THRESHOLD_EXCEEDED, 'Cancellation is disabled once 50% or more of the planned route is covered.');
        _setStatus(t, TripStatus.CANCELLED);
        return _ok(_tripDto(t, userId));
      case 'POST /status' when isDriver:
        final target = body.enumOrNull('targetStatus', TripStatus.values);
        if (target == null) _invalid('targetStatus', 'targetStatus is not valid.');
        final openStop = (t['stops'] as List).cast<Json>().any((x) => (x['type'] as String).startsWith('WAYPOINT') && x['status'] != 'COMPLETED');
        if (s.nextForDriver != target || target == TripStatus.COMPLETED && openStop) {
          _fail(ErrorCode.INVALID_TRIP_TRANSITION, 'Transition ${s.name} -> ${target.name} is not allowed now.');
        }
        _setStatus(t, target);
        _move(t, auto: settings.autopilot);
        return _ok(_tripDto(t, userId));
      case 'POST /payment/confirm-cash' when isDriver:
        return _idempotent(r, userId, () {
          if (t['paymentMethod'] != 'CASH' || s != TripStatus.COMPLETED && s != TripStatus.IN_PROGRESS || t['paymentStatus'] == 'PAID') {
            _fail(ErrorCode.INVALID_TRIP_TRANSITION, 'Cash cannot be confirmed for this trip.');
          }
          t['paymentStatus'] = 'PAID';
          _settle(t);
          return _ok({
            'paymentId': t['paymentId'],
            'status': 'PAID',
            'commissionDebitedMinorUnits': _commission(t['total'] as int),
            'paidAt': MockServer.iso(now),
          });
        });
      case 'POST /payment/qr-intent' when !isDriver:
        return _idempotent(r, userId, () {
          if (t['paymentMethod'] != 'MOCK_QR') _invalid('paymentMethod', 'Trip is not paid by QR.');
          if (t['paymentStatus'] == 'PAID') _fail(ErrorCode.INVALID_TRIP_TRANSITION, 'Trip is already paid.');
          if (s != TripStatus.IN_PROGRESS && s != TripStatus.COMPLETED) _fail(ErrorCode.INVALID_TRIP_TRANSITION, 'QR payment is available from IN_PROGRESS.');
          t['paymentStatus'] = 'PENDING';
          return _ok({
            'paymentId': t['paymentId'],
            'provider': 'MOCK_QR',
            'status': 'PENDING',
            'amountMinorUnits': t['total'],
            'currency': 'KGS',
            'qrPayload': 'tulpar-mock-qr:${t['paymentId']}:${t['total']}',
            'expiresAt': MockServer.iso(now.add(const Duration(minutes: 5))),
          });
        });
      case 'POST /ratings':
        if (s != TripStatus.COMPLETED) _fail(ErrorCode.INVALID_TRIP_TRANSITION, 'Only completed trips can be rated.');
        if ((t['ratedBy'] as List).contains(userId)) _fail(ErrorCode.RATING_ALREADY_SUBMITTED, 'You already rated this trip.');
        final score = body['score'];
        if (score is! int || score < 1 || score > 5) _invalid('score', 'score must be 1..5.');
        (t['ratedBy'] as List).add(userId);
        return _ok({'id': MockServer.uuid.v4(), 'tripId': t['id'], 'score': score, 'comment': body['comment'] ?? '', 'createdAt': MockServer.iso(now)}, 201);
      case 'POST /share' when !isDriver:
        if (s.isTerminal) _fail(ErrorCode.INVALID_TRIP_TRANSITION, 'Trip is already finished.');
        final token = MockServer.uuid.v4().replaceAll('-', ''), url = 'https://tulpar.kg/track/$token';
        final expiresAt = MockServer.iso(now.add(const Duration(days: 1)));
        t['share'] = {'token': token, 'url': url, 'expiresAt': expiresAt, 'active': true};
        return _ok({'token': token, 'shareUrl': url, 'expiresAt': expiresAt}, 201);
      case 'DELETE /share' when !isDriver:
        if (t['share'] != null) {
          (t['share'] as Json)['active'] = false;
          _terminateShare(t, 'REVOKED');
        }
        return _noContent;
    }
    _fail(ErrorCode.FORBIDDEN, 'Not allowed for this role: $action');
  }
}
