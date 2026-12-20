package kg.tulpar.analytics;

import kg.tulpar.AbstractPostgisIT;
import kg.tulpar.analytics.domain.AnalyticsQueryPort;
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
import kg.tulpar.payment.application.CashPaymentService;
import kg.tulpar.pricing.domain.PricingEngineClientPort;
import kg.tulpar.pricing.domain.PricingQuotePort;
import kg.tulpar.pricing.infrastructure.persistence.PriceQuoteJdbcRepository;
import kg.tulpar.trip.application.DispatchOfferDispatcher;
import kg.tulpar.trip.application.DispatchOfferResponseService;
import kg.tulpar.trip.application.TelemetryIngestionService;
import kg.tulpar.trip.application.TripCancellationService;
import kg.tulpar.trip.application.TripCreationService;
import kg.tulpar.trip.application.TripProgressionService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Tag("integration")
class AnalyticsIT extends AbstractPostgisIT {

    @Autowired
    private AnalyticsQueryPort analyticsPort;
    @Autowired
    private TripCreationService tripCreationService;
    @Autowired
    private DispatchOfferDispatcher offerDispatcher;
    @Autowired
    private DispatchOfferResponseService offerResponseService;
    @Autowired
    private TripProgressionService progressionService;
    @Autowired
    private TripCancellationService cancellationService;
    @Autowired
    private TelemetryIngestionService telemetryIngestionService;
    @Autowired
    private CashPaymentService cashPaymentService;
    @Autowired
    private DriverOnboardingService driverOnboardingService;
    @Autowired
    private DriverAdminService driverAdminService;
    @Autowired
    private PriceQuoteJdbcRepository quoteRepo;
    @Autowired
    private JdbcClient jdbcClient;

