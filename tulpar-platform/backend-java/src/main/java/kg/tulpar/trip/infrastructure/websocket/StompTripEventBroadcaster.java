package kg.tulpar.trip.infrastructure.websocket;

import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.trip.domain.events.TripDomainEvents;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Instant;
import java.util.UUID;

@Component
public class StompTripEventBroadcaster {

    public record PickupBrief(String address, String barrierCode, double lat, double lng) {
    }

    public record DispatchOfferMessage(
            String eventType,
            UUID offerId,
            UUID tripId,
            OrderType orderType,
            CarClass carClass,
            boolean womenOnly,
            long lockedFareMinorUnits,
            String currency,
            int pickupDistanceMeters,
            int pickupEtaSeconds,
            int tripDistanceMeters,
            PickupBrief pickup,
            String dropoffAddress,
            int stopsCount,
            Instant expiresAt
    ) {
    }

    public record DispatchOfferCancelledMessage(String eventType, UUID offerId, String reason) {
    }

    public record TripStatusChangedMessage(
            String eventType,
            UUID tripId,
            TripStatus previousStatus,
            TripStatus status,
            boolean cancellationAllowed,
            double progressPercent,
            Instant timestamp
    ) {
    }

    public record DriverLocationMessage(
            String eventType,
            UUID tripId,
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

    private final SimpMessagingTemplate messagingTemplate;

    public StompTripEventBroadcaster(SimpMessagingTemplate messagingTemplate) {
        this.messagingTemplate = messagingTemplate;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onDispatchOfferIssued(TripDomainEvents.DispatchOfferIssuedEvent event) {
        DispatchOfferMessage payload = new DispatchOfferMessage(
                "DISPATCH_OFFER",
                event.offerId(),
                event.tripId(),
                event.orderType(),
                event.carClass(),
                event.womenOnly(),
                event.lockedFareMinorUnits(),
                event.currency(),
                event.pickupDistanceMeters(),
                event.pickupEtaSeconds(),
                event.tripDistanceMeters(),
                new PickupBrief(event.pickupAddress(), event.pickupBarrierCode(), event.pickupLat(), event.pickupLng()),
                event.dropoffAddress(),
                event.stopsCount(),
                event.expiresAt()
        );
        messagingTemplate.convertAndSendToUser(
                event.driverId().toString(), "/queue/driver/offers", payload);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onDispatchOfferCancelled(TripDomainEvents.DispatchOfferCancelledEvent event) {
        DispatchOfferCancelledMessage payload = new DispatchOfferCancelledMessage(
                "DISPATCH_OFFER_CANCELLED", event.offerId(), event.reason());
        messagingTemplate.convertAndSendToUser(
                event.driverId().toString(), "/queue/driver/offers", payload);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onTripStatusChanged(TripDomainEvents.TripStatusChangedEvent event) {
        TripStatusChangedMessage payload = new TripStatusChangedMessage(
                "TRIP_STATUS_CHANGED",
                event.tripId(),
                event.previousStatus(),
                event.status(),
                event.cancellationAllowed(),
                event.progressPercent(),
                event.timestamp()
        );
        String dest = "/queue/trips/" + event.tripId();
        messagingTemplate.convertAndSendToUser(event.commuterId().toString(), dest, payload);
        if (event.driverId() != null) {
            messagingTemplate.convertAndSendToUser(event.driverId().toString(), dest, payload);
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onDriverLocationUpdated(TripDomainEvents.DriverLocationUpdatedEvent event) {
        DriverLocationMessage payload = new DriverLocationMessage(
                "DRIVER_LOCATION_UPDATED",
                event.tripId(),
                event.lat(),
                event.lng(),
                event.heading(),
                event.speedKmh(),
                event.etaSeconds(),
                event.coveredDistanceMeters(),
                event.progressPercent(),
                event.cancellationAllowed(),
                event.timestamp()
        );
        messagingTemplate.convertAndSendToUser(
                event.commuterId().toString(), "/queue/trips/" + event.tripId(), payload);
    }
}
