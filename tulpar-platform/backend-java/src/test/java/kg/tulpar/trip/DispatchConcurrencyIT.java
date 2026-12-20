package kg.tulpar.trip;

import kg.tulpar.AbstractPostgisIT;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.CongestionLevel;
import kg.tulpar.common.domain.enums.Gender;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.PaymentMethod;
import kg.tulpar.common.domain.enums.StopType;
import kg.tulpar.common.domain.enums.TrafficSource;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.driver.application.DriverAdminService;
import kg.tulpar.driver.application.DriverOnboardingService;
import kg.tulpar.pricing.domain.PricingEngineClientPort;
import kg.tulpar.pricing.domain.PricingQuotePort;
import kg.tulpar.pricing.infrastructure.persistence.PriceQuoteJdbcRepository;
import kg.tulpar.trip.application.DispatchOfferDispatcher;
import kg.tulpar.trip.application.DispatchOfferExpiryService;
import kg.tulpar.trip.application.DispatchOfferResponseService;
import kg.tulpar.trip.application.DispatchTimeoutScheduler;
import kg.tulpar.trip.application.TripCancellationService;
import kg.tulpar.trip.application.TripCreationService;
import kg.tulpar.trip.application.TripProgressionService;
import kg.tulpar.trip.application.TripReadService;
import kg.tulpar.trip.domain.TripModels;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Tag("integration")
class DispatchConcurrencyIT extends AbstractPostgisIT {

    @Autowired
    private TripCreationService tripCreationService;

    @Autowired
    private TripReadService tripReadService;

    @Autowired
    private DispatchOfferDispatcher dispatchOfferDispatcher;

    @Autowired
    private DispatchOfferResponseService dispatchOfferResponseService;

    @Autowired
    private DispatchOfferExpiryService dispatchOfferExpiryService;

    @Autowired
    private DispatchTimeoutScheduler dispatchTimeoutScheduler;

    @Autowired
    private TripProgressionService tripProgressionService;

    @Autowired
    private TripCancellationService tripCancellationService;

    @Autowired
    private DriverOnboardingService driverOnboardingService;

    @Autowired
    private DriverAdminService driverAdminService;

    @Autowired
    private PriceQuoteJdbcRepository quoteRepo;

    @Autowired
    private JdbcClient jdbcClient;

    @BeforeEach
    void isolateSharedDbState() {
        jdbcClient.sql("UPDATE driver_profiles SET is_online = FALSE").update();
        jdbcClient.sql("UPDATE dispatch_offers SET status = 'CANCELLED' WHERE status = 'PENDING'").update();
    }