    @Test
    void queriesAnalyticsViewsTimeseriesEmptyRangeAndValidatesCsvAndParquetExports() {
        jdbcClient.sql("UPDATE driver_profiles SET is_online = FALSE").update();
        jdbcClient.sql("UPDATE dispatch_offers SET status = 'CANCELLED' WHERE status = 'PENDING'").update();

        UUID commuterId = insertUser("+996700880011", UserRole.COMMUTER, Gender.FEMALE, "ACTIVE");
        UUID driverId = insertUser("+996700880022", UserRole.DRIVER, Gender.MALE, "ACTIVE");
        UUID blockedDriverId = insertUser("+996700880033", UserRole.DRIVER, Gender.MALE, "BLOCKED");

        driverOnboardingService.upsertMyProfile(
                driverId, "KG-A1", "Toyota", "Camry", 2021, "White", "01KG 881 AAA", CarClass.COMFORT);
        driverAdminService.verifyDriver(driverId, true, false, "ok");
        driverOnboardingService.setAvailability(driverId, true, 42.8185, 74.6290);

        // Blocked online driver must NOT count in activeDriversOnlineNow
        jdbcClient.sql("""
                INSERT INTO driver_profiles (user_id, verification_status, license_number, is_online, women_verified, updated_at, created_at)
                VALUES (:id, 'VERIFIED', 'KG-BLK', TRUE, FALSE, now(), now())
                """).param("id", blockedDriverId).update();

        // 1. Complete 1 CASH trip with telemetry points
        UUID q1 = insertQuote(commuterId, CarClass.COMFORT, 30_000L);
        var t1 = tripCreationService.createTrip(commuterId, q1, PaymentMethod.CASH, "Analytics 1", UUID.randomUUID().toString());
        offerDispatcher.dispatchNextOffer(t1.id());
        UUID offer1 = jdbcClient.sql("SELECT id FROM dispatch_offers WHERE trip_id = :t LIMIT 1")
                .param("t", t1.id()).query(UUID.class).single();
        offerResponseService.acceptOffer(t1.id(), offer1, driverId, UUID.randomUUID().toString());
        progressionService.transitionStatusByDriver(t1.id(), driverId, TripStatus.DRIVER_EN_ROUTE, 42.8185, 74.6290);
        progressionService.transitionStatusByDriver(t1.id(), driverId, TripStatus.DRIVER_ARRIVED, 42.8185, 74.6290);
        progressionService.transitionStatusByDriver(t1.id(), driverId, TripStatus.IN_PROGRESS, 42.8185, 74.6290);
        telemetryIngestionService.ingestTelemetry(driverId, 42.8320, 74.6180, 15.0, 42.0, 5.0, Instant.now());
        telemetryIngestionService.ingestTelemetry(driverId, 42.8759, 74.6037, 10.0, 36.0, 4.0, Instant.now());
        progressionService.transitionStatusByDriver(t1.id(), driverId, TripStatus.COMPLETED, 42.8759, 74.6037);
        cashPaymentService.confirmCash(t1.id(), driverId, UUID.randomUUID().toString());

        // 2. Return driver near pickup and cancel 1 trip cleanly before completion
        driverOnboardingService.setAvailability(driverId, true, 42.8185, 74.6290);
        UUID q2 = insertQuote(commuterId, CarClass.COMFORT, 25_000L);
        var t2 = tripCreationService.createTrip(commuterId, q2, PaymentMethod.CASH, "Cancel 2", UUID.randomUUID().toString());
        cancellationService.cancelTrip(t2.id(), commuterId, "COMMUTER", "Changed plans");

        Instant to = Instant.now().plus(1, ChronoUnit.HOURS);
        Instant from = to.minus(2, ChronoUnit.DAYS);

        var summary = analyticsPort.getSummary(from, to);
        assertThat(summary.currency()).isEqualTo("KGS");
        assertThat(summary.totalTrips()).isGreaterThanOrEqualTo(2);
        assertThat(summary.completedTrips()).isGreaterThanOrEqualTo(1);
        assertThat(summary.cancelledTrips()).isGreaterThanOrEqualTo(1);
        assertThat(summary.grossMerchandiseValueMinorUnits()).isGreaterThanOrEqualTo(30_000L);
        assertThat(summary.platformCommissionMinorUnits()).isGreaterThanOrEqualTo(900L);
        assertThat(summary.activeDriversOnlineNow()).isEqualTo(1L);

        // Empty date range must return zero stats without division-by-zero
        Instant emptyFrom = Instant.now().plus(30, ChronoUnit.DAYS);
        Instant emptyTo = emptyFrom.plus(2, ChronoUnit.DAYS);
        var emptySummary = analyticsPort.getSummary(emptyFrom, emptyTo);
        assertThat(emptySummary.totalTrips()).isZero();
        assertThat(emptySummary.completionRatePercent()).isZero();
        assertThat(analyticsPort.getTimeseries(emptyFrom, emptyTo, AnalyticsQueryPort.Granularity.DAY)).isEmpty();

        // Timeseries DAY & HOUR
        assertThat(analyticsPort.getTimeseries(from, to, AnalyticsQueryPort.Granularity.DAY)).isNotEmpty();
        assertThat(analyticsPort.getTimeseries(from, to, AnalyticsQueryPort.Granularity.HOUR)).isNotEmpty();

        // CSV & Parquet exports for TRIPS and TELEMETRY
        ByteArrayOutputStream tripsCsvOut = new ByteArrayOutputStream();
        analyticsPort.exportDataset(AnalyticsQueryPort.Dataset.TRIPS, AnalyticsQueryPort.ExportFormat.CSV, from, to, tripsCsvOut);
        String tripsCsv = tripsCsvOut.toString(StandardCharsets.UTF_8);
        assertThat(tripsCsv).contains("trip_id,order_type,car_class");
        assertThat(tripsCsv).contains(t1.id().toString());
        assertThat(tripsCsv).contains("hour_of_day_bishkek");
        assertThat(tripsCsv).doesNotContain("+996");

        ByteArrayOutputStream tripsParquetOut = new ByteArrayOutputStream();
        analyticsPort.exportDataset(AnalyticsQueryPort.Dataset.TRIPS, AnalyticsQueryPort.ExportFormat.PARQUET, from, to, tripsParquetOut);
        byte[] tripsParquet = tripsParquetOut.toByteArray();
        assertThat(tripsParquet.length).isGreaterThan(100);
        assertThat(new String(tripsParquet, 0, 4, StandardCharsets.US_ASCII)).isEqualTo("PAR1");
        assertThat(new String(tripsParquet, tripsParquet.length - 4, 4, StandardCharsets.US_ASCII)).isEqualTo("PAR1");

        ByteArrayOutputStream telCsvOut = new ByteArrayOutputStream();
        analyticsPort.exportDataset(AnalyticsQueryPort.Dataset.TELEMETRY, AnalyticsQueryPort.ExportFormat.CSV, from, to, telCsvOut);
        assertThat(telCsvOut.toString(StandardCharsets.UTF_8)).contains(t1.id().toString());

        ByteArrayOutputStream telParquetOut = new ByteArrayOutputStream();
        analyticsPort.exportDataset(AnalyticsQueryPort.Dataset.TELEMETRY, AnalyticsQueryPort.ExportFormat.PARQUET, from, to, telParquetOut);
        byte[] telParquet = telParquetOut.toByteArray();
        assertThat(new String(telParquet, 0, 4, StandardCharsets.US_ASCII)).isEqualTo("PAR1");
        assertThat(new String(telParquet, telParquet.length - 4, 4, StandardCharsets.US_ASCII)).isEqualTo("PAR1");
    }

    private UUID insertUser(String phone, UserRole role, Gender gender, String status) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO users (id, phone, role, first_name, last_name, gender, status, preferred_locale)
                VALUES (:id, :phone, :role, 'Analytics', 'User', :gender, :status, 'en')
                """)
                .param("id", id)
                .param("phone", phone)
                .param("role", role.name())
                .param("gender", gender.name())
                .param("status", status)
                .update();
        return id;
    }

    private UUID insertQuote(UUID commuterId, CarClass carClass, long amount) {
        UUID quoteId = UUID.randomUUID();
        Instant now = Instant.now();
        var calc = new PricingEngineClientPort.EngineCalculationResult(
                "v1.2.0", 7840, 840, 1290, 0.65,
                CongestionLevel.MODERATE, TrafficSource.TOMTOM_LIVE, "poly", List.of());
        var est = new PricingEngineClientPort.EngineEstimate(
                carClass, "KGS", amount,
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
