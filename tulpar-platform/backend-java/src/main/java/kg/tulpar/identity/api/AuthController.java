package kg.tulpar.identity.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import kg.tulpar.identity.application.AuthService;
import kg.tulpar.identity.application.RefreshTokenService;
import kg.tulpar.identity.infrastructure.security.AuthenticatedPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/otp/request")
    public AuthDtos.OtpRequestResponse requestOtp(
            @Valid @RequestBody AuthDtos.OtpRequest request,
            HttpServletRequest httpRequest
    ) {
        String clientIp = extractClientIp(httpRequest);
        AuthService.OtpRequestResult res = authService.requestOtp(
                request.phone(), request.intendedRole(), clientIp);
        return new AuthDtos.OtpRequestResponse(
                res.normalizedPhone(),
                res.expiresInSeconds(),
                res.resendCooldownSeconds(),
                res.isExistingUser()
        );
    }

    @PostMapping("/otp/verify")
    public AuthDtos.AuthSessionResponse verifyOtp(@Valid @RequestBody AuthDtos.OtpVerifyRequest request) {
        AuthService.AuthSessionResult res = authService.verifyOtp(
                request.phone(),
                request.otpCode(),
                request.role(),
                request.firstName(),
                request.lastName(),
                request.gender()
        );
        return new AuthDtos.AuthSessionResponse(
                res.tokens().accessToken(),
                res.tokens().accessTokenExpiresAt(),
                res.tokens().refreshToken(),
                res.tokens().refreshTokenExpiresAt(),
                res.user()
        );
    }

    @PostMapping("/refresh")
    public AuthDtos.TokenPairResponse refresh(@Valid @RequestBody AuthDtos.RefreshRequest request) {
        RefreshTokenService.TokenPair pair = authService.refreshClientToken(request.refreshToken());
        return new AuthDtos.TokenPairResponse(
                pair.accessToken(),
                pair.accessTokenExpiresAt(),
                pair.refreshToken(),
                pair.refreshTokenExpiresAt()
        );
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('COMMUTER', 'DRIVER')")
    public void logout(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @RequestBody(required = false) AuthDtos.LogoutRequest request
    ) {
        String refreshToken = request != null ? request.refreshToken() : null;
        String deviceId = request != null ? request.deviceId() : null;
        authService.logoutClient(principal.subjectId(), refreshToken, deviceId);
    }

    private String extractClientIp(HttpServletRequest req) {
        String forwarded = req.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return req.getRemoteAddr();
    }
}
