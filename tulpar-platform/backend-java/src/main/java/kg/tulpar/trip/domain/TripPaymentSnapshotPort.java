package kg.tulpar.trip.domain;

import kg.tulpar.common.domain.enums.PaymentMethod;
import kg.tulpar.common.domain.enums.PaymentStatus;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface TripPaymentSnapshotPort {

    record PaymentSummary(UUID paymentId, PaymentStatus status) {
    }

    record PaymentAdminSnapshot(
            UUID paymentId,
            PaymentMethod method,
            PaymentStatus status,
            long amountMinorUnits,
            String currency,
            String providerRef,
            Instant paidAt
    ) {
    }

    Optional<PaymentSummary> findByTripId(UUID tripId);

    Optional<PaymentAdminSnapshot> findDetailByTripId(UUID tripId);
}
