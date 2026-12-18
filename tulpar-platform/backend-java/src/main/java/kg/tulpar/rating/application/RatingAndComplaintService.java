package kg.tulpar.rating.application;

import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.ComplaintStatus;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.identity.domain.UserQueryPort;
import kg.tulpar.rating.domain.RatingAdminPort;
import kg.tulpar.rating.infrastructure.persistence.RatingJdbcRepository;
import kg.tulpar.trip.domain.TripDefaultPortsConfig;
import kg.tulpar.trip.domain.TripQueryPort;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
@Primary
public class RatingAndComplaintService implements RatingAdminPort, TripDefaultPortsConfig.TripRatingSnapshotPort {

    public record RatingResponse(
            UUID id,
            UUID tripId,
            int score,
            String comment,
            Instant createdAt
    ) {
    }

    public record ComplaintCreateResponse(
            UUID id,
            ComplaintStatus status,
            Instant createdAt
    ) {
    }

    private final RatingJdbcRepository repo;
    private final TripQueryPort tripQueryPort;
    private final UserQueryPort userQueryPort;
    private final TimeProvider timeProvider;

    public RatingAndComplaintService(
            RatingJdbcRepository repo,
            TripQueryPort tripQueryPort,
            UserQueryPort userQueryPort,
            TimeProvider timeProvider
    ) {
        this.repo = repo;
        this.tripQueryPort = tripQueryPort;
        this.userQueryPort = userQueryPort;
        this.timeProvider = timeProvider;
    }

    @Transactional
    public RatingResponse submitRating(UUID tripId, UUID raterId, int score, String comment) {
        if (score < 1 || score > 5) {
            throw new TulparException(ErrorCode.VALIDATION_ERROR, "Rating score must be between 1 and 5.");
        }
        TripQueryPort.TripAuthorizationSnapshot trip = tripQueryPort.findAuthorizationSnapshot(tripId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Trip not found."));
        if (!trip.isParticipant(raterId)) {
            throw new TulparException(ErrorCode.FORBIDDEN, "Only trip participants can submit ratings.");
        }
        if (trip.status() != TripStatus.COMPLETED) {
            throw new TulparException(ErrorCode.INVALID_TRIP_TRANSITION, "Ratings are only allowed after COMPLETED.");
        }
        if (trip.driverId() == null) {
            throw new TulparException(ErrorCode.INVALID_TRIP_TRANSITION, "Cannot rate a trip without an assigned driver.");
        }

        boolean raterIsCommuter = raterId.equals(trip.commuterId());
        String direction = raterIsCommuter ? "COMMUTER_TO_DRIVER" : "DRIVER_TO_COMMUTER";
        UUID rateeId = raterIsCommuter ? trip.driverId() : trip.commuterId();

        UUID ratingId = UUID.randomUUID();
        Instant now = timeProvider.now();
        String cleanComment = (comment != null && !comment.isBlank()) ? comment.trim() : null;

        try {
            repo.insertRating(ratingId, tripId, raterId, rateeId, direction, score, cleanComment, now);
        } catch (DataIntegrityViolationException ex) {
            throw new TulparException(
                    ErrorCode.RATING_ALREADY_SUBMITTED,
                    "A rating for this trip direction has already been submitted."
            );
        }

        userQueryPort.addRating(rateeId, score);
        return new RatingResponse(ratingId, tripId, score, cleanComment, now);
    }

    @Transactional
    public ComplaintCreateResponse createComplaint(UUID tripId, UUID reporterId, String category, String description) {
        TripQueryPort.TripAuthorizationSnapshot trip = tripQueryPort.findAuthorizationSnapshot(tripId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Trip not found."));
        if (!trip.isParticipant(reporterId)) {
            throw new TulparException(ErrorCode.FORBIDDEN, "Only trip participants may file complaints.");
        }
        UUID reportedId = reporterId.equals(trip.commuterId()) ? trip.driverId() : trip.commuterId();
        UUID complaintId = UUID.randomUUID();
        Instant now = timeProvider.now();
        repo.insertComplaint(
                complaintId,
                tripId,
                reporterId,
                reportedId,
                category.trim().toUpperCase(),
                description.trim(),
                now
        );
        return new ComplaintCreateResponse(complaintId, ComplaintStatus.OPEN, now);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean hasSubmittedRating(UUID tripId, UUID raterId) {
        return repo.hasRated(tripId, raterId);
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.List<TripDefaultPortsConfig.RatingSummarySnapshot> findRatingsByTripId(UUID tripId) {
        return repo.findRatingsByTripId(tripId).stream()
                .map(r -> new TripDefaultPortsConfig.RatingSummarySnapshot(
                        r.id(), r.raterId(), r.rateeId(), r.direction(), r.score(), r.comment(), r.createdAt()))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.List<TripDefaultPortsConfig.ComplaintSummarySnapshot> findComplaintsByTripId(UUID tripId) {
        return repo.findComplaintsByTripId(tripId).stream()
                .map(c -> new TripDefaultPortsConfig.ComplaintSummarySnapshot(
                        c.id(), c.reporterId(), c.reportedUserId(), c.category(),
                        c.description(), c.status(), c.resolutionNote(), c.createdAt()))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public CursorPage<ComplaintView> listComplaints(ComplaintStatus status, String cursor, Integer limit) {
        return repo.listComplaints(status, cursor, limit);
    }

    @Override
    @Transactional
    public ComplaintView resolveComplaint(UUID complaintId, UUID staffId, ComplaintStatus status, String resolutionNote) {
        int updated = repo.updateComplaintStatus(complaintId, status, resolutionNote.trim(), staffId);
        if (updated == 0) {
            throw new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Complaint not found.");
        }
        return repo.findComplaintById(complaintId).orElseThrow();
    }
}
