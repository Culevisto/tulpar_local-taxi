package kg.tulpar.admin.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import kg.tulpar.admin.domain.AuditContext;
import kg.tulpar.admin.domain.AuditedAction;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.enums.ComplaintStatus;
import kg.tulpar.identity.infrastructure.security.AuthenticatedPrincipal;
import kg.tulpar.rating.domain.RatingAdminPort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/complaints")
@PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
public class AdminComplaintController {

    public record ResolveComplaintRequest(
            @NotNull ComplaintStatus status,
            @NotBlank @Size(max = 1000) String resolutionNote
    ) {
    }

    private final RatingAdminPort ratingAdminPort;

    public AdminComplaintController(RatingAdminPort ratingAdminPort) {
        this.ratingAdminPort = ratingAdminPort;
    }

    @GetMapping
    public CursorPage<RatingAdminPort.ComplaintView> listComplaints(
            @RequestParam(required = false) ComplaintStatus status,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit
    ) {
        return ratingAdminPort.listComplaints(status, cursor, limit);
    }

    @PatchMapping("/{id}")
    @AuditedAction(action = "RESOLVE_COMPLAINT", targetType = "COMPLAINT")
    public RatingAdminPort.ComplaintView resolveComplaint(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @PathVariable UUID id,
            @Valid @RequestBody ResolveComplaintRequest request
    ) {
        AuditContext.set(id, request.resolutionNote(), null);
        return ratingAdminPort.resolveComplaint(id, principal.subjectId(), request.status(), request.resolutionNote());
    }
}
