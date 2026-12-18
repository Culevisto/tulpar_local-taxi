package kg.tulpar.payment.application;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.LedgerEntryType;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.PaymentMethod;
import kg.tulpar.common.domain.enums.PaymentStatus;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.organization.domain.OrganizationInvoicePort;
import kg.tulpar.payment.domain.PaymentGateway;
import kg.tulpar.payment.infrastructure.MockQrPaymentGateway;
import kg.tulpar.payment.infrastructure.persistence.PaymentJdbcRepository;
import kg.tulpar.trip.domain.TripQueryPort;
import kg.tulpar.trip.domain.events.TripDomainEvents;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-18T14:53:00Z");

    @Mock
    private PaymentJdbcRepository paymentRepo;
    @Mock
    private TripQueryPort tripQueryPort;
    @Mock
    private OrganizationInvoicePort invoicePort;
    @Mock
    private ApplicationEventPublisher eventPublisher;
    @Mock
    private SimpMessagingTemplate messagingTemplate;
    @Mock
    private Environment environment;

    private PaymentService paymentService;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        TimeProvider tp = new TimeProvider() {
            @Override
            public Instant now() {
                return NOW;
            }

            @Override
            public Clock clock() {
                return clock;
            }
        };
        PaymentGateway gw = new MockQrPaymentGateway();
        paymentService = new PaymentService(
                paymentRepo, tripQueryPort, invoicePort, gw, () -> 300,
                eventPublisher, messagingTemplate, environment, tp);
    }

    @Test
    void roundsCommissionUsingHalfUpIntegerArithmetic() {
        assertThat(PaymentService.computeCommissionMinor(27_500L, 300)).isEqualTo(825L);
        assertThat(PaymentService.computeCommissionMinor(10_017L, 300)).isEqualTo(301L);
        assertThat(PaymentService.computeCommissionMinor(10_016L, 300)).isEqualTo(300L);
    }

    @Test
    void confirmCashDebitsCommissionAndRejectsNonAssignedDriver() {
        UUID tripId = UUID.randomUUID();
        UUID commuterId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();
        String key = UUID.randomUUID().toString();

        when(paymentRepo.findIdempotencyForUpdate(eq(driverId), eq(UUID.fromString(key)), any()))
                .thenReturn(Optional.empty());
        when(tripQueryPort.findAuthorizationSnapshot(tripId)).thenReturn(Optional.of(
                new TripQueryPort.TripAuthorizationSnapshot(
                        tripId, commuterId, driverId, null, TripStatus.COMPLETED,
                        OrderType.SINGLE, CarClass.COMFORT, PaymentMethod.CASH, 27_500L, "KGS", 7840, 7800, 900,
                        NOW.minusSeconds(900), NOW)));
        when(paymentRepo.findByTripIdForUpdate(tripId)).thenReturn(Optional.empty());

        var res = paymentService.confirmCash(tripId, driverId, key);

        assertThat(res.status()).isEqualTo(PaymentStatus.PAID);
        assertThat(res.commissionDebitedMinorUnits()).isEqualTo(825L);
        verify(paymentRepo).insertLedgerEntry(
                eq(driverId), eq(tripId), eq(LedgerEntryType.CASH_COMMISSION_DEBIT),
                eq(-825L), eq(300), eq(27_500L), eq(NOW));
        verify(eventPublisher).publishEvent(any(PaymentService.PaymentStatusChangedEvent.class));
    }

    @Test
    void mockQrCreditsNetAmountAndBlocksProdProfile() {
        UUID paymentId = UUID.randomUUID();
        UUID tripId = UUID.randomUUID();
        UUID commuterId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();
        String key = UUID.randomUUID().toString();

        when(environment.acceptsProfiles(any(Profiles.class))).thenReturn(true);
        assertThatThrownBy(() -> paymentService.confirmMockQr(paymentId, commuterId, "SUCCESS", key))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        when(environment.acceptsProfiles(any(Profiles.class))).thenReturn(false);
        when(paymentRepo.findIdempotencyForUpdate(eq(commuterId), eq(UUID.fromString(key)), any()))
                .thenReturn(Optional.empty());
        when(paymentRepo.findByIdForUpdate(paymentId)).thenReturn(Optional.of(
                new PaymentJdbcRepository.PaymentRow(
                        paymentId, tripId, PaymentMethod.MOCK_QR, PaymentStatus.PENDING,
                        27_500L, "KGS", "mock", "tulpar://...", NOW.plusSeconds(300), null, 0L, NOW)));
        when(tripQueryPort.findAuthorizationSnapshot(tripId)).thenReturn(Optional.of(
                new TripQueryPort.TripAuthorizationSnapshot(
                        tripId, commuterId, driverId, null, TripStatus.COMPLETED,
                        OrderType.SINGLE, CarClass.COMFORT, PaymentMethod.MOCK_QR, 27_500L, "KGS", 7840, 7800, 900,
                        NOW.minusSeconds(900), NOW)));

        // FAILED skips ledger credit
        var failedRes = paymentService.confirmMockQr(paymentId, commuterId, "FAILED", key);
        assertThat(failedRes.status()).isEqualTo(PaymentStatus.FAILED);
        verify(paymentRepo, never()).insertLedgerEntry(any(), any(), any(), anyLong(), eq(300), any(), any());

        // SUCCESS credits net = 27500 - 825 = 26675
        var okRes = paymentService.confirmMockQr(paymentId, commuterId, "SUCCESS", key);
        assertThat(okRes.status()).isEqualTo(PaymentStatus.PAID);
        verify(paymentRepo).insertLedgerEntry(
                eq(driverId), eq(tripId), eq(LedgerEntryType.QR_TRIP_CREDIT),
                eq(26_675L), eq(300), eq(27_500L), eq(NOW));
    }

    @Test
    void completedB2bTripRecordsOrganizationInvoiceAndDriverCredit() {
        UUID tripId = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();
        UUID commuterId = UUID.randomUUID();
        when(paymentRepo.findByTripIdForUpdate(tripId)).thenReturn(Optional.empty());

        paymentService.onTripCompleted(new TripDomainEvents.TripCompletedEvent(
                tripId, commuterId, driverId, orgId, PaymentMethod.ORGANIZATION_INVOICE, 40_000L, NOW));

        verify(invoicePort).recordTripInvoice(orgId, tripId, 40_000L, NOW);
        verify(paymentRepo).insertLedgerEntry(
                eq(driverId), eq(tripId), eq(LedgerEntryType.B2B_TRIP_CREDIT),
                eq(38_800L), eq(300), eq(40_000L), eq(NOW));
    }
}
