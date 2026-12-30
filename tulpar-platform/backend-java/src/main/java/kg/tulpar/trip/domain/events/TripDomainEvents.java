package kg.tulpar.trip.domain.events;

import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.PaymentMethod;
import kg.tulpar.common.domain.enums.TripStatus;

import java.time.Instant;
import java.util.UUID;

public final class TripDomainEvents {

    private TripDomainEvents() {
    }

    public record TripCreatedEvent(UUID tripId) {
    }

    public record TripAssignedEvent(
            UUID tripId,
            UUID commuterId,
            UUID driverId,
            Instant assignedAt
    ) {
    }

    public record TripStatusChangedEvent(
            UUID tripId,
            TripStatus previousStatus,
            TripStatus status,
            UUID commuterId,
            UUID driverId,
            boolean cancellationAllowed,
            double progressPercent,
            Instant timestamp
    ) {
    }

    public record DispatchOfferIssuedEvent(
            UUID offerId,
            UUID tripId,
            UUID driverId,
            OrderType orderType,
            CarClass carClass,
            boolean womenOnly,
            long lockedFareMinorUnits,
            String currency,
            int pickupDistanceMeters,
            int pickupEtaSeconds,
            int tripDistanceMeters,
            String pickupAddress,
            String pickupBarrierCode,
            double pickupLat,
            double pickupLng,
            String dropoffAddress,
            int stopsCount,
            Instant expiresAt
    ) {
    }

    public record DispatchOfferCancelledEvent(
            UUID offerId,
            UUID tripId,
            UUID driverId,
            String reason
    ) {
    }

    public record TripCompletedEvent(
            UUID tripId,
            UUID commuterId,
            UUID driverId,
            UUID organizationId,
            PaymentMethod paymentMethod,
            long lockedFareMinorUnits,
            Instant completedAt
    ) {
    }

    public record TripCancelledEvent(
            UUID tripId,
            UUID commuterId,
            UUID driverId,
            String reason,
            Instant cancelledAt
    ) {
    }

    public record DriverLocationUpdatedEvent(
            UUID tripId,
            UUID commuterId,
            UUID driverId,
            TripStatus status,
            double lat,
            double lng,
            Double heading,
            Double speedKmh,
            int etaSeconds,
            int coveredDistanceMeters,
            double progressPercent,
            boolean cancellationAllowed,
            Instant timestamp
    ) {
    }
}