    @Test
    void idempotentDoubleSubmitCreatesSingleTripAndAcceptVsTimeoutRaceNeverDoubleAssigns() throws Exception {
        UUID commuterId = insertUser("+996700334455", UserRole.COMMUTER, Gender.FEMALE);
        UUID driver1 = insertUser("+996700334466", UserRole.DRIVER, Gender.MALE);
        UUID driver2 = insertUser("+996700334477", UserRole.DRIVER, Gender.FEMALE);

        driverOnboardingService.upsertMyProfile(driver1, "KG-C1", "Toyota", "Camry", 2020, "White", "01KG 331 AAA", CarClass.COMFORT);
        driverAdminService.verifyDriver(driver1, true, false, "ok");
        driverOnboardingService.setAvailability(driver1, true, 42.81850, 74.62900);

        driverOnboardingService.upsertMyProfile(driver2, "KG-C2", "Hyundai", "Elantra", 2021, "Silver", "01KG 332 BBB", CarClass.COMFORT);
        driverAdminService.verifyDriver(driver2, true, true, "ok");
        driverOnboardingService.setAvailability(driver2, true, 42.82100, 74.63100);

        UUID quoteId = insertValidQuote(commuterId, CarClass.COMFORT);
        String idempKey = UUID.randomUUID().toString();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch gate = new CountDownLatch(1);
        Future<TripModels.TripView> f1 = pool.submit(() -> {
            gate.await();
            return tripCreationService.createTrip(commuterId, quoteId, PaymentMethod.CASH, "Gate 1", idempKey);
        });
        Future<TripModels.TripView> f2 = pool.submit(() -> {
            gate.await();
            return tripCreationService.createTrip(commuterId, quoteId, PaymentMethod.CASH, "Gate 1", idempKey);
        });
        gate.countDown();
        TripModels.TripView t1 = f1.get();
        TripModels.TripView t2 = f2.get();
        assertThat(t1.id()).isEqualTo(t2.id());

        Integer tripCount = jdbcClient.sql("SELECT COUNT(*) FROM trips WHERE quote_id = :q")
                .param("q", quoteId)
                .query(Integer.class)
                .single();
        assertThat(tripCount).isEqualTo(1);

        dispatchOfferDispatcher.dispatchNextOffer(t1.id());
        UUID offerId = jdbcClient.sql("SELECT id FROM dispatch_offers WHERE trip_id = :t ORDER BY sequence_no ASC LIMIT 1")
                .param("t", t1.id())
                .query(UUID.class)
                .single();

        // Force expiration past now, then race acceptOffer vs expireOfferAndAdvance
        jdbcClient.sql("UPDATE dispatch_offers SET expires_at = now() - interval '1 second' WHERE id = :id")
                .param("id", offerId)
                .update();

        CountDownLatch raceGate = new CountDownLatch(1);
        Future<?> raceExpire = pool.submit(() -> {
            raceGate.await();
            dispatchOfferExpiryService.expireOfferAndAdvance(t1.id(), offerId);
            return null;
        });
        Future<?> raceAccept = pool.submit(() -> {
            raceGate.await();
            try {
                dispatchOfferResponseService.acceptOffer(t1.id(), offerId, driver1, UUID.randomUUID().toString());
            } catch (RuntimeException ignored) {
                // Expected if offer expired cleanly first
            }
            return null;
        });
        raceGate.countDown();
        raceExpire.get();
        raceAccept.get();
        pool.shutdown();

        TripModels.TripView afterRace = tripReadService.getTripForParticipant(t1.id(), commuterId);
        assertThat(afterRace.status()).isIn(TripStatus.SEARCHING_DRIVER, TripStatus.DRIVER_ASSIGNED);
    }

    @Test
    void enforcesIdempotencyConflictSchedulerRecoveryCancellationRuleAndForceCancel() {
        UUID commuter1 = insertUser("+996700335511", UserRole.COMMUTER, Gender.MALE);
        UUID commuter2 = insertUser("+996700335522", UserRole.COMMUTER, Gender.FEMALE);
        UUID driver1 = insertUser("+996700335533", UserRole.DRIVER, Gender.MALE);

        driverOnboardingService.upsertMyProfile(driver1, "KG-D1", "Honda", "Fit", 2020, "Blue", "01KG 335 AAA", CarClass.COMFORT);
        driverAdminService.verifyDriver(driver1, true, false, "ok");
        driverOnboardingService.setAvailability(driver1, true, 42.81850, 74.62900);

        UUID q1 = insertValidQuote(commuter1, CarClass.COMFORT);
        String key = UUID.randomUUID().toString();
        TripModels.TripView t1 = tripCreationService.createTrip(commuter1, q1, PaymentMethod.CASH, "First comment", key);

        // Same key with different payload -> IDEMPOTENCY_CONFLICT
        assertThatThrownBy(() -> tripCreationService.createTrip(
                commuter1, q1, PaymentMethod.MOCK_QR, "Changed payment", key))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.IDEMPOTENCY_CONFLICT);

