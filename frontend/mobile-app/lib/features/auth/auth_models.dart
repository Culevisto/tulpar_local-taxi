import '../../core/models/enums.dart';
import '../../core/models/json.dart';

class OtpRequestResult {
  const OtpRequestResult(this.normalizedPhone, this.expiresInSeconds, this.resendCooldownSeconds, this.isExistingUser);
  final String normalizedPhone;
  final int expiresInSeconds, resendCooldownSeconds;
  final bool isExistingUser;

  factory OtpRequestResult.fromJson(Json j) =>
      OtpRequestResult(j.str('normalizedPhone'), j.integer('expiresInSeconds'), j.integer('resendCooldownSeconds'), j.boolean('isExistingUser'));
}

class Organization {
  const Organization(this.id, this.name);
  final String id, name;
}

class UserDto {
  const UserDto({
    required this.id,
    required this.phone,
    required this.role,
    required this.firstName,
    required this.lastName,
    required this.gender,
    required this.womenOptionEligible,
    required this.status,
    required this.ratingAverage,
    required this.ratingCount,
    this.organization,
  });

  final String id, phone, firstName, lastName;
  final UserRole role;
  final Gender gender;
  final bool womenOptionEligible;
  final AccountStatus? status;
  final double? ratingAverage;
  final int ratingCount;
  final Organization? organization;

  factory UserDto.fromJson(Json j) {
    final org = j.objOrNull('organization');
    return UserDto(
      id: j.str('id'),
      phone: j.str('phone'),
      role: j.enumOf('role', UserRole.values),
      firstName: j.strOrNull('firstName') ?? '',
      lastName: j.strOrNull('lastName') ?? '',
      gender: j.enumOrNull('gender', Gender.values) ?? Gender.UNSPECIFIED,
      womenOptionEligible: j.boolOrNull('womenOptionEligible') ?? false,
      status: j.enumOrNull('status', AccountStatus.values),
      ratingAverage: j.numOrNull('ratingAverage'),
      ratingCount: j.intOrNull('ratingCount') ?? 0,
      organization: org == null ? null : Organization(org.str('id'), org.str('name')),
    );
  }
}
