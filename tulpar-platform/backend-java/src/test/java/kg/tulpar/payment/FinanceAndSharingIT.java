package kg.tulpar.payment;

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
import kg.tulpar.organization.domain.OrganizationAdminPort;
import kg.tulpar.payment.application.CashPaymentService;
import kg.tulpar.payment.application.DriverLedgerQueryService;
import kg.tulpar.payment.application.QrPaymentService;
import kg.tulpar.payment.domain.PaymentModels;
import kg.tulpar.pricing.domain.PricingEngineClientPort;
import kg.tulpar.pricing.domain.PricingQuotePort;
import kg.tulpar.pricing.infrastructure.persistence.PriceQuoteJdbcRepository;
import kg.tulpar.rating.application.RatingAndComplaintService;
import kg.tulpar.sharing.application.ShareTripService;
import kg.tulpar.trip.application.DispatchOfferDispatcher;
import kg.tulpar.trip.application.DispatchOfferResponseService;
import kg.tulpar.trip.application.TripCreationService;
import kg.tulpar.trip.application.TripProgressionService;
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
class FinanceAndSharingIT extends AbstractPostgisIT {

    @Autowired
    private TripCreationService tripCreationService;
    @Autowired
    private TripProgressionService tripProgressionService;
    @Autowired
    private DispatchOfferDispatcher dispatchOfferDispatcher;
    @Autowired
    private DispatchOfferResponseService dispatchOfferResponseService;
    @Autowired
    private DriverOnboardingService driverOnboardingService;

    @Autowired
    private DriverAdminService driverAdminService;
    @Autowired
    private CashPaymentService cashPaymentService;
    @Autowired
    private QrPaymentService qrPaymentService;
    @Autowired
    private DriverLedgerQueryService driverLedgerQueryService;
    @Autowired
    private RatingAndComplaintService ratingService;
    @Autowired
    private ShareTripService shareTripService;
    @Autowired
    private OrganizationAdminPort orgAdminPort;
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
    void endToEndPaymentLedgerRatingsAndShareTripRedaction() {
        UUID commuterId = insertUser("+996700660011", UserRole.COMMUTER, Gender.FEMALE);
        UUID driverId = insertUser("+996700660022", UserRole.DRIVER, Gender.MALE);

        driverOnboardingService.upsertMyProfile(driverId, "KG-F1", "Toyota", "Camry", 2021, "White", "01KG 661 AAA", CarClass.COMFORT);
        driverAdminService.verifyDriver(driverId, true, false, "ok");
        driverOnboardingService.setAvailability(driverId, true, 42.8185, 74.6290);

        UUID quoteId = insertQuote(commuterId, null, OrderType.SINGLE, CarClass.COMFORT, 27_500L);
        var createdTrip = tripCreationService.createTrip(
                commuterId, quoteId, PaymentMethod.CASH, "Gate 2", UUID.randomUUID().toString());
        dispatchOfferDispatcher.dispatchNextOffer(createdTrip.id());
        UUID offerId = jdbcClient.sql("SELECT id FROM dispatch_offers WHERE trip_id = :t LIMIT 1")
                .param("t", createdTrip.id())
                .query(UUID.class)
                .single();
        dispatchOfferResponseService.acceptOffer(createdTrip.id(), offerId, driverId, UUID.randomUUID().toString());

        // Create Share link while active
        var shareLink = shareTripService.createShareLink(createdTrip.id(), commuterId);
        assertThat(shareTripService.getPublicTrack(shareLink.token()).driverFirstName()).isNotBlank();

        tripProgressionService.transitionStatusByDriver(createdTrip.id(), driverId, TripStatus.DRIVER_EN_ROUTE, null, null);
        tripProgressionService.transitionStatusByDriver(createdTrip.id(), driverId, TripStatus.DRIVER_ARRIVED, null, null);
        tripProgressionService.transitionStatusByDriver(createdTrip.id(), driverId, TripStatus.IN_PROGRESS, null, null);
        tripProgressionService.transitionStatusByDriver(createdTrip.id(), driverId, TripStatus.COMPLETED, null, null);

        // Post-completion public track redacts coordinates
        var redacted = shareTripService.getPublicTrack(shareLink.token());
        assertThat(redacted.driverLocation()).isNull();
        assertThat(redacted.routePolyline()).isNull();

        // Confirm cash -> debits -825 minor units (3% of 27500)
        var cashRes = cashPaymentService.confirmCash(createdTrip.id(), driverId, UUID.randomUUID().toString());
        assertThat(cashRes.commissionDebitedMinorUnits()).isEqualTo(825L);
        assertThat(driverLedgerQueryService.getDriverLedger(driverId, null, null, null, null).summary().currentBalanceMinorUnits())
                .isEqualTo(-825L);
        assertThat(driverOnboardingService.getMyProfile(driverId).commissionBalanceMinorUnits()).isEqualTo(-825L);

        // Mutual ratings allowed once per direction
        ratingService.submitRating(createdTrip.id(), commuterId, 5, "Great");
        ratingService.submitRating(createdTrip.id(), driverId, 5, "Polite");
        assertThatThrownBy(() -> ratingService.submitRating(createdTrip.id(), commuterId, 4, "Dup"))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.RATING_ALREADY_SUBMITTED);

