import '../../core/models/enums.dart';
import '../../core/models/json.dart';
import '../../core/network/api_client.dart';

class QrIntent {
  const QrIntent(this.paymentId, this.status, this.amountMinor, this.currency, this.qrPayload, this.expiresAt);
  final String paymentId, currency, qrPayload;
  final PaymentStatus? status;
  final int amountMinor;
  final DateTime expiresAt;

  factory QrIntent.fromJson(Json j) => QrIntent(
    j.str('paymentId'),
    j.enumOrNull('status', PaymentStatus.values),
    j.integer('amountMinorUnits'),
    j.str('currency'),
    j.str('qrPayload'),
    j.time('expiresAt'),
  );
}

class PaymentsApi {
  const PaymentsApi(this._c);
  final ApiClient _c;

  Future<QrIntent> qrIntent(String tripId) async => QrIntent.fromJson(await _c.postIdempotent('/trips/$tripId/payment/qr-intent') as Json);

  /// Только не в prod: там сервер отвечает 403.
  Future<PaymentStatus?> mockConfirm(String paymentId, {required bool success}) async =>
      (await _c.postIdempotent('/payments/$paymentId/mock-confirm', body: {'outcome': success ? 'SUCCESS' : 'FAILED'}) as Json).enumOrNull(
        'status',
        PaymentStatus.values,
      );

  /// Водитель подтвердил наличные. Возвращает списанную комиссию в тыйынах.
  Future<int> confirmCash(String tripId) async =>
      (await _c.postIdempotent('/trips/$tripId/payment/confirm-cash') as Json).integer('commissionDebitedMinorUnits');
}
