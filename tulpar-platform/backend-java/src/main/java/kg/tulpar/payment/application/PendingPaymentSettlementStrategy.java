package kg.tulpar.payment.application;

import kg.tulpar.common.domain.enums.PaymentMethod;
import kg.tulpar.payment.infrastructure.persistence.PaymentJdbcRepository;
import kg.tulpar.trip.domain.events.TripDomainEvents;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

@Component
@Order(100)
public class PendingPaymentSettlementStrategy implements TripCompletionSettlementStrategy {

    private final PaymentJdbcRepository paymentRepo;

    public PendingPaymentSettlementStrategy(PaymentJdbcRepository paymentRepo) {
        this.paymentRepo = paymentRepo;
    }

    @Override
    public boolean supports(PaymentMethod method) {
        return method != PaymentMethod.ORGANIZATION_INVOICE;
    }

    @Override
    public void settle(TripDomainEvents.TripCompletedEvent event) {
        paymentRepo.insertPendingPaymentIfAbsent(
                event.tripId(), event.paymentMethod(), event.lockedFareMinorUnits(), event.completedAt());
    }
}
