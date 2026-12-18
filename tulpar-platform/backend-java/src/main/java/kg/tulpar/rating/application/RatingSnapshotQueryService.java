package kg.tulpar.rating.application;

import kg.tulpar.rating.infrastructure.persistence.RatingJdbcRepository;
import kg.tulpar.trip.domain.TripDefaultPortsConfig;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Pure read-only rating and complaint snapshot service backed only by RatingJdbcRepository.
 */
@Service
@Primary
public class RatingSnapshotQueryService implements TripDefaultPortsConfig.TripRatingSnapshotPort {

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
    public List<TripDefaultPortsConfig.RatingSummarySnapshot> findRatingsByTripId(UUID tripId) {
        return repo.findRatingsByTripId(tripId).stream()
                .map(r -> new TripDefaultPortsConfig.RatingSummarySnapshot(
                        r.id(), r.raterId(), r.rateeId(), r.direction(), r.score(), r.comment(), r.createdAt()))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<TripDefaultPortsConfig.ComplaintSummarySnapshot> findComplaintsByTripId(UUID tripId) {
        return repo.findComplaintsByTripId(tripId).stream()
                .map(c -> new TripDefaultPortsConfig.ComplaintSummarySnapshot(
                        c.id(), c.reporterId(), c.reportedUserId(), c.category(),
                        c.description(), c.status(), c.resolutionNote(), c.createdAt()))
                .toList();
    }
}
