package kg.tulpar.payment.domain;

import java.time.Instant;
import java.util.UUID;

public interface PaymentGateway {

    record QrIntentDescriptor(
            String provider,
            String providerRef,
            String qrPayload,
            Instant expiresAt
    ) {
    }

    QrIntentDescriptor createQrIntent(UUID paymentId, long amountMinorUnits, Instant now);

    boolean evaluateMockOutcome(String outcome);
}
