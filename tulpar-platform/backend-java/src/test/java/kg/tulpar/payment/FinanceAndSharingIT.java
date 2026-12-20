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
import kg.tulpar.driver.application.DriverService;
import kg.tulpar.organization.domain.OrganizationAdminPort;
import kg.tulpar.payment.application.PaymentService;
import kg.tulpar.pricing.domain.PricingEngineClientPort;
import kg.tulpar.pricing.domain.PricingQuotePort;
import kg.tulpar.pricing.infrastructure.persistence.PriceQuoteJdbcRepository;
import kg.tulpar.rating.application.RatingAndComplaintService;
import kg.tulpar.sharing.application.ShareTripService;
import kg.tulpar.trip.application.TripDispatchService;
import kg.tulpar.trip.application.TripLifecycleService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Tag("integration")
class FinanceAndSharingIT extends AbstractPostgisIT {

    @Autowired
    private TripLifecycleService tripService;
    @Autowired
    private TripDispatchService dispatchService;
    @Autowired
    private DriverService driverService;
    @Autowired
    private PaymentService paymentService;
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

        driverService.upsertMyProfile(driverId, "KG-F1", "Toyota", "Camry", 2021, "White", "01KG 661 AAA", CarClass.COMFORT);
        driverService.verifyDriver(driverId, true, false, "ok");
        driverService.setAvailability(driverId, true, 42.8185, 74.6290);

        UUID quoteId = insertQuote(commuterId, null, OrderType.SINGLE, CarClass.COMFORT, 27_500L);
        var createdTrip = tripService.createTrip(
                commuterId, quoteId, PaymentMethod.CASH, "Gate 2", UUID.randomUUID().toString());
        dispatchService.dispatchNextOffer(createdTrip.id());
        UUID offerId = jdbcClient.sql("SELECT id FROM dispatch_offers WHERE trip_id = :t LIMIT 1")
                .param("t", createdTrip.id())
                .query(UUID.class)
                .single();
        dispatchService.acceptOffer(createdTrip.id(), offerId, driverId, UUID.randomUUID().toString());

        // Create Share link while active
        var shareLink = shareTripService.createShareLink(createdTrip.id(), commuterId);
        assertThat(shareTripService.getPublicTrack(shareLink.token()).driverFirstName()).isNotBlank();

        tripService.transitionStatusByDriver(createdTrip.id(), driverId, TripStatus.DRIVER_EN_ROUTE, null, null);
        tripService.transitionStatusByDriver(createdTrip.id(), driverId, TripStatus.DRIVER_ARRIVED, null, null);
        tripService.transitionStatusByDriver(createdTrip.id(), driverId, TripStatus.IN_PROGRESS, null, null);
        tripService.transitionStatusByDriver(createdTrip.id(), driverId, TripStatus.COMPLETED, null, null);

        // Post-completion public track redacts coordinates
        var redacted = shareTripService.getPublicTrack(shareLink.token());
        assertThat(redacted.driverLocation()).isNull();
        assertThat(redacted.routePolyline()).isNull();

        // Confirm cash -> debits -825 minor units (3% of 27500)
        var cashRes = paymentService.confirmCash(createdTrip.id(), driverId, UUID.randomUUID().toString());
        assertThat(cashRes.commissionDebitedMinorUnits()).isEqualTo(825L);
        assertThat(paymentService.getDriverLedger(driverId, null, null, null, null).summary().currentBalanceMinorUnits())
                .isEqualTo(-825L);
        assertThat(driverService.getMyProfile(driverId).commissionBalanceMinorUnits()).isEqualTo(-825L);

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
