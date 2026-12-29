// Коды ошибок написаны буква в букву как в контракте (раздел 2).
// ignore_for_file: constant_identifier_names
import '../models/json.dart';

enum ErrorCode {
  VALIDATION_ERROR,
  INVALID_KG_PHONE,
  OUTSIDE_SERVICE_AREA,
  UNAUTHORIZED,
  INVALID_CREDENTIALS,
  OTP_INVALID,
  OTP_EXPIRED,
  REFRESH_TOKEN_INVALID,
  FORBIDDEN,
  ACCOUNT_BLOCKED,
  WOMEN_OPTION_NOT_ELIGIBLE,
  DRIVER_NOT_VERIFIED,
  B2B_ORG_MEMBERSHIP_REQUIRED,
  RESOURCE_NOT_FOUND,
  ACTIVE_TRIP_ALREADY_EXISTS,
  QUOTE_EXPIRED,
  OFFER_EXPIRED_OR_TAKEN,
  INVALID_TRIP_TRANSITION,
  TRIP_CANCELLATION_THRESHOLD_EXCEEDED,
  RATING_ALREADY_SUBMITTED,
  IDEMPOTENCY_CONFLICT,
  SHARE_LINK_REVOKED_OR_EXPIRED,
  RATE_LIMIT_EXCEEDED,
  ROUTING_SERVICE_UNAVAILABLE,
  INTERNAL_SERVER_ERROR,
}

class FieldError {
  const FieldError(this.field, this.code, this.message);
  final String field, code, message;
}

enum FailureKind { server, network, unexpected }

class ApiException implements Exception {
  const ApiException({required this.kind, this.status, this.code, this.detail, this.traceId, this.fieldErrors = const [], this.retryAfterSeconds});

  const ApiException.network([String? detail]) : this(kind: FailureKind.network, detail: detail);
  const ApiException.unexpected({int? status, String? detail}) : this(kind: FailureKind.unexpected, status: status, detail: detail);

  final FailureKind kind;
  final int? status;
  final ErrorCode? code;
  final String? detail;
  final String? traceId;
  final List<FieldError> fieldErrors;
  final int? retryAfterSeconds;

  /// Сервер точно ответил отказом: повторять тот же запрос с тем же ключом бессмысленно.
  bool get isDefinitive => status != null && status! >= 400 && status! < 500 && status != 429 && status != 408;

  String? fieldMessage(String field) {
    for (final f in fieldErrors) {
      if (f.field == field || f.field.endsWith('.$field')) return f.message;
    }
    return null;
  }

  /// Разбор application/problem+json. Ответ не по контракту (например, HTML от прокси) тоже не роняет приложение.
  factory ApiException.fromProblem(int status, Object? body, {int? retryAfterSeconds}) {
    if (body is! Map) return ApiException(kind: FailureKind.unexpected, status: status, retryAfterSeconds: retryAfterSeconds);
    final j = body.cast<String, dynamic>();
    final code = j.enumOrNull('errorCode', ErrorCode.values);
    String? text(Object? v) => v is String ? v : null;
    return ApiException(
      kind: code == null ? FailureKind.unexpected : FailureKind.server,
      status: status,
      code: code,
      detail: text(j['detail']),
      traceId: text(j['traceId']),
      retryAfterSeconds: retryAfterSeconds,
      fieldErrors: [
        if (j['fieldErrors'] is List)
          for (final f in j['fieldErrors'] as List)
            if (f is Map) FieldError(text(f['field']) ?? '', text(f['code']) ?? '', text(f['message']) ?? ''),
      ],
    );
  }

  @override
  String toString() => 'ApiException($kind, $status, ${code?.name}, $detail)';
}
