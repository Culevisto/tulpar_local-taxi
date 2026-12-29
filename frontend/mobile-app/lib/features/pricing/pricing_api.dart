import '../../core/models/json.dart';
import '../../core/network/api_client.dart';
import 'pricing_models.dart';

class PricingApi {
  const PricingApi(this._c);
  final ApiClient _c;

  Future<QuoteResponse> quote(QuoteRequest r) async => QuoteResponse.fromJson(await _c.post('/pricing/quote', body: r.toJson()) as Json);
}
