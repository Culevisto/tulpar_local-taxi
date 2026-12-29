import '../../core/models/enums.dart';
import '../../core/models/json.dart';
import '../../core/network/api_client.dart';
import '../../core/network/token_manager.dart';
import 'auth_models.dart';

/// Раздел 3: вход, профиль, устройства.
class AuthApi {
  const AuthApi(this._c);
  final ApiClient _c;

  Future<OtpRequestResult> requestOtp(String phone) async =>
      OtpRequestResult.fromJson(await _c.post('/auth/otp/request', body: {'phone': phone}, auth: false) as Json);

  /// role, firstName, lastName и gender нужны только новому пользователю.
  Future<(Tokens, UserDto)> verifyOtp({
    required String phone,
    required String code,
    UserRole? role,
    String? firstName,
    String? lastName,
    Gender? gender,
  }) async {
    final j = await _c.post(
      '/auth/otp/verify',
      auth: false,
      body: {'phone': phone, 'otpCode': code, 'role': ?role?.name, 'firstName': ?firstName, 'lastName': ?lastName, 'gender': ?gender?.name},
    ) as Json;
    return (Tokens.fromJson(j), UserDto.fromJson(j.obj('user')));
  }

  Future<void> logout({required String refreshToken, required String deviceId}) =>
      _c.post('/auth/logout', body: {'refreshToken': refreshToken, 'deviceId': deviceId});

  Future<UserDto> me() async => UserDto.fromJson(await _c.get('/users/me') as Json);

  Future<UserDto> updateMe({String? firstName, String? lastName, String? preferredLocale}) async =>
      UserDto.fromJson(await _c.patch('/users/me', body: {'firstName': ?firstName, 'lastName': ?lastName, 'preferredLocale': ?preferredLocale}) as Json);

  Future<void> registerPushToken({required String deviceId, required Platform platform, required String pushToken, required String appVersion}) =>
      _c.post('/devices/push-token', body: {'deviceId': deviceId, 'platform': platform.name, 'pushToken': pushToken, 'appVersion': appVersion});
}
