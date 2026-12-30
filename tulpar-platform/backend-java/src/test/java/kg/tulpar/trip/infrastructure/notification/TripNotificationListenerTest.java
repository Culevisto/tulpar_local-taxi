package kg.tulpar.trip.infrastructure.notification;

import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.PaymentMethod;
import kg.tulpar.common.domain.enums.TrafficSource;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.common.infrastructure.persistence.IdempotencyJdbcStore;
import kg.tulpar.driver.domain.DriverAvailabilityPort;
import kg.tulpar.notification.domain.NotificationPort;
import kg.tulpar.trip.application.DispatchOfferDispatcher;
import kg.tulpar.trip.application.DispatchOfferResponseService;
import kg.tulpar.trip.application.TripAssembler;
import kg.tulpar.trip.domain.TripModels;
import kg.tulpar.trip.domain.events.TripDomainEvents;
import kg.tulpar.trip.infrastructure.persistence.DispatchOfferJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripStopJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripTelemetryJdbcRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TripNotificationListenerTest {

    private static final Instant NOW = Instant.parse("2026-12-21T15:00:00Z");

    @Mock
    private NotificationPort notificationPort;

    @Test
    void listenersUseAfterCommitTransactionPhaseAndNotifyOnAllLifecycleEvents() throws NoSuchMethodException {
        assertAfterCommitListener("onDispatchOfferIssued", TripDomainEvents.DispatchOfferIssuedEvent.class);
        assertAfterCommitListener("onTripAssigned", TripDomainEvents.TripAssignedEvent.class);
        assertAfterCommitListener("onTripStatusChanged", TripDomainEvents.TripStatusChangedEvent.class);
        assertAfterCommitListener("onTripCancelled", TripDomainEvents.TripCancelledEvent.class);

        var listener = new TripNotificationListener(notificationPort);
        UUID tripId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();
        UUID commuterId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();

        listener.onDispatchOfferIssued(new TripDomainEvents.DispatchOfferIssuedEvent(
                offerId, tripId, driverId, OrderType.SINGLE, CarClass.COMFORT, false,
                27500L, "KGS", 500, 120, 7800, "Asanbay Gate 2", "#7890",
                42.81842, 74.62891, "Chuy 148", 2, NOW.plusSeconds(20)
        ));
        verify(notificationPort).notifyUser(
                eq(driverId),
                eq("New trip offer"),
                eq("Pickup: Asanbay Gate 2"),
                argThat(data -> "DISPATCH_OFFER_ISSUED".equals(data.get("eventType"))
                        && offerId.toString().equals(data.get("offerId")))
        );

        listener.onTripAssigned(new TripDomainEvents.TripAssignedEvent(tripId, commuterId, driverId, NOW));
        verify(notificationPort).notifyUser(
                eq(commuterId),
                eq("Driver assigned"),
                any(),
                argThat(data -> "TRIP_ASSIGNED".equals(data.get("eventType"))
                        && tripId.toString().equals(data.get("tripId"))
                        && driverId.toString().equals(data.get("driverId")))
        );

        listener.onTripStatusChanged(new TripDomainEvents.TripStatusChangedEvent(
                tripId, TripStatus.DRIVER_EN_ROUTE, TripStatus.DRIVER_ARRIVED,
                commuterId, driverId, true, 0.0, NOW
        ));
        verify(notificationPort).notifyUser(
                eq(commuterId),
                eq("Driver arrived"),
                any(),
                eq(Map.of(
                        "eventType", "TRIP_STATUS_CHANGED",
                        "tripId", tripId.toString(),
                        "status", "DRIVER_ARRIVED",
                        "previousStatus", "DRIVER_EN_ROUTE"
                ))
        );

        listener.onTripCancelled(new TripDomainEvents.TripCancelledEvent(
                tripId, commuterId, driverId, "Road closed", NOW
        ));
        verify(notificationPort).notifyUser(
                eq(commuterId),
                eq("Trip cancelled"),
                eq("Road closed"),
                argThat(data -> "TRIP_CANCELLED".equals(data.get("eventType"))
                        && "Road closed".equals(data.get("reason")))
        );
        verify(notificationPort).notifyUser(
                eq(driverId),
                eq("Trip cancelled"),
                eq("Road closed"),
                argThat(data -> "TRIP_CANCELLED".equals(data.get("eventType"))
                        && "Road closed".equals(data.get("reason")))
        );
    }

    @Test
    void skipsDuplicateAssignedAndCancelledStatusChangedNotificationsAndHandlesNullDriverOnCancel() {
        var listener = new TripNotificationListener(notificationPort);
        UUID tripId = UUID.randomUUID();
        UUID commuterId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();

        listener.onTripStatusChanged(new TripDomainEvents.TripStatusChangedEvent(
                tripId, TripStatus.SEARCHING_DRIVER, TripStatus.DRIVER_ASSIGNED,
                commuterId, driverId, true, 0.0, NOW
        ));
        listener.onTripStatusChanged(new TripDomainEvents.TripStatusChangedEvent(
                tripId, TripStatus.DRIVER_EN_ROUTE, TripStatus.CANCELLED,
                commuterId, driverId, false, 10.0, NOW
        ));
        verifyNoInteractions(notificationPort);

        listener.onTripCancelled(new TripDomainEvents.TripCancelledEvent(
                tripId, commuterId, null, null, NOW
        ));
        verify(notificationPort).notifyUser(
                eq(commuterId),
                eq("Trip cancelled"),
                eq("Trip was cancelled."),
                argThat(data -> "TRIP_CANCELLED".equals(data.get("eventType")))
        );
    }

    @Test
    void acceptOfferPublishesTripAssignedEvent() {
        TripJdbcRepository tripRepo = mock(TripJdbcRepository.class);
        TripStopJdbcRepository stopRepo = mock(TripStopJdbcRepository.class);
        DispatchOfferJdbcRepository offerRepo = mock(DispatchOfferJdbcRepository.class);
        TripTelemetryJdbcRepository telemetryRepo = mock(TripTelemetryJdbcRepository.class);
        IdempotencyJdbcStore idempotencyStore = mock(IdempotencyJdbcStore.class);
        DriverAvailabilityPort driverAvailabilityPort = mock(DriverAvailabilityPort.class);
        TripAssembler tripAssembler = mock(TripAssembler.class);
        DispatchOfferDispatcher offerDispatcher = mock(DispatchOfferDispatcher.class);
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        TimeProvider timeProvider = new TimeProvider() {
            @Override
            public Instant now() {
                return NOW;
            }

            @Override
            public Clock clock() {
                return Clock.fixed(NOW, ZoneOffset.UTC);
            }
        };

        var responseService = new DispatchOfferResponseService(
                tripRepo, stopRepo, offerRepo, telemetryRepo, idempotencyStore,
                driverAvailabilityPort, tripAssembler, offerDispatcher, eventPublisher, timeProvider
        );

        UUID tripId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();
        UUID commuterId = UUID.randomUUID();
        String keyStr = UUID.randomUUID().toString();

        when(idempotencyStore.findExistingForUpdate(eq(driverId), eq(UUID.fromString(keyStr)), any()))
                .thenReturn(Optional.empty());
        when(driverAvailabilityPort.isOnlineVerified(driverId)).thenReturn(true);

        var searchingTrip = new TripJdbcRepository.TripRow(
                tripId, UUID.randomUUID(), commuterId, null, null,
                TripStatus.SEARCHING_DRIVER, OrderType.SINGLE, CarClass.COMFORT, false,
                PaymentMethod.CASH, 27500L, "KGS", 7840, 0, 1290, null,
                TrafficSource.HISTORICAL_PROFILE, "poly", null, null, null, 0L,
                NOW.minusSeconds(30), null, null, null, null, null
        );
        var assignedTrip = new TripJdbcRepository.TripRow(
                tripId, searchingTrip.quoteId(), commuterId, driverId, null,
                TripStatus.DRIVER_ASSIGNED, OrderType.SINGLE, CarClass.COMFORT, false,
                PaymentMethod.CASH, 27500L, "KGS", 7840, 0, 1290, null,
                TrafficSource.HISTORICAL_PROFILE, "poly", null, null, null, 1L,
                searchingTrip.createdAt(), NOW, null, null, null, null
        );
        when(tripRepo.findTripByIdForUpdate(tripId)).thenReturn(Optional.of(searchingTrip));
        when(offerRepo.findOfferByIdForUpdate(tripId, offerId)).thenReturn(Optional.of(
                new DispatchOfferJdbcRepository.OfferRow(
                        offerId, tripId, driverId, 1, "PENDING", NOW.plusSeconds(15), NOW.minusSeconds(5), null
                )
        ));
        when(tripRepo.findTripById(tripId)).thenReturn(Optional.of(assignedTrip));
        when(stopRepo.findStopsByTripId(tripId)).thenReturn(List.of());
        when(tripAssembler.toTripView(eq(assignedTrip), eq(List.of()), eq(driverId)))
                .thenReturn(mock(TripModels.TripView.class));

        responseService.acceptOffer(tripId, offerId, driverId, keyStr);

        verify(eventPublisher).publishEvent(new TripDomainEvents.TripAssignedEvent(tripId, commuterId, driverId, NOW));
        verify(eventPublisher).publishEvent(any(TripDomainEvents.TripStatusChangedEvent.class));
    }

    private void assertAfterCommitListener(String methodName, Class<?> eventType) throws NoSuchMethodException {
        Method method = TripNotificationListener.class.getMethod(methodName, eventType);
        TransactionalEventListener annotation = method.getAnnotation(TransactionalEventListener.class);
        assertThat(annotation).isNotNull();
        assertThat(annotation.phase()).isEqualTo(TransactionPhase.AFTER_COMMIT);
    }
}
