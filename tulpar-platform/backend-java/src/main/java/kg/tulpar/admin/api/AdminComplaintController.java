package kg.tulpar.admin.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import kg.tulpar.admin.application.AdminComplaintService;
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

    private final AdminComplaintService complaintService;

    public AdminComplaintController(AdminComplaintService complaintService) {
        this.complaintService = complaintService;
    }

    @GetMapping
    public CursorPage<RatingAdminPort.ComplaintView> listComplaints(
            @RequestParam(required = false) ComplaintStatus status,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit
    ) {
        return complaintService.listComplaints(status, cursor, limit);
    }

    @PatchMapping("/{id}")
    public RatingAdminPort.ComplaintView resolveComplaint(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @PathVariable UUID id,
            @Valid @RequestBody ResolveComplaintRequest request
    ) {
        return complaintService.resolveComplaint(id, principal.subjectId(), request.status(), request.resolutionNote());
    }
}
