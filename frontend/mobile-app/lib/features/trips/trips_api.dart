import '../../core/models/enums.dart';
import '../../core/models/json.dart';
import '../../core/network/api_client.dart';
import '../../core/util/geo.dart';
import 'trip_models.dart';

/// Разделы 6 и 8: поездка, оценка, жалоба.
class TripsApi {
  const TripsApi(this._c);
  final ApiClient _c;

  Future<TripDto> create({required String quoteId, required PaymentMethod paymentMethod, String? comment}) async =>
      TripDto.fromJson(await _c.postIdempotent('/trips', body: {'quoteId': quoteId, 'paymentMethod': paymentMethod.name, 'comment': ?comment}) as Json);

  /// null: активной поездки нет, сервер ответил 204 No Content.
  Future<TripDto?> active() async {
    final j = await _c.get('/trips/active');
    return j == null ? null : TripDto.fromJson(j as Json);
  }

  Future<TripDto> byId(String id) async => TripDto.fromJson(await _c.get('/trips/$id') as Json);

  Future<CursorPage<TripSummary>> history({TripStatus? status, String? cursor, int limit = 20}) async =>
      CursorPage.fromJson(await _c.get('/trips', query: {'status': status?.name, 'cursor': cursor, 'limit': '$limit'}) as Json, TripSummary.fromJson);

  /// [reason] обязательна, до 300 символов.
  Future<TripDto> cancel(String id, String reason) async => TripDto.fromJson(await _c.post('/trips/$id/cancel', body: {'reason': reason}) as Json);

  Future<TripDto> acceptOffer(String tripId, String offerId) async =>
      TripDto.fromJson(await _c.postIdempotent('/trips/$tripId/offers/$offerId/accept') as Json);

  Future<void> declineOffer(String tripId, String offerId, {String? reason}) =>
      _c.post('/trips/$tripId/offers/$offerId/decline', body: reason == null ? null : {'reason': reason});

  Future<TripDto> setStatus(String id, TripStatus target, {GeoPoint? at}) async =>
      TripDto.fromJson(await _c.post('/trips/$id/status', body: {'targetStatus': target.name, 'lat': ?at?.lat, 'lng': ?at?.lng}) as Json);

  Future<TripDto> completeStop(String tripId, String stopId) async => TripDto.fromJson(await _c.post('/trips/$tripId/stops/$stopId/complete') as Json);

  Future<void> rate(String tripId, int score, String? comment) => _c.post('/trips/$tripId/ratings', body: {'score': score, 'comment': ?comment});

  Future<void> complain(String tripId, String category, String description) =>
      _c.post('/complaints', body: {'tripId': tripId, 'category': category, 'description': description});
}

/// Стандартный набор категорий жалоб от команды бэкенда. Сервер принимает любую строку до 32 символов.
const kComplaintCategories = ['SAFETY', 'BEHAVIOR', 'ROUTE', 'PAYMENT', 'VEHICLE', 'OTHER'];
