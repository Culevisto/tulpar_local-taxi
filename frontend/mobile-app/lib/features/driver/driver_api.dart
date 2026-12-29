import '../../core/models/json.dart';
import '../../core/network/api_client.dart';
import '../../core/util/geo.dart';
import 'driver_models.dart';

/// Раздел 7: анкета, смена, журнал комиссии.
class DriverApi {
  const DriverApi(this._c);
  final ApiClient _c;

  Future<DriverProfile> me() async => DriverProfile.fromJson(await _c.get('/drivers/me') as Json);

  /// Сбрасывает проверку, онлайн и одобрение машины.
  Future<DriverProfile> submitProfile({required String licenseNumber, required VehicleForm vehicle}) async =>
      DriverProfile.fromJson(await _c.put('/drivers/me/profile', body: {'licenseNumber': licenseNumber, 'vehicle': vehicle.toJson()}) as Json);

  Future<bool> setOnline(bool online, {GeoPoint? at}) async =>
      (await _c.post('/drivers/me/availability', body: {'online': online, 'lat': ?at?.lat, 'lng': ?at?.lng}) as Json).boolean('online');

  Future<(LedgerSummary, CursorPage<LedgerEntry>)> ledger({String? cursor, int limit = 20, DateTime? from, DateTime? to}) async {
    final j = await _c.get(
      '/drivers/me/ledger',
      query: {'cursor': cursor, 'limit': '$limit', 'from': from?.toUtc().toIso8601String(), 'to': to?.toUtc().toIso8601String()},
    ) as Json;
    return (LedgerSummary.fromJson(j.obj('summary')), CursorPage.fromJson(j, LedgerEntry.new));
  }
}
