package kg.tulpar.admin.application;

import kg.tulpar.admin.domain.AuditContext;
import kg.tulpar.admin.domain.AuditedAction;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.enums.ComplaintStatus;
import kg.tulpar.rating.domain.RatingAdminPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class AdminComplaintService {

    private final RatingAdminPort ratingAdminPort;

    public AdminComplaintService(RatingAdminPort ratingAdminPort) {
        this.ratingAdminPort = ratingAdminPort;
    }

    @Transactional(readOnly = true)
    public CursorPage<RatingAdminPort.ComplaintView> listComplaints(
            ComplaintStatus status, String cursor, Integer limit
    ) {
        return ratingAdminPort.listComplaints(status, cursor, limit);
    }

    @Transactional
    @AuditedAction(action = "RESOLVE_COMPLAINT", targetType = "COMPLAINT")
    public RatingAdminPort.ComplaintView resolveComplaint(
            UUID id, UUID staffId, ComplaintStatus status, String resolutionNote
    ) {
        AuditContext.set(id, resolutionNote, null);
        return ratingAdminPort.resolveComplaint(id, staffId, status, resolutionNote);
    }
}
