package kg.tulpar.trip.domain;

import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.PaymentMethod;
import kg.tulpar.common.domain.enums.TripStatus;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface TripQueryPort {

    record TripAuthorizationSnapshot(
            UUID tripId,
            UUID commuterId,
            UUID driverId,
            UUID organizationId,
            TripStatus status,
            OrderType orderType,
            CarClass carClass,
            PaymentMethod paymentMethod,
            long lockedFareMinorUnits,
            String currency,
            int plannedDistanceMeters,
            int coveredDistanceMeters,
            int plannedEtaSeconds,
            Instant startedAt,
            Instant completedAt
    ) {
        public boolean isParticipant(UUID userId) {
            return userId != null && (userId.equals(commuterId) || userId.equals(driverId));
        }
    }

    record PublicTrackSnapshot(
            UUID tripId,
            TripStatus status,
            String driverFirstName,
            TripModels.TripVehicleView vehicle,
            String pickupAddress,
            String dropoffAddress,
            TripModels.TripLocationView currentLocation,
            int coveredDistanceMeters,
            int plannedDistanceMeters,
            Integer etaSeconds,
            double progressPercent,
            String routePolyline,
            Instant completedAt
    ) {
    }

    Optional<TripAuthorizationSnapshot> findAuthorizationSnapshot(UUID tripId);

    Optional<PublicTrackSnapshot> findPublicTrackSnapshot(UUID tripId);

    boolean isParticipantInTrip(UUID tripId, UUID userId);

    Optional<UUID> findActiveTripIdForUser(UUID userId);
}
