package kg.tulpar.trip.domain;

import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.PaymentMethod;
import kg.tulpar.common.domain.enums.PaymentStatus;
import kg.tulpar.common.domain.enums.StopStatus;
import kg.tulpar.common.domain.enums.StopType;
import kg.tulpar.common.domain.enums.TrafficSource;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.pricing.domain.PricingEngineClientPort;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class TripModels {

    private TripModels() {
    }

    public record TripStopView(
            UUID id,
            int sequence,
            StopType type,
            StopStatus status,
            double lat,
            double lng,
            String address,
            String barrierCode,
            String driverInstructions,
            String contactNote
    ) {
    }

    public record CommuterSummaryView(
            UUID id,
            String firstName,
            double ratingAverage,
            String phone
    ) {
    }

    public record TripVehicleView(
            String make,
            String model,
            String color,
            String plateNumber,
            CarClass carClass
    ) {
    }

    public record TripLocationView(
            double lat,
            double lng,
            Double heading,
            Double speedKmh,
            Instant updatedAt
    ) {
    }

    public record TripDriverView(
            UUID id,
            String firstName,
            double ratingAverage,
            boolean womenVerified,
            String phone,
            TripVehicleView vehicle,
            TripLocationView currentLocation
    ) {
    }

    public record TripOrganizationView(UUID id, String name) {
    }

    public record TripShareView(boolean active, String shareUrl, Instant expiresAt) {
    }

    public record TripTimestampsView(
            Instant createdAt,
            Instant assignedAt,
            Instant arrivedAt,
            Instant startedAt,
            Instant completedAt,
            Instant cancelledAt
    ) {
    }

    public record TripView(
            UUID id,
            TripStatus status,
            OrderType orderType,
            CarClass carClass,
            boolean womenOnly,
            PaymentMethod paymentMethod,
            PaymentStatus paymentStatus,
            String currency,
            long lockedFareMinorUnits,
            int plannedDistanceMeters,
            int coveredDistanceMeters,
            double progressPercent,
            boolean cancellationAllowed,
            TrafficSource trafficSource,
            String routePolyline,
            List<TripStopView> stops,
            CommuterSummaryView commuter,
            TripDriverView driver,
            TripOrganizationView organization,
            TripShareView shareTrip,
            boolean myRatingSubmitted,
            TripTimestampsView timestamps,
            String comment,
            String cancelReason,
            String cancelledByRole,
            Integer etaSeconds,
            PricingEngineClientPort.EngineBreakdown breakdown
    ) {
    }

    public record TripSummaryView(
            UUID id,
            TripStatus status,
            OrderType orderType,
            CarClass carClass,
            long lockedFareMinorUnits,
            String currency,
            String pickupAddress,
            String finalDropoffAddress,
            Instant createdAt,
            Instant completedAt,
            boolean myRatingSubmitted
    ) {
    }
}
