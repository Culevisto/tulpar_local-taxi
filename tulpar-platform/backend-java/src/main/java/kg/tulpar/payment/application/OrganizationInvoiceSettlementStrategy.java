package kg.tulpar.payment.application;

import kg.tulpar.common.domain.Money;
import kg.tulpar.common.domain.enums.LedgerEntryType;
import kg.tulpar.common.domain.enums.PaymentMethod;
import kg.tulpar.common.domain.enums.PaymentStatus;
import kg.tulpar.organization.domain.OrganizationInvoicePort;
import kg.tulpar.payment.domain.CommissionRateProvider;
import kg.tulpar.payment.domain.PaymentModels;
import kg.tulpar.payment.domain.PaymentStatusChangedEvent;
import kg.tulpar.payment.infrastructure.persistence.DriverLedgerJdbcRepository;
import kg.tulpar.payment.infrastructure.persistence.PaymentJdbcRepository;
import kg.tulpar.trip.domain.events.TripDomainEvents;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

@Component
@Order(10)
public class OrganizationInvoiceSettlementStrategy implements TripCompletionSettlementStrategy {

    private final PaymentJdbcRepository paymentRepo;
    private final DriverLedgerJdbcRepository ledgerRepo;
    private final OrganizationInvoicePort invoicePort;
    private final CommissionRateProvider commissionRateProvider;
    private final ApplicationEventPublisher eventPublisher;

    public OrganizationInvoiceSettlementStrategy(
            PaymentJdbcRepository paymentRepo,
            DriverLedgerJdbcRepository ledgerRepo,
            OrganizationInvoicePort invoicePort,
            CommissionRateProvider commissionRateProvider,
            ApplicationEventPublisher eventPublisher
    ) {
        this.paymentRepo = paymentRepo;
        this.ledgerRepo = ledgerRepo;
        this.invoicePort = invoicePort;
        this.commissionRateProvider = commissionRateProvider;
        this.eventPublisher = eventPublisher;
    }

    @Override
    public boolean supports(PaymentMethod method) {
        return method == PaymentMethod.ORGANIZATION_INVOICE;
    }

    @Override
    public void settle(TripDomainEvents.TripCompletedEvent event) {
        paymentRepo.lockTripPaymentScope(event.tripId());
        Optional<PaymentJdbcRepository.PaymentRow> existing = paymentRepo.findByTripIdForUpdate(event.tripId());
        if (existing.isPresent() && existing.get().status() == PaymentStatus.PAID) {
            return;
        }
        UUID paymentId = existing.map(PaymentJdbcRepository.PaymentRow::id).orElseGet(UUID::randomUUID);
        paymentRepo.upsertPayment(new PaymentJdbcRepository.PaymentRow(
                paymentId, event.tripId(), PaymentMethod.ORGANIZATION_INVOICE, PaymentStatus.PAID,
                event.lockedFareMinorUnits(), Money.CURRENCY_KGS, "B2B_INVOICE", null,
                null, event.completedAt(), 0L, event.completedAt()
        ));
        if (event.organizationId() != null) {
            invoicePort.recordTripInvoice(
                    event.organizationId(), event.tripId(), event.lockedFareMinorUnits(), event.completedAt());
        }
        if (event.driverId() != null) {
            int bps = commissionRateProvider.commissionRateBps();
            long commissionMinor = PaymentModels.computeCommissionMinor(event.lockedFareMinorUnits(), bps);
            long driverCredit = event.lockedFareMinorUnits() - commissionMinor;
            ledgerRepo.insertLedgerEntry(
                    event.driverId(), event.tripId(), LedgerEntryType.B2B_TRIP_CREDIT,
                    driverCredit, bps, event.lockedFareMinorUnits(), event.completedAt()
            );
        }
        eventPublisher.publishEvent(new PaymentStatusChangedEvent(
                event.tripId(), paymentId, event.commuterId(), event.driverId(),
                PaymentStatus.PAID, event.completedAt()));
    }
}