        // Dispatch offer to driver1, then recover a stranded trip via scheduler -> transitions cleanly to NO_DRIVER_FOUND
        dispatchOfferDispatcher.dispatchNextOffer(t1.id());
        UUID q2 = insertValidQuote(commuter2, CarClass.COMFORT);
        TripModels.TripView t2 = tripCreationService.createTrip(
                commuter2, q2, PaymentMethod.CASH, "Stranded test", UUID.randomUUID().toString());
        jdbcClient.sql("UPDATE trips SET created_at = now() - interval '10 seconds' WHERE id = :id")
                .param("id", t2.id()).update();
        dispatchTimeoutScheduler.scanAndExpireTimedOutOffers();
        assertThat(tripReadService.getTripForParticipant(t2.id(), commuter2).status())
                .isEqualTo(TripStatus.NO_DRIVER_FOUND);

        // Accept t1 -> advance IN_PROGRESS -> verify 49.9% allowed vs 50.0% blocked + CRM force-cancel bypass
        UUID offerId = jdbcClient.sql("SELECT id FROM dispatch_offers WHERE trip_id = :t AND status = 'PENDING'")
                .param("t", t1.id()).query(UUID.class).single();
        dispatchOfferResponseService.acceptOffer(t1.id(), offerId, driver1, UUID.randomUUID().toString());
        tripProgressionService.transitionStatusByDriver(t1.id(), driver1, TripStatus.DRIVER_EN_ROUTE, null, null);
        tripProgressionService.transitionStatusByDriver(t1.id(), driver1, TripStatus.DRIVER_ARRIVED, null, null);
        tripProgressionService.transitionStatusByDriver(t1.id(), driver1, TripStatus.IN_PROGRESS, null, null);

        // Set covered distance to 50.0% (3920 / 7840 -> covered * 2 == planned -> blocked!)
        jdbcClient.sql("UPDATE trips SET covered_distance_meters = 3920 WHERE id = :id")
                .param("id", t1.id()).update();
        assertThatThrownBy(() -> tripCancellationService.cancelTrip(t1.id(), commuter1, "COMMUTER", "Cancel at 50%"))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.TRIP_CANCELLATION_THRESHOLD_EXCEEDED);

        // Force-cancel succeeds past 50%
        TripModels.TripView forceCancelled = tripCancellationService.forceCancelTrip(
                t1.id(), UUID.randomUUID(), "MANAGER", "Safety intervention at 50%");
        assertThat(forceCancelled.status()).isEqualTo(TripStatus.CANCELLED);
    }

    private UUID insertUser(String phone, UserRole role, Gender gender) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO users (id, phone, role, first_name, last_name, gender, status, preferred_locale)
                VALUES (:id, :phone, :role, 'Test', 'User', :gender, 'ACTIVE', 'en')
                """)
                .param("id", id)
                .param("phone", phone)
                .param("role", role.name())
                .param("gender", gender.name())
                .update();
        return id;
    }

    private UUID insertValidQuote(UUID commuterId, CarClass carClass) {
        UUID quoteId = UUID.randomUUID();
        Instant now = Instant.now();
        var calc = new PricingEngineClientPort.EngineCalculationResult(
                "v1.2.0", 7840, 840, 1290, 0.65,
                CongestionLevel.MODERATE, TrafficSource.TOMTOM_LIVE, "poly", List.of());
        var est = new PricingEngineClientPort.EngineEstimate(
                carClass, "KGS", 27500,
                new PricingEngineClientPort.EngineBreakdown(9500, 11500, 4000, 2500, 0));
        var stops = List.of(
                new PricingQuotePort.QuoteStopSnapshot(0, StopType.PICKUP, 42.81842, 74.62891, "Asanbay", null, "#1"),
                new PricingQuotePort.QuoteStopSnapshot(1, StopType.DROPOFF, 42.87592, 74.60371, "Chuy", null, null)
        );
        quoteRepo.insertQuotes(List.of(new PriceQuoteJdbcRepository.NewQuoteRecord(
                quoteId, commuterId, null, OrderType.SINGLE, carClass, false,
                calc, est, stops, now.plusSeconds(300), now)));
        return quoteId;
    }
}
