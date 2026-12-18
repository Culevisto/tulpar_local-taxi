package kg.tulpar.rating.domain;

import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.enums.ComplaintStatus;

import java.time.Instant;
import java.util.UUID;

public interface RatingAdminPort {

    record ComplaintView(
            UUID id,
            UUID tripId,
            UUID reporterId,
            UUID reportedUserId,
            String category,
            String description,
            ComplaintStatus status,
            String resolutionNote,
            UUID resolvedByStaffId,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    CursorPage<ComplaintView> listComplaints(ComplaintStatus status, String cursor, Integer limit);

    ComplaintView resolveComplaint(UUID complaintId, UUID staffId, ComplaintStatus status, String resolutionNote);
}
