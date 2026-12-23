package kg.tulpar.payment.domain;

import kg.tulpar.common.domain.enums.PaymentStatus;

import java.time.Instant;
import java.util.UUID;

public record PaymentStatusChangedEvent(
        UUID tripId,
        UUID paymentId,
        UUID commuterId,
        UUID driverId,
        PaymentStatus paymentStatus,
        Instant timestamp
) {
}
