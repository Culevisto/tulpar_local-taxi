package kg.tulpar.trip.domain;

import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.TripStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface TripAdminPort {

    record TripEventView(
            UUID id,
            String eventType,
            String fromStatus,
            String toStatus,
            UUID actorId,
            String actorRole,
            String metadataJson,
            Instant createdAt
    ) {
    }

    record TripAdminDetail(
            TripModels.TripView trip,
            List<TripEventView> events,
            TripDefaultPortsConfig.PaymentAdminSnapshot payment,
            List<TripDefaultPortsConfig.RatingSummarySnapshot> ratings,
            List<TripDefaultPortsConfig.ComplaintSummarySnapshot> complaints
    ) {
    }

    CursorPage<TripModels.TripSummaryView> listTrips(
            TripStatus status,
            OrderType orderType,
            Instant from,
            Instant to,
            String search,
            String cursor,
            Integer limit
    );

    TripAdminDetail getTripDetail(UUID tripId);

    TripModels.TripView forceCancelTrip(UUID tripId, UUID staffId, String staffRole, String reason);
}
