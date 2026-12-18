package kg.tulpar.admin.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import kg.tulpar.admin.application.StaffAuthService;
import kg.tulpar.identity.api.AuthDtos;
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
@RequestMapping("/api/v1/admin/auth")
public class StaffAuthController {

    public record StaffLoginRequest(
            @NotBlank @Email String email,
            @NotBlank String password
    ) {
    }

    public record StaffLoginResponse(
            String accessToken,
            java.time.Instant accessTokenExpiresAt,
            String refreshToken,
            java.time.Instant refreshTokenExpiresAt,
            StaffAuthService.StaffView staff
    ) {
    }

    private final StaffAuthService staffAuthService;

    public StaffAuthController(StaffAuthService staffAuthService) {
        this.staffAuthService = staffAuthService;
    }

    @PostMapping("/login")
    public StaffLoginResponse login(
            @Valid @RequestBody StaffLoginRequest request,
            HttpServletRequest httpRequest
    ) {
        String ip = extractClientIp(httpRequest);
        StaffAuthService.StaffLoginResult result = staffAuthService.login(request.email(), request.password(), ip);
        return new StaffLoginResponse(
                result.tokens().accessToken(),
                result.tokens().accessTokenExpiresAt(),
                result.tokens().refreshToken(),
                result.tokens().refreshTokenExpiresAt(),
                result.staff()
        );
    }

    @PostMapping("/refresh")
    public AuthDtos.TokenPairResponse refresh(@Valid @RequestBody AuthDtos.RefreshRequest request) {
        RefreshTokenService.TokenPair pair = staffAuthService.refresh(request.refreshToken());
        return new AuthDtos.TokenPairResponse(
                pair.accessToken(),
                pair.accessTokenExpiresAt(),
                pair.refreshToken(),
                pair.refreshTokenExpiresAt()
        );
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    public void logout(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @RequestBody(required = false) AuthDtos.RefreshRequest request
    ) {
        staffAuthService.logout(principal.subjectId(), request != null ? request.refreshToken() : null);
    }

    private String extractClientIp(HttpServletRequest req) {
        String forwarded = req.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return req.getRemoteAddr();
    }
}
