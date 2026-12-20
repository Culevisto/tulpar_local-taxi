package kg.tulpar.trip.domain;

import kg.tulpar.common.domain.enums.ComplaintStatus;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public interface TripRatingSnapshotPort {

    record RatingSummarySnapshot(
            UUID id,
            UUID raterId,
            UUID rateeId,
            String direction,
            int score,
            String comment,
            Instant createdAt
    ) {
    }

    record ComplaintSummarySnapshot(
            UUID id,
            UUID reporterId,
            UUID reportedUserId,
            String category,
            String description,
            ComplaintStatus status,
            String resolutionNote,
            Instant createdAt
    ) {
    }

    boolean hasSubmittedRating(UUID tripId, UUID raterId);

    Set<UUID> findRatedTripIds(Collection<UUID> tripIds, UUID raterId);

    List<RatingSummarySnapshot> findRatingsByTripId(UUID tripId);

    List<ComplaintSummarySnapshot> findComplaintsByTripId(UUID tripId);
}
