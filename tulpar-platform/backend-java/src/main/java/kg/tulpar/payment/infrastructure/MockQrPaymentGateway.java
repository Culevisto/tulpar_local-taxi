package kg.tulpar.payment.infrastructure;

import kg.tulpar.payment.domain.PaymentGateway;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

@Component
public class MockQrPaymentGateway implements PaymentGateway {

    private static final Duration INTENT_TTL = Duration.ofMinutes(15);

    @Override
    public QrIntentDescriptor createQrIntent(UUID paymentId, long amountMinorUnits, Instant now) {
        String payload = "tulpar://mock-pay?paymentId=" + paymentId + "&amount=" + amountMinorUnits;
        return new QrIntentDescriptor("MOCK_QR", "mock-" + paymentId, payload, now.plus(INTENT_TTL));
    }

    @Override
    public boolean evaluateMockOutcome(String outcome) {
        return "SUCCESS".equalsIgnoreCase(outcome);
    }
}
