package kg.tulpar.admin.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import kg.tulpar.admin.application.AdminDriverModerationService;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.enums.DriverVerification;
import kg.tulpar.driver.domain.DriverAdminPort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/drivers")
@PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
public class AdminDriverController {

    public record VerifyDriverRequest(
            @NotNull Boolean approveVehicle,
            Boolean womenVerified,
            @Size(max = 500) String note
    ) {
    }

    public record ReasonRequest(@NotBlank @Size(max = 500) String reason) {
    }

    public record WomenVerifiedRequest(
            @NotNull Boolean womenVerified,
            @NotBlank @Size(max = 500) String reason
    ) {
    }

    private final AdminDriverModerationService driverModerationService;

    public AdminDriverController(AdminDriverModerationService driverModerationService) {
        this.driverModerationService = driverModerationService;
    }

    @GetMapping
    public CursorPage<DriverAdminPort.DriverAdminSummary> listDrivers(
            @RequestParam(required = false) DriverVerification status,
            @RequestParam(required = false) Boolean womenVerified,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit
    ) {
        return driverModerationService.listDrivers(status, womenVerified, search, cursor, limit);
    }

    @GetMapping("/{driverId}")
    public DriverAdminPort.DriverAdminDetail getDriverDetail(@PathVariable UUID driverId) {
        return driverModerationService.getDriverDetail(driverId);
    }

    @PostMapping("/{driverId}/verify")
    public DriverAdminPort.DriverAdminDetail verifyDriver(
            @PathVariable UUID driverId,
            @Valid @RequestBody VerifyDriverRequest request
    ) {
        return driverModerationService.verifyDriver(
                driverId,
                Boolean.TRUE.equals(request.approveVehicle()),
                request.womenVerified(),
                request.note()
        );
    }

    @PostMapping("/{driverId}/reject")
    public DriverAdminPort.DriverAdminDetail rejectDriver(
            @PathVariable UUID driverId,
            @Valid @RequestBody ReasonRequest request
    ) {
        return driverModerationService.rejectDriver(driverId, request.reason());
    }

    @PostMapping("/{driverId}/suspend")
    public DriverAdminPort.DriverAdminDetail suspendDriver(
            @PathVariable UUID driverId,
            @Valid @RequestBody ReasonRequest request
    ) {
        return driverModerationService.suspendDriver(driverId, request.reason());
    }

    @PatchMapping("/{driverId}/women-verified")
    public DriverAdminPort.DriverAdminDetail setWomenVerified(
            @PathVariable UUID driverId,
            @Valid @RequestBody WomenVerifiedRequest request
    ) {
        return driverModerationService.setWomenVerified(
                driverId, Boolean.TRUE.equals(request.womenVerified()), request.reason());
    }
}
