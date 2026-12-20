package kg.tulpar.payment.application;

import kg.tulpar.common.domain.enums.PaymentMethod;
import kg.tulpar.trip.domain.events.TripDomainEvents;

public interface TripCompletionSettlementStrategy {

    boolean supports(PaymentMethod method);

    void settle(TripDomainEvents.TripCompletedEvent event);
}
