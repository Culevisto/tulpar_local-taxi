package kg.tulpar.trip.domain;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface TripShareSnapshotPort {

    record ShareTripSummary(boolean active, String shareUrl, Instant expiresAt) {
    }

    Optional<ShareTripSummary> findActiveByTripId(UUID tripId);
}
