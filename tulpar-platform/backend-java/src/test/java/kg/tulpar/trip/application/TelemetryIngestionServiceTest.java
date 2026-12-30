package kg.tulpar.trip.application;

import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.PaymentMethod;
import kg.tulpar.common.domain.enums.TrafficSource;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.driver.domain.DriverAvailabilityPort;
import kg.tulpar.trip.domain.events.TripDomainEvents;
import kg.tulpar.trip.infrastructure.persistence.TripJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripTelemetryJdbcRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TelemetryIngestionServiceTest {

    private final AtomicReference<Instant> currentClock =
            new AtomicReference<>(Instant.parse("2026-12-18T14:38:00Z"));

    @Mock
    private DriverAvailabilityPort driverAvailabilityPort;
    @Mock
    private TripJdbcRepository tripRepo;
    @Mock
    private kg.tulpar.trip.infrastructure.persistence.TripStopJdbcRepository stopRepo;
    @Mock
    private TripTelemetryJdbcRepository telemetryRepo;
    @Mock
    private ApplicationEventPublisher eventPublisher;

    private TelemetryIngestionService telemetryService;

    @BeforeEach
    void setUp() {
        TimeProvider timeProvider = new TimeProvider() {
            @Override
            public Instant now() {
                return currentClock.get();
            }

            @Override
            public Clock clock() {
                return Clock.fixed(currentClock.get(), ZoneOffset.UTC);
            }
        };
        telemetryService = new TelemetryIngestionService(
                driverAvailabilityPort, tripRepo, stopRepo, telemetryRepo, eventPublisher, timeProvider);
    }

    @Test
    void filtersInaccurateOrTeleportTelemetryAndThrottlesBroadcastsWhileEnforcingFiftyPercentFlag() {
        UUID driverId = UUID.randomUUID();
        UUID commuterId = UUID.randomUUID();
        UUID tripId = UUID.randomUUID();

        when(driverAvailabilityPort.isOnlineVerified(driverId)).thenReturn(true);

        // 1. Accuracy > 100m rejected
        telemetryService.ingestTelemetry(driverId, 42.845, 74.614, 90.0, 30.0, 140.0, currentClock.get());
        verify(driverAvailabilityPort, never()).updateLocation(any(), any(), any(), any());

        // 2. Speed > 160 km/h rejected
        telemetryService.ingestTelemetry(driverId, 42.845, 74.614, 90.0, 185.0, 8.0, currentClock.get());
        verify(driverAvailabilityPort, never()).updateLocation(any(), any(), any(), any());

        // 3. Valid point on IN_PROGRESS trip (planned = 1000m, covered = 450m) with 2m jitter -> inc = 0, broadcast #1
        // Also verifies lock ordering: findActiveTripForDriverForUpdate precedes driverAvailabilityPort.updateLocation
        var trip450 = tripRow(tripId, commuterId, driverId, 1000, 450);
        when(tripRepo.findActiveTripForDriverForUpdate(driverId)).thenReturn(Optional.of(trip450));
        when(telemetryRepo.findLastTelemetryPoint(tripId)).thenReturn(Optional.of(new GeoPoint(42.84500, 74.61400)));
        when(telemetryRepo.computeSegmentMeters(any(), any())).thenReturn(2);
        when(telemetryRepo.appendTelemetryAndAccumulateDistance(
                eq(tripId), eq(driverId), any(), anyDouble(), anyDouble(), anyDouble(), any(), any(), eq(0), eq(1500)))
                .thenReturn(450);

        telemetryService.ingestTelemetry(driverId, 42.84501, 74.61401, 90.0, 10.0, 5.0, currentClock.get());
        InOrder order = inOrder(tripRepo, driverAvailabilityPort);
        order.verify(tripRepo).findActiveTripForDriverForUpdate(driverId);
        order.verify(driverAvailabilityPort).updateLocation(eq(driverId), any(), any(), any());

        // 4. 200ms later (within 1s throttle) 20m movement STILL < 50% -> throttled (no extra broadcast)
        currentClock.set(currentClock.get().plusMillis(200));
        when(telemetryRepo.computeSegmentMeters(any(), any())).thenReturn(20);
        when(telemetryRepo.appendTelemetryAndAccumulateDistance(
                eq(tripId), eq(driverId), any(), anyDouble(), anyDouble(), anyDouble(), any(), any(), eq(20), eq(1500)))
                .thenReturn(470);
        telemetryService.ingestTelemetry(driverId, 42.84520, 74.61401, 90.0, 35.0, 5.0, currentClock.get());

        verify(eventPublisher, times(1)).publishEvent(any(TripDomainEvents.DriverLocationUpdatedEvent.class));

        // 5. 200ms later (still < 1s) jumps across 50% threshold (470 + 50 = 520 >= 500) -> immediately broadcasts cancellationAllowed=false!
        currentClock.set(currentClock.get().plusMillis(200));
        var trip470 = tripRow(tripId, commuterId, driverId, 1000, 470);
        when(tripRepo.findActiveTripForDriverForUpdate(driverId)).thenReturn(Optional.of(trip470));
        when(telemetryRepo.computeSegmentMeters(any(), any())).thenReturn(50);
        when(telemetryRepo.appendTelemetryAndAccumulateDistance(
                eq(tripId), eq(driverId), any(), anyDouble(), anyDouble(), anyDouble(), any(), any(), eq(50), eq(1500)))
                .thenReturn(520);

        telemetryService.ingestTelemetry(driverId, 42.84560, 74.61401, 90.0, 40.0, 5.0, currentClock.get());

        ArgumentCaptor<TripDomainEvents.DriverLocationUpdatedEvent> captor =
                ArgumentCaptor.forClass(TripDomainEvents.DriverLocationUpdatedEvent.class);
        verify(eventPublisher, times(2)).publishEvent(captor.capture());
        assertThat(captor.getAllValues().getLast().cancellationAllowed()).isFalse();
        assertThat(captor.getAllValues().getLast().coveredDistanceMeters()).isEqualTo(520);
    }

    private TripJdbcRepository.TripRow tripRow(UUID id, UUID commuterId, UUID driverId, int planned, int covered) {
        return new TripJdbcRepository.TripRow(
                id, UUID.randomUUID(), commuterId, driverId, null,
                TripStatus.IN_PROGRESS, OrderType.SINGLE, CarClass.COMFORT, false,
                PaymentMethod.MOCK_QR, 27500, "KGS", planned, covered, 600, null,
                TrafficSource.TOMTOM_LIVE, "poly", null, null, null, 1L,
                currentClock.get(), currentClock.get(), currentClock.get(), currentClock.get(), null, null
        );
    }
}
