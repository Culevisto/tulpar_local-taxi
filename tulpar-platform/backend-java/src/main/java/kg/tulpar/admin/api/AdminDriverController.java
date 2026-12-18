package kg.tulpar.admin.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import kg.tulpar.admin.domain.AuditContext;
import kg.tulpar.admin.domain.AuditedAction;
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

    private final DriverAdminPort driverAdminPort;

    public AdminDriverController(DriverAdminPort driverAdminPort) {
        this.driverAdminPort = driverAdminPort;
    }

    @GetMapping
    public CursorPage<DriverAdminPort.DriverAdminSummary> listDrivers(
            @RequestParam(required = false) DriverVerification status,
            @RequestParam(required = false) Boolean womenVerified,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit
    ) {
        return driverAdminPort.listDrivers(status, womenVerified, search, cursor, limit);
    }

    @GetMapping("/{driverId}")
    public DriverAdminPort.DriverAdminDetail getDriverDetail(@PathVariable UUID driverId) {
        return driverAdminPort.getDriverDetail(driverId);
    }

    @PostMapping("/{driverId}/verify")
    @AuditedAction(action = "VERIFY_DRIVER", targetType = "DRIVER")
    public DriverAdminPort.DriverAdminDetail verifyDriver(
            @PathVariable UUID driverId,
            @Valid @RequestBody VerifyDriverRequest request
    ) {
        AuditContext.set(driverId, request.note(), null);
        return driverAdminPort.verifyDriver(
                driverId,
                Boolean.TRUE.equals(request.approveVehicle()),
                request.womenVerified(),
                request.note()
        );
    }

    @PostMapping("/{driverId}/reject")
    @AuditedAction(action = "REJECT_DRIVER", targetType = "DRIVER")
    public DriverAdminPort.DriverAdminDetail rejectDriver(
            @PathVariable UUID driverId,
            @Valid @RequestBody ReasonRequest request
    ) {
        AuditContext.set(driverId, request.reason(), null);
        return driverAdminPort.rejectDriver(driverId, request.reason());
    }

    @PostMapping("/{driverId}/suspend")
    @AuditedAction(action = "SUSPEND_DRIVER", targetType = "DRIVER")
    public DriverAdminPort.DriverAdminDetail suspendDriver(
            @PathVariable UUID driverId,
            @Valid @RequestBody ReasonRequest request
    ) {
        AuditContext.set(driverId, request.reason(), null);
        return driverAdminPort.suspendDriver(driverId, request.reason());
    }

    @PatchMapping("/{driverId}/women-verified")
    @AuditedAction(action = "SET_WOMEN_VERIFIED", targetType = "DRIVER")
    public DriverAdminPort.DriverAdminDetail setWomenVerified(
            @PathVariable UUID driverId,
            @Valid @RequestBody WomenVerifiedRequest request
    ) {
        AuditContext.set(driverId, request.reason(), null);
        return driverAdminPort.setWomenVerified(
                driverId,
                Boolean.TRUE.equals(request.womenVerified()),
                request.reason()
        );
    }
}