        // Org creation works cleanly
        var org = orgAdminPort.createOrganization("Roasters LLC", "01234567890123", "fin@roasters.kg", "+996555111222");
        orgAdminPort.addMemberByPhone(org.id(), "+996700660011");
        assertThat(orgAdminPort.listMembers(org.id())).hasSize(1);
    }

    @Test
    void concurrentCashConfirmDuringInProgressDebitsOnceAndMockQrAndB2bSettleCorrectly() throws Exception {
        UUID commuterId = insertUser("+996700665511", UserRole.COMMUTER, Gender.FEMALE);
        UUID driverId = insertUser("+996700665522", UserRole.DRIVER, Gender.MALE);
        driverOnboardingService.upsertMyProfile(driverId, "KG-F2", "Hyundai", "Sonata", 2021, "Silver", "01KG 665 BBB", CarClass.COMFORT);
        driverAdminService.verifyDriver(driverId, true, false, "ok");
        driverOnboardingService.setAvailability(driverId, true, 42.8185, 74.6290);

        // Concurrent double cash-confirm while trip is IN_PROGRESS -> strictly 1 debit
        UUID q1 = insertQuote(commuterId, null, OrderType.SINGLE, CarClass.COMFORT, 20_000L);
        var cashTrip = tripCreationService.createTrip(commuterId, q1, PaymentMethod.CASH, "Concurrent cash", UUID.randomUUID().toString());
        dispatchOfferDispatcher.dispatchNextOffer(cashTrip.id());
        UUID offer1 = jdbcClient.sql("SELECT id FROM dispatch_offers WHERE trip_id = :t AND status = 'PENDING'")
                .param("t", cashTrip.id()).query(UUID.class).single();
        dispatchOfferResponseService.acceptOffer(cashTrip.id(), offer1, driverId, UUID.randomUUID().toString());
        tripProgressionService.transitionStatusByDriver(cashTrip.id(), driverId, TripStatus.DRIVER_EN_ROUTE, null, null);
        tripProgressionService.transitionStatusByDriver(cashTrip.id(), driverId, TripStatus.DRIVER_ARRIVED, null, null);
        tripProgressionService.transitionStatusByDriver(cashTrip.id(), driverId, TripStatus.IN_PROGRESS, null, null);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch gate = new CountDownLatch(1);
        Future<String> c1 = pool.submit(() -> {
            gate.await();
            try {
                return "OK:" + cashPaymentService.confirmCash(cashTrip.id(), driverId, UUID.randomUUID().toString()).commissionDebitedMinorUnits();
            } catch (TulparException ex) {
                return "ERR:" + ex.getErrorCode().name();
            }
        });
        Future<String> c2 = pool.submit(() -> {
            gate.await();
            try {
                return "OK:" + cashPaymentService.confirmCash(cashTrip.id(), driverId, UUID.randomUUID().toString()).commissionDebitedMinorUnits();
            } catch (TulparException ex) {
                return "ERR:" + ex.getErrorCode().name();
            }
        });
        gate.countDown();
        String r1 = c1.get();
        String r2 = c2.get();
        pool.shutdown();
        assertThat(List.of(r1, r2)).containsExactlyInAnyOrder("OK:600", "ERR:INVALID_TRIP_TRANSITION");
        assertThat(driverLedgerQueryService.getDriverLedger(driverId, null, null, null, null).summary().currentBalanceMinorUnits())
                .isEqualTo(-600L);

        tripProgressionService.transitionStatusByDriver(cashTrip.id(), driverId, TripStatus.COMPLETED, null, null);

        // MOCK_QR intent + confirm credits driver net = 30000 - 900 = 29100
        UUID q2 = insertQuote(commuterId, null, OrderType.SINGLE, CarClass.COMFORT, 30_000L);
        var qrTrip = tripCreationService.createTrip(commuterId, q2, PaymentMethod.MOCK_QR, "QR ride", UUID.randomUUID().toString());
        dispatchOfferDispatcher.dispatchNextOffer(qrTrip.id());
        UUID offer2 = jdbcClient.sql("SELECT id FROM dispatch_offers WHERE trip_id = :t AND status = 'PENDING'")
                .param("t", qrTrip.id()).query(UUID.class).single();
        dispatchOfferResponseService.acceptOffer(qrTrip.id(), offer2, driverId, UUID.randomUUID().toString());
        tripProgressionService.transitionStatusByDriver(qrTrip.id(), driverId, TripStatus.DRIVER_EN_ROUTE, null, null);
        tripProgressionService.transitionStatusByDriver(qrTrip.id(), driverId, TripStatus.DRIVER_ARRIVED, null, null);
        tripProgressionService.transitionStatusByDriver(qrTrip.id(), driverId, TripStatus.IN_PROGRESS, null, null);

        PaymentModels.QrIntentResponse qrIntent = qrPaymentService.createQrIntent(
                qrTrip.id(), commuterId, UUID.randomUUID().toString());
        var confirmRes = qrPaymentService.confirmMockQr(
                qrIntent.paymentId(), commuterId, "SUCCESS", UUID.randomUUID().toString());
        assertThat(confirmRes.status().name()).isEqualTo("PAID");
        assertThat(driverLedgerQueryService.getDriverLedger(driverId, null, null, null, null).summary().currentBalanceMinorUnits())
                .isEqualTo(-600L + 29_100L);
        tripProgressionService.transitionStatusByDriver(qrTrip.id(), driverId, TripStatus.COMPLETED, null, null);

        // B2B_BATCH organization invoice created on COMPLETED
        var org = orgAdminPort.createOrganization("B2B Tech KG", "99887766554433", "b2b@tech.kg", "+996555889900");
        orgAdminPort.addMemberByPhone(org.id(), "+996700665511");
        UUID q3 = insertQuote(commuterId, org.id(), OrderType.B2B_BATCH, CarClass.COMFORT, 50_000L);
        var b2bTrip = tripCreationService.createTrip(
                commuterId, q3, PaymentMethod.ORGANIZATION_INVOICE, "B2B doc", UUID.randomUUID().toString());
        dispatchOfferDispatcher.dispatchNextOffer(b2bTrip.id());
        UUID offer3 = jdbcClient.sql("SELECT id FROM dispatch_offers WHERE trip_id = :t AND status = 'PENDING'")
                .param("t", b2bTrip.id()).query(UUID.class).single();
        dispatchOfferResponseService.acceptOffer(b2bTrip.id(), offer3, driverId, UUID.randomUUID().toString());
        tripProgressionService.transitionStatusByDriver(b2bTrip.id(), driverId, TripStatus.DRIVER_EN_ROUTE, null, null);
        tripProgressionService.transitionStatusByDriver(b2bTrip.id(), driverId, TripStatus.DRIVER_ARRIVED, null, null);
        tripProgressionService.transitionStatusByDriver(b2bTrip.id(), driverId, TripStatus.IN_PROGRESS, null, null);
        tripProgressionService.transitionStatusByDriver(b2bTrip.id(), driverId, TripStatus.COMPLETED, null, null);

        Integer invoiceRows = jdbcClient.sql("""
                SELECT COUNT(*) FROM organization_invoices
                WHERE organization_id = :orgId AND trip_id = :tripId AND amount_minor = 50000
                """)
                .param("orgId", org.id())
                .param("tripId", b2bTrip.id())
                .query(Integer.class)
                .single();
        assertThat(invoiceRows).isEqualTo(1);
    }

    private UUID insertUser(String phone, UserRole role, Gender gender) {
        UUID id = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO users (id, phone, role, first_name, last_name, gender, status, preferred_locale)
                VALUES (:id, :phone, :role, 'Test', 'Person', :gender, 'ACTIVE', 'en')
                """)
                .param("id", id)
                .param("phone", phone)
                .param("role", role.name())
                .param("gender", gender.name())
                .update();
        return id;
    }

    private UUID insertQuote(UUID commuterId, UUID orgId, OrderType orderType, CarClass carClass, long amount) {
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
                quoteId, commuterId, orgId, orderType, carClass, false,
                calc, est, stops, now.plusSeconds(300), now)));
        return quoteId;
    }
}
