package kg.tulpar.payment.application;

import kg.tulpar.payment.domain.PaymentModels;
import kg.tulpar.payment.domain.PaymentStatusChangedEvent;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class StompPaymentEventBroadcaster {

    private final SimpMessagingTemplate messagingTemplate;

    public StompPaymentEventBroadcaster(SimpMessagingTemplate messagingTemplate) {
        this.messagingTemplate = messagingTemplate;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void broadcastPaymentChange(PaymentStatusChangedEvent event) {
        PaymentModels.StompPaymentMessage msg = new PaymentModels.StompPaymentMessage(
                "PAYMENT_STATUS_CHANGED",
                event.tripId(),
                event.paymentId(),
                event.paymentStatus(),
                event.timestamp()
        );
        String dest = "/queue/trips/" + event.tripId();
        messagingTemplate.convertAndSendToUser(event.commuterId().toString(), dest, msg);
        if (event.driverId() != null) {
            messagingTemplate.convertAndSendToUser(event.driverId().toString(), dest, msg);
        }
    }
}
