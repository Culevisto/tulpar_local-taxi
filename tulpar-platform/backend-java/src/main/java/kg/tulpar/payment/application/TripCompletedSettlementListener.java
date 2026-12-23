package kg.tulpar.payment.application;

import kg.tulpar.trip.domain.events.TripDomainEvents;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Component
public class TripCompletedSettlementListener {

    private final List<TripCompletionSettlementStrategy> strategies;

    public TripCompletedSettlementListener(List<TripCompletionSettlementStrategy> strategies) {
        this.strategies = strategies;
    }

    @EventListener
    @Transactional
    public void onTripCompleted(TripDomainEvents.TripCompletedEvent event) {
        for (TripCompletionSettlementStrategy strategy : strategies) {
            if (strategy.supports(event.paymentMethod())) {
                strategy.settle(event);
                return;
            }
        }
    }
}
