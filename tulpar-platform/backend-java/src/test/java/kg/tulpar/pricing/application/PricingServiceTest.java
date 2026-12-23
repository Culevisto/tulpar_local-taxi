package kg.tulpar.pricing.application;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.AccountStatus;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.CongestionLevel;
import kg.tulpar.common.domain.enums.Gender;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.StopType;
import kg.tulpar.common.domain.enums.TrafficSource;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.driver.domain.DriverDispatchQueryPort;
import kg.tulpar.geo.domain.EntryPointQueryPort;
import kg.tulpar.identity.domain.UserQueryPort;
import kg.tulpar.organization.domain.OrganizationQueryPort;
import kg.tulpar.pricing.domain.PricingEngineClientPort;
import kg.tulpar.pricing.domain.QuoteTtlProvider;
import kg.tulpar.pricing.infrastructure.persistence.PriceQuoteJdbcRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PricingServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-18T14:30:00Z");

    @Mock
    private PricingEngineClientPort engineClient;
    @Mock
    private PriceQuoteJdbcRepository quoteRepo;
    @Mock
    private UserQueryPort userQueryPort;
    @Mock
    private OrganizationQueryPort orgQueryPort;
    @Mock
    private EntryPointQueryPort entryPointPort;
    @Mock
    private DriverDispatchQueryPort driverDispatchPort;

    private PricingService pricingService;

    @BeforeEach
    void setUp() {
        QuoteTtlProvider ttlProvider = () -> 300;
        Clock fixedClock = Clock.fixed(NOW, ZoneOffset.UTC);
        TimeProvider timeProvider = new TimeProvider() {
            @Override
            public Instant now() {
                return NOW;
            }

            @Override
            public Clock clock() {
                return fixedClock;
            }
        };
        PricingLookupTxHelper lookupTxHelper = new PricingLookupTxHelper(
                userQueryPort, orgQueryPort, entryPointPort, driverDispatchPort);
        pricingService = new PricingService(
                engineClient, quoteRepo, ttlProvider, lookupTxHelper, timeProvider);
    }

    @Test
    void enforcesWomenEligibilityAndB2bMembershipAndBishkekBounds() {
        UUID maleId = UUID.randomUUID();
        when(userQueryPort.findById(maleId)).thenReturn(Optional.of(user(maleId, Gender.MALE)));

        List<PricingService.QuoteStopInput> singleStops = List.of(
                new PricingService.QuoteStopInput(0, StopType.PICKUP, 42.81842, 74.62891, "Asanbay", null),
                new PricingService.QuoteStopInput(1, StopType.DROPOFF, 42.87592, 74.60371, "Chuy", null)
        );

        assertThatThrownBy(() -> pricingService.createQuote(
                maleId, OrderType.SINGLE, null, true, null, singleStops))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.WOMEN_OPTION_NOT_ELIGIBLE);

        UUID orgId = UUID.randomUUID();
        when(orgQueryPort.isActiveMember(maleId, orgId)).thenReturn(false);
        assertThatThrownBy(() -> pricingService.createQuote(
                maleId, OrderType.B2B_BATCH, orgId, false, null, List.of(
                        new PricingService.QuoteStopInput(0, StopType.PICKUP, 42.81, 74.62, "A", null),
                        new PricingService.QuoteStopInput(1, StopType.WAYPOINT_PICKUP, 42.84, 74.61, "B", null),
                        new PricingService.QuoteStopInput(2, StopType.DROPOFF, 42.87, 74.60, "C", null)
                )))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.B2B_ORG_MEMBERSHIP_REQUIRED);

        assertThatThrownBy(() -> pricingService.createQuote(
                maleId, OrderType.SINGLE, null, false, null, List.of(
                        new PricingService.QuoteStopInput(0, StopType.PICKUP, 42.81, 74.62, "Bishkek", null),
                        new PricingService.QuoteStopInput(1, StopType.DROPOFF, 40.50, 72.80, "Osh", null)
                )))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.OUTSIDE_SERVICE_AREA);
    }

    @Test
    @SuppressWarnings("unchecked")
    void createsImmutableQuoteWithEntryPointBarrierSnapshotAndFiveMinuteTtl() {
        UUID femaleId = UUID.randomUUID();
        UUID entryPointId = UUID.randomUUID();
        when(userQueryPort.findById(femaleId)).thenReturn(Optional.of(user(femaleId, Gender.FEMALE)));
        when(entryPointPort.findActiveByIds(any())).thenReturn(java.util.Map.of(
                entryPointId,
                new EntryPointQueryPort.EntryPointSnapshot(
                        entryPointId, "Asanbay Gate 2", "Асанбай", "Tokombaev",
                        42.81842, 74.62891, "#7890", null, null, NOW)));

        var breakdown = new PricingEngineClientPort.EngineBreakdown(7000, 9400, 3100, 2000, 0);
        when(engineClient.calculate(any(), any(), eq(OrderType.SINGLE), eq(NOW))).thenReturn(
                new PricingEngineClientPort.EngineCalculationResult(
                        "v1.2.0", 7840, 840, 1290, 0.65,
                        CongestionLevel.MODERATE, TrafficSource.TOMTOM_LIVE, "abcd",
                        List.of(new PricingEngineClientPort.EngineEstimate(
                                CarClass.ECONOMY, "KGS", 21500, breakdown))));
        when(driverDispatchPort.countNearbyVerifiedOnlineDriversByClass(any(), eq(true), eq(5000)))
                .thenReturn(java.util.Map.of(CarClass.ECONOMY, 4));

        var response = pricingService.createQuote(
                femaleId, OrderType.SINGLE, null, true, null,
                List.of(
                        new PricingService.QuoteStopInput(0, StopType.PICKUP, 42.81842, 74.62891, "Asanbay", entryPointId),
                        new PricingService.QuoteStopInput(1, StopType.DROPOFF, 42.87592, 74.60371, "Chuy", null)
                ));

        assertThat(response.expiresAt()).isEqualTo(NOW.plusSeconds(300));
        assertThat(response.quotes()).hasSize(1);
        assertThat(response.quotes().getFirst().totalAmountMinorUnits()).isEqualTo(21500);
        assertThat(response.quotes().getFirst().availableDriversNearby()).isEqualTo(4);

        ArgumentCaptor<List<PriceQuoteJdbcRepository.NewQuoteRecord>> captor = ArgumentCaptor.forClass(List.class);
        verify(quoteRepo).insertQuotes(captor.capture());
        assertThat(captor.getValue().getFirst().stopsSnapshot().getFirst().barrierCodeSnapshot()).isEqualTo("#7890");
    }

    private UserQueryPort.UserSnapshot user(UUID id, Gender gender) {
        return new UserQueryPort.UserSnapshot(
                id, "+996700123456", UserRole.COMMUTER, "Aigul", "Asanova", gender, AccountStatus.ACTIVE, "en", 5.0, 0);
    }
}
