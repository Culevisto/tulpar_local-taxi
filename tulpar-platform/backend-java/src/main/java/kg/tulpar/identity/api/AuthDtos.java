package kg.tulpar.identity.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import kg.tulpar.common.domain.enums.Gender;
import kg.tulpar.common.domain.enums.Platform;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.identity.application.UserAccountService;

import java.time.Instant;

public final class AuthDtos {

    private AuthDtos() {
    }

    public record OtpRequest(
            @NotBlank String phone,
            UserRole intendedRole
    ) {
    }

    public record OtpRequestResponse(
            String normalizedPhone,
            int expiresInSeconds,
            int resendCooldownSeconds,
            boolean isExistingUser
    ) {
    }

    public record OtpVerifyRequest(
            @NotBlank String phone,
            @NotBlank @Pattern(regexp = "^[0-9]{6}$", message = "otpCode must be 6 digits") String otpCode,
            UserRole role,
            @Size(max = 80) String firstName,
            @Size(max = 80) String lastName,
            Gender gender
    ) {
    }

    public record RefreshRequest(
            @NotBlank String refreshToken
    ) {
    }

    public record LogoutRequest(
            String refreshToken,
            String deviceId
    ) {
    }

    public record TokenPairResponse(
            String accessToken,
            Instant accessTokenExpiresAt,
            String refreshToken,
            Instant refreshTokenExpiresAt
    ) {
    }

    public record AuthSessionResponse(
            String accessToken,
            Instant accessTokenExpiresAt,
            String refreshToken,
            Instant refreshTokenExpiresAt,
            UserAccountService.UserView user
    ) {
    }

    public record UpdateUserProfileRequest(
            @Size(min = 1, max = 80) String firstName,
            @Size(min = 1, max = 80) String lastName,
            @Pattern(regexp = "^(en|ky)$", message = "preferredLocale must be en or ky") String preferredLocale
    ) {
    }

    public record RegisterPushTokenRequest(
            @NotBlank @Size(max = 128) String deviceId,
            @NotNull Platform platform,
            @NotBlank String pushToken,
            @Size(max = 32) String appVersion
    ) {
    }
}
