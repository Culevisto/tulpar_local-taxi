package kg.tulpar.identity.api;

import jakarta.validation.Valid;
import kg.tulpar.identity.application.UserAccountService;
import kg.tulpar.identity.infrastructure.security.AuthenticatedPrincipal;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/users")
@PreAuthorize("hasAnyRole('COMMUTER', 'DRIVER')")
public class UserController {

    private final UserAccountService userAccountService;

    public UserController(UserAccountService userAccountService) {
        this.userAccountService = userAccountService;
    }

    @GetMapping("/me")
    public UserAccountService.UserView getMe(@AuthenticationPrincipal AuthenticatedPrincipal principal) {
        return userAccountService.getUserView(principal.subjectId());
    }

    @PatchMapping("/me")
    public UserAccountService.UserView updateMe(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @Valid @RequestBody AuthDtos.UpdateUserProfileRequest request
    ) {
        return userAccountService.updateProfile(
                principal.subjectId(),
                request.firstName(),
                request.lastName(),
                request.preferredLocale()
        );
    }
}
