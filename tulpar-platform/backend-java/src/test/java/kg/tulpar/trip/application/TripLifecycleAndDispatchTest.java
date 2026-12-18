package kg.tulpar.trip.application;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.CongestionLevel;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.PaymentMethod;
import kg.tulpar.common.domain.enums.StopType;
import kg.tulpar.common.domain.enums.TrafficSource;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.driver.domain.DriverAvailabilityPort;
import kg.tulpar.driver.domain.DriverDispatchQueryPort;
import kg.tulpar.geo.domain.EntryPointQueryPort;
import kg.tulpar.identity.domain.UserQueryPort;
import kg.tulpar.organization.domain.OrganizationQueryPort;
import kg.tulpar.pricing.domain.PricingQuotePort;
import kg.tulpar.trip.domain.TripModels;
import kg.tulpar.trip.domain.events.TripDomainEvents;
import kg.tulpar.trip.infrastructure.persistence.IdempotencyJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripJdbcRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TripLifecycleAndDispatchTest {

    private static final Instant NOW = Instant.parse("2026-12-18T14:31:00Z");

    @Mock
    private TripJdbcRepository tripRepo;
    @Mock
    private IdempotencyJdbcRepository idempotencyRepo;
    @Mock
    private PricingQuotePort pricingQuotePort;
    @Mock
    private UserQueryPort userQueryPort;
    @Mock
    private OrganizationQueryPort orgQueryPort;
    @Mock
    private EntryPointQueryPort entryPointPort;
    @Mock
    private DriverAvailabilityPort driverAvailabilityPort;
    @Mock
    private DriverDispatchQueryPort driverDispatchPort;
    @Mock
    private TripAssembler tripAssembler;
    @Mock
    private ApplicationEventPublisher eventPublisher;

    private TripLifecycleService lifecycleService;
    private TripDispatchService dispatchService;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        TimeProvider timeProvider = new TimeProvider() {
            @Override
            public Instant now() {
                return NOW;
            }

            @Override
            public Clock clock() {
                return clock;
            }
        };
        lifecycleService = new TripLifecycleService(
                tripRepo, idempotencyRepo, pricingQuotePort, userQueryPort, orgQueryPort,
                entryPointPort, driverAvailabilityPort, id -> Optional.empty(), (t, r) -> false, tripAssembler,
                eventPublisher, timeProvider);
        dispatchService = new TripDispatchService(
                tripRepo, idempotencyRepo, driverDispatchPort, driverAvailabilityPort,
                () -> 20, tripAssembler, eventPublisher, timeProvider);
    }

    @Test
    void idempotentCreateTripReturnsCachedResponseAndBlocksSecondActiveTrip() {
        UUID commuterId = UUID.randomUUID();
        UUID quoteId = UUID.randomUUID();
        String keyStr = UUID.randomUUID().toString();
        String expectedHash = IdempotencyJdbcRepository.sha256Hex(
                "CREATE:" + quoteId + ":MOCK_QR:Gate 2");

        TripModels.TripView cachedView = mock(TripModels.TripView.class);
        when(idempotencyRepo.findExistingForUpdate(commuterId, UUID.fromString(keyStr), expectedHash))
                .thenReturn(Optional.of(new IdempotencyJdbcRepository.StoredIdempotencyRecord(
                        expectedHash, 201, "{}")));
        when(idempotencyRepo.deserialize("{}", TripModels.TripView.class)).thenReturn(cachedView);

        assertThat(lifecycleService.createTrip(commuterId, quoteId, PaymentMethod.MOCK_QR, "Gate 2", keyStr))
                .isSameAs(cachedView);

        // Fresh key hitting active trip DB constraint maps to ACTIVE_TRIP_ALREADY_EXISTS
        String keyStr2 = UUID.randomUUID().toString();
        when(idempotencyRepo.findExistingForUpdate(eq(commuterId), eq(UUID.fromString(keyStr2)), any()))
                .thenReturn(Optional.empty());
        when(pricingQuotePort.lockAndConsumeQuote(quoteId, commuterId, NOW)).thenReturn(
                new PricingQuotePort.LockedQuoteSnapshot(
                        quoteId, commuterId, null, OrderType.SINGLE, CarClass.COMFORT, false,
                        "v1.2.0", TrafficSource.TOMTOM_LIVE, CongestionLevel.MODERATE, 0.65,
                        7840, 840, 1290, "poly", 27500, "KGS", List.of(), NOW.plusSeconds(300), NOW));
        doThrow(new DataIntegrityViolationException("ux_trips_active_commuter"))
                .when(tripRepo).insertTrip(any());

        assertThatThrownBy(() -> lifecycleService.createTrip(
                commuterId, quoteId, PaymentMethod.MOCK_QR, "Gate 2", keyStr2))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.ACTIVE_TRIP_ALREADY_EXISTS);
    }

    @Test
    void forceCancelWorksPastFiftyPercentWhileParticipantCancelIsBlocked() {
        UUID tripId = UUID.randomUUID();
        UUID commuterId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();

        var tripAt80Pct = new TripJdbcRepository.TripRow(
                tripId, UUID.randomUUID(), commuterId, UUID.randomUUID(), null,
                TripStatus.IN_PROGRESS, OrderType.SINGLE, CarClass.COMFORT, false,
                PaymentMethod.CASH, 27500, "KGS", 10_000, 8_000, 1200, null,
                TrafficSource.SYNTHETIC_FALLBACK, "poly", null, null, null, 2L,
                NOW.minusSeconds(600), NOW.minusSeconds(550), NOW.minusSeconds(400), NOW.minusSeconds(350),
                null, null);
        when(tripRepo.findTripByIdForUpdate(tripId)).thenReturn(Optional.of(tripAt80Pct));

        assertThatThrownBy(() -> lifecycleService.cancelTrip(tripId, commuterId, "COMMUTER", "Too slow"))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.TRIP_CANCELLATION_THRESHOLD_EXCEEDED);

        var cancelledTrip = new TripJdbcRepository.TripRow(
                tripId, tripAt80Pct.quoteId(), commuterId, tripAt80Pct.driverId(), null,
                TripStatus.CANCELLED, OrderType.SINGLE, CarClass.COMFORT, false,
                PaymentMethod.CASH, 27500, "KGS", 10_000, 8_000, 1200, null,
                TrafficSource.SYNTHETIC_FALLBACK, "poly", null, "Breakdown at 80%", "MANAGER", 3L,
                tripAt80Pct.createdAt(), tripAt80Pct.assignedAt(), tripAt80Pct.arrivedAt(),
                tripAt80Pct.startedAt(), null, NOW);
        when(tripRepo.findTripById(tripId)).thenReturn(Optional.of(cancelledTrip));
        when(tripRepo.findStopsByTripId(tripId)).thenReturn(List.of());
        when(tripRepo.cancelPendingOffersForTrip(tripId, NOW)).thenReturn(List.of());
        TripModels.TripView cancelledView = mock(TripModels.TripView.class);
        when(tripAssembler.toTripView(eq(cancelledTrip), any(), eq(null))).thenReturn(cancelledView);

        assertThat(lifecycleService.forceCancelTrip(tripId, staffId, "MANAGER", "Breakdown at 80%"))
                .isSameAs(cancelledView);
        verify(tripRepo).markCancelled(tripId, 2L, "Breakdown at 80%", "MANAGER", NOW);
    }

    @Test
    void sequentialDispatchRetriesNextCandidateOnOfferConflictAndMarksNoDriverWhenExhausted() {
        UUID tripId = UUID.randomUUID();
        UUID driver1 = UUID.randomUUID();
        UUID driver2 = UUID.randomUUID();

        var tripRow = new TripJdbcRepository.TripRow(
                tripId, UUID.randomUUID(), UUID.randomUUID(), null, null,
                TripStatus.SEARCHING_DRIVER, OrderType.SINGLE, CarClass.COMFORT, false,
                PaymentMethod.CASH, 27500, "KGS", 7840, 0, 1290, null,
                TrafficSource.TOMTOM_LIVE, "poly", null, null, null, 0L,
                NOW, null, null, null, null, null);
        when(tripRepo.findTripByIdForUpdate(tripId)).thenReturn(Optional.of(tripRow));
        when(tripRepo.findStopsByTripId(tripId)).thenReturn(List.of(
                new TripJdbcRepository.TripStopRow(
                        UUID.randomUUID(), tripId, 0, StopType.PICKUP, null,
                        42.81842, 74.62891, "Asanbay", null, "#7890", null, null, null, null),
                new TripJdbcRepository.TripStopRow(
                        UUID.randomUUID(), tripId, 1, StopType.DROPOFF, null,
                        42.87592, 74.60371, "Chuy", null, null, null, null, null, null)
        ));
        when(tripRepo.findExcludedDriversForTrip(tripId)).thenReturn(Set.of());
        when(driverDispatchPort.findNearestCandidate(any(), eq(CarClass.COMFORT), eq(false), eq(Set.of()), eq(5000)))
                .thenReturn(Optional.of(new DriverDispatchQueryPort.CandidateDriver(driver1, 450)));
        when(driverDispatchPort.findNearestCandidate(any(), eq(CarClass.COMFORT), eq(false), eq(Set.of(driver1)), eq(5000)))
                .thenReturn(Optional.of(new DriverDispatchQueryPort.CandidateDriver(driver2, 900)));

        when(tripRepo.nextOfferSequence(tripId)).thenReturn(1, 2);
        doThrow(new DataIntegrityViolationException("ux_offers_pending_driver"))
                .when(tripRepo).insertPendingOffer(any(), eq(tripId), eq(driver1), anyInt(), any(), eq(NOW));

        dispatchService.dispatchNextOffer(tripId);

        verify(tripRepo).insertPendingOffer(any(), eq(tripId), eq(driver2), eq(2), eq(NOW.plusSeconds(20)), eq(NOW));
        verify(eventPublisher).publishEvent(any(TripDomainEvents.DispatchOfferIssuedEvent.class));

        // Exhausted candidates transitions cleanly to NO_DRIVER_FOUND
        when(driverDispatchPort.findNearestCandidate(any(), eq(CarClass.COMFORT), eq(false), eq(Set.of()), eq(5000)))
                .thenReturn(Optional.empty());
        dispatchService.dispatchNextOffer(tripId);
        verify(tripRepo).markNoDriverFound(eq(tripId), anyLong());
    }
}
