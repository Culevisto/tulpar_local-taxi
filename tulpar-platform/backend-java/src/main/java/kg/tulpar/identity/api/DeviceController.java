package kg.tulpar.identity.api;

import jakarta.validation.Valid;
import kg.tulpar.identity.application.UserAccountService;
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
@RequestMapping("/api/v1/devices")
@PreAuthorize("hasAnyRole('COMMUTER', 'DRIVER')")
public class DeviceController {

    private final UserAccountService userAccountService;

    public DeviceController(UserAccountService userAccountService) {
        this.userAccountService = userAccountService;
    }

    @PostMapping("/push-token")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void registerPushToken(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @Valid @RequestBody AuthDtos.RegisterPushTokenRequest request
    ) {
        userAccountService.registerPushToken(
                principal.subjectId(),
                request.deviceId(),
                request.platform(),
                request.pushToken(),
                request.appVersion()
        );
    }
}
