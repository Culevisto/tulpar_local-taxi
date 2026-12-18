package kg.tulpar.admin.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import kg.tulpar.admin.application.AdminGovernanceService;
import kg.tulpar.admin.domain.SystemSettingsPort;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.enums.AccountStatus;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.identity.infrastructure.security.AuthenticatedPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin")
public class AdminGovernanceController {

    public record ReasonRequest(@NotBlank String reason) {
    }

    public record UpdateSettingsRequest(
            Double commissionRatePercent,
            Integer dispatchOfferTimeoutSeconds,
            Integer quoteTtlSeconds,
            List<String> allowedKgPhonePrefixes
    ) {
    }

    public record CreateStaffRequest(
            @NotBlank @Email String email,
            @NotBlank @Size(max = 120) String fullName,
            @NotNull UserRole role,
            @NotBlank @Size(min = 8, max = 128) String temporaryPassword
    ) {
    }

    public record UpdateStaffStatusRequest(@NotNull AccountStatus status) {
    }

    private final AdminGovernanceService governanceService;

    public AdminGovernanceController(AdminGovernanceService governanceService) {
        this.governanceService = governanceService;
    }

    @PostMapping("/users/{userId}/block")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    public void blockUser(@PathVariable UUID userId, @Valid @RequestBody ReasonRequest request) {
        governanceService.blockUser(userId, request.reason());
    }

    @PostMapping("/users/{userId}/unblock")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    public void unblockUser(@PathVariable UUID userId, @Valid @RequestBody ReasonRequest request) {
        governanceService.unblockUser(userId, request.reason());
    }

    @GetMapping("/audit-logs")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    public CursorPage<AdminGovernanceService.AuditLogView> listAuditLogs(
            @RequestParam(required = false) UUID actorId,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String targetType,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit
    ) {
        return governanceService.listAuditLogs(actorId, action, targetType, from, to, cursor, limit);
    }

    @GetMapping("/settings")
    @PreAuthorize("hasRole('ADMIN')")
    public SystemSettingsPort.SettingsView getSettings() {
        return governanceService.getSettings();
    }

    @PatchMapping("/settings")
    @PreAuthorize("hasRole('ADMIN')")
    public SystemSettingsPort.SettingsView updateSettings(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @Valid @RequestBody UpdateSettingsRequest request
    ) {
        return governanceService.updateSettings(
                principal.subjectId(),
                request.commissionRatePercent(),
                request.dispatchOfferTimeoutSeconds(),
                request.quoteTtlSeconds(),
                request.allowedKgPhonePrefixes()
        );
    }

    @GetMapping("/staff")
    @PreAuthorize("hasRole('ADMIN')")
    public List<AdminGovernanceService.StaffSummary> listStaff() {
        return governanceService.listStaff();
    }

    @PostMapping("/staff")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    public AdminGovernanceService.StaffSummary createStaff(@Valid @RequestBody CreateStaffRequest request) {
        return governanceService.createStaff(
                request.email(), request.fullName(), request.role(), request.temporaryPassword());
    }

    @PatchMapping("/staff/{staffId}/status")
    @PreAuthorize("hasRole('ADMIN')")
    public AdminGovernanceService.StaffSummary updateStaffStatus(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @PathVariable UUID staffId,
            @Valid @RequestBody UpdateStaffStatusRequest request
    ) {
        return governanceService.updateStaffStatus(principal.subjectId(), staffId, request.status());
    }
}
