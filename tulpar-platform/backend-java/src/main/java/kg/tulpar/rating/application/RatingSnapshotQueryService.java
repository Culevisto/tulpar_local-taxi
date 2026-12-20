package kg.tulpar.rating.application;

import kg.tulpar.rating.infrastructure.persistence.RatingJdbcRepository;
import kg.tulpar.trip.domain.TripRatingSnapshotPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Pure read-only rating and complaint snapshot service backed only by RatingJdbcRepository.
 */
@Service
public class RatingSnapshotQueryService implements TripRatingSnapshotPort {

    private final RatingJdbcRepository repo;

    public RatingSnapshotQueryService(RatingJdbcRepository repo) {
        this.repo = repo;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasSubmittedRating(UUID tripId, UUID raterId) {
        return repo.hasRated(tripId, raterId);
    }

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> findRatedTripIds(Collection<UUID> tripIds, UUID raterId) {
        return repo.findRatedTripIds(tripIds, raterId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<RatingSummarySnapshot> findRatingsByTripId(UUID tripId) {
        return repo.findRatingsByTripId(tripId).stream()
                .map(r -> new RatingSummarySnapshot(
                        r.id(), r.raterId(), r.rateeId(), r.direction(), r.score(), r.comment(), r.createdAt()))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ComplaintSummarySnapshot> findComplaintsByTripId(UUID tripId) {
        return repo.findComplaintsByTripId(tripId).stream()
                .map(c -> new ComplaintSummarySnapshot(
                        c.id(), c.reporterId(), c.reportedUserId(), c.category(),
                        c.description(), c.status(), c.resolutionNote(), c.createdAt()))
                .toList();
    }
}
