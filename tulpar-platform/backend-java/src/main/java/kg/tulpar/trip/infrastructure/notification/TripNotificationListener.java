package kg.tulpar.trip.infrastructure.notification;

import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.notification.domain.NotificationPort;
import kg.tulpar.trip.domain.events.TripDomainEvents;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Dispatches post-commit user notifications via {@link NotificationPort} for key trip lifecycle events.
 */
@Component
public class TripNotificationListener {

    private final NotificationPort notificationPort;

    public TripNotificationListener(NotificationPort notificationPort) {
        this.notificationPort = notificationPort;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onDispatchOfferIssued(TripDomainEvents.DispatchOfferIssuedEvent event) {
        if (event.driverId() == null) {
            return;
        }
        Map<String, String> data = new LinkedHashMap<>();
        data.put("eventType", "DISPATCH_OFFER_ISSUED");
        data.put("tripId", event.tripId().toString());
        data.put("offerId", event.offerId().toString());
        data.put("carClass", event.carClass().name());
        data.put("lockedFareMinorUnits", Long.toString(event.lockedFareMinorUnits()));
        data.put("currency", event.currency());

        notificationPort.notifyUser(
                event.driverId(),
                "New trip offer",
                "Pickup: " + (event.pickupAddress() != null ? event.pickupAddress() : "Bishkek"),
                Map.copyOf(data)
        );
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onTripAssigned(TripDomainEvents.TripAssignedEvent event) {
        if (event.commuterId() == null) {
            return;
        }
        Map<String, String> data = new LinkedHashMap<>();
        data.put("eventType", "TRIP_ASSIGNED");
        data.put("tripId", event.tripId().toString());
        if (event.driverId() != null) {
            data.put("driverId", event.driverId().toString());
        }
        if (event.assignedAt() != null) {
            data.put("assignedAt", event.assignedAt().toString());
        }

        notificationPort.notifyUser(
                event.commuterId(),
                "Driver assigned",
                "A driver accepted your request and is heading to your pickup point.",
                Map.copyOf(data)
        );
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onTripStatusChanged(TripDomainEvents.TripStatusChangedEvent event) {
        if (event.status() == null
                || event.status() == TripStatus.DRIVER_ASSIGNED
                || event.status() == TripStatus.CANCELLED
                || event.commuterId() == null) {
            return;
        }

        StatusCopy copy = statusCopyFor(event.status());
        Map<String, String> data = new LinkedHashMap<>();
        data.put("eventType", "TRIP_STATUS_CHANGED");
        data.put("tripId", event.tripId().toString());
        data.put("status", event.status().name());
        if (event.previousStatus() != null) {
            data.put("previousStatus", event.previousStatus().name());
        }

        notificationPort.notifyUser(event.commuterId(), copy.title(), copy.body(), Map.copyOf(data));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onTripCancelled(TripDomainEvents.TripCancelledEvent event) {
        String reason = (event.reason() != null && !event.reason().isBlank())
                ? event.reason().trim()
                : "Trip was cancelled.";
        Map<String, String> data = new LinkedHashMap<>();
        data.put("eventType", "TRIP_CANCELLED");
        data.put("tripId", event.tripId().toString());
        data.put("reason", reason);
        Map<String, String> immutableData = Map.copyOf(data);

        if (event.commuterId() != null) {
            notificationPort.notifyUser(event.commuterId(), "Trip cancelled", reason, immutableData);
        }
        if (event.driverId() != null && !event.driverId().equals(event.commuterId())) {
            notificationPort.notifyUser(event.driverId(), "Trip cancelled", reason, immutableData);
        }
    }

    private StatusCopy statusCopyFor(TripStatus status) {
        return switch (status) {
            case DRIVER_EN_ROUTE -> new StatusCopy("Driver en route", "Your driver is heading to the pickup location.");
            case DRIVER_ARRIVED -> new StatusCopy("Driver arrived", "Your driver has arrived at the pickup location.");
            case IN_PROGRESS -> new StatusCopy("Trip started", "Your trip is now in progress.");
            case COMPLETED -> new StatusCopy("Trip completed", "You have arrived at your destination.");
            case NO_DRIVER_FOUND -> new StatusCopy("No drivers available", "No nearby drivers accepted your request.");
            default -> new StatusCopy("Trip update", "Trip status changed to " + status.name() + ".");
        };
    }

    private record StatusCopy(String title, String body) {
    }
}
