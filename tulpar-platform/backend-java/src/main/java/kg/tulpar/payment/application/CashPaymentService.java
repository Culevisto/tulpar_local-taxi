package kg.tulpar.payment.application;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.LedgerEntryType;
import kg.tulpar.common.domain.enums.PaymentMethod;
import kg.tulpar.common.domain.enums.PaymentStatus;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.common.infrastructure.persistence.IdempotencyJdbcStore;
import kg.tulpar.payment.domain.CommissionRateProvider;
import kg.tulpar.payment.domain.PaymentModels;
import kg.tulpar.payment.domain.PaymentStatusChangedEvent;
import kg.tulpar.payment.infrastructure.persistence.DriverLedgerJdbcRepository;
import kg.tulpar.payment.infrastructure.persistence.PaymentJdbcRepository;
import kg.tulpar.trip.domain.TripQueryPort;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
public class CashPaymentService {

    private final PaymentJdbcRepository paymentRepo;
    private final DriverLedgerJdbcRepository ledgerRepo;
    private final IdempotencyJdbcStore idempotencyStore;
    private final TripQueryPort tripQueryPort;
    private final CommissionRateProvider commissionRateProvider;
    private final ApplicationEventPublisher eventPublisher;
    private final TimeProvider timeProvider;

    public CashPaymentService(
            PaymentJdbcRepository paymentRepo,
            DriverLedgerJdbcRepository ledgerRepo,
            IdempotencyJdbcStore idempotencyStore,
            TripQueryPort tripQueryPort,
            CommissionRateProvider commissionRateProvider,
            ApplicationEventPublisher eventPublisher,
            TimeProvider timeProvider
    ) {
        this.paymentRepo = paymentRepo;
        this.ledgerRepo = ledgerRepo;
        this.idempotencyStore = idempotencyStore;
        this.tripQueryPort = tripQueryPort;
        this.commissionRateProvider = commissionRateProvider;
        this.eventPublisher = eventPublisher;
        this.timeProvider = timeProvider;
    }

    @Transactional
    public PaymentModels.CashConfirmResponse confirmCash(UUID tripId, UUID driverId, String rawIdempotencyKey) {
        UUID key = IdempotencyJdbcStore.parseKey(rawIdempotencyKey);
        String hash = IdempotencyJdbcStore.sha256Hex("CONFIRM_CASH:" + tripId);

        Optional<IdempotencyJdbcStore.StoredRecord> cached =
                idempotencyStore.findExistingForUpdate(driverId, key, hash);
        if (cached.isPresent()) {
            return idempotencyStore.deserialize(cached.get().responseBodyJson(), PaymentModels.CashConfirmResponse.class);
        }

        // Advisory lock guarantees concurrent confirms with different Idempotency-Keys cannot double-debit.
        paymentRepo.lockTripPaymentScope(tripId);

        TripQueryPort.TripAuthorizationSnapshot trip = tripQueryPort.findAuthorizationSnapshot(tripId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Trip not found."));
        if (!driverId.equals(trip.driverId())) {
            throw new TulparException(ErrorCode.FORBIDDEN, "Only the assigned driver can confirm cash payment.");
        }
        if (trip.paymentMethod() != PaymentMethod.CASH) {
            throw new TulparException(ErrorCode.VALIDATION_ERROR, "Trip paymentMethod is not CASH.");
        }
        if (trip.status() != TripStatus.IN_PROGRESS && trip.status() != TripStatus.COMPLETED) {
            throw new TulparException(
                    ErrorCode.INVALID_TRIP_TRANSITION,
                    "Cash payment can only be confirmed when trip is IN_PROGRESS or COMPLETED."
            );
        }

        Optional<PaymentJdbcRepository.PaymentRow> existing = paymentRepo.findByTripIdForUpdate(tripId);
        if (existing.isPresent() && existing.get().status() == PaymentStatus.PAID) {
            throw new TulparException(ErrorCode.INVALID_TRIP_TRANSITION, "Cash payment already confirmed.");
        }

        Instant now = timeProvider.now();
        UUID paymentId = existing.map(PaymentJdbcRepository.PaymentRow::id).orElseGet(UUID::randomUUID);
        paymentRepo.upsertPayment(new PaymentJdbcRepository.PaymentRow(
                paymentId, tripId, PaymentMethod.CASH, PaymentStatus.PAID,
                trip.lockedFareMinorUnits(), trip.currency(), "CASH", null, null, now, 0L, now
        ));

        int bps = commissionRateProvider.commissionRateBps();
        long commissionMinor = PaymentModels.computeCommissionMinor(trip.lockedFareMinorUnits(), bps);
        ledgerRepo.insertLedgerEntry(
                driverId,
                tripId,
                LedgerEntryType.CASH_COMMISSION_DEBIT,
                -commissionMinor,
                bps,
                trip.lockedFareMinorUnits(),
                now
        );

        eventPublisher.publishEvent(new PaymentStatusChangedEvent(
                tripId, paymentId, trip.commuterId(), driverId, PaymentStatus.PAID, now));

        PaymentModels.CashConfirmResponse response =
                new PaymentModels.CashConfirmResponse(paymentId, PaymentStatus.PAID, commissionMinor, now);
        idempotencyStore.save(driverId, key, hash, 200, response);
        return response;
    }
}
