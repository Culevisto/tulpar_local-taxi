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
import kg.tulpar.payment.domain.PaymentGateway;
import kg.tulpar.payment.domain.PaymentModels;
import kg.tulpar.payment.domain.PaymentStatusChangedEvent;
import kg.tulpar.payment.infrastructure.persistence.DriverLedgerJdbcRepository;
import kg.tulpar.payment.infrastructure.persistence.PaymentJdbcRepository;
import kg.tulpar.trip.domain.TripQueryPort;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
public class QrPaymentService {

    private final PaymentJdbcRepository paymentRepo;
    private final DriverLedgerJdbcRepository ledgerRepo;
    private final IdempotencyJdbcStore idempotencyStore;
    private final TripQueryPort tripQueryPort;
    private final PaymentGateway paymentGateway;
    private final CommissionRateProvider commissionRateProvider;
    private final ApplicationEventPublisher eventPublisher;
    private final Environment environment;
    private final TimeProvider timeProvider;

    public QrPaymentService(
            PaymentJdbcRepository paymentRepo,
            DriverLedgerJdbcRepository ledgerRepo,
            IdempotencyJdbcStore idempotencyStore,
            TripQueryPort tripQueryPort,
            PaymentGateway paymentGateway,
            CommissionRateProvider commissionRateProvider,
            ApplicationEventPublisher eventPublisher,
            Environment environment,
            TimeProvider timeProvider
    ) {
        this.paymentRepo = paymentRepo;
        this.ledgerRepo = ledgerRepo;
        this.idempotencyStore = idempotencyStore;
        this.tripQueryPort = tripQueryPort;
        this.paymentGateway = paymentGateway;
        this.commissionRateProvider = commissionRateProvider;
        this.eventPublisher = eventPublisher;
        this.environment = environment;
        this.timeProvider = timeProvider;
    }

    @Transactional
    public PaymentModels.QrIntentResponse createQrIntent(UUID tripId, UUID commuterId, String rawIdempotencyKey) {
        UUID key = IdempotencyJdbcStore.parseKey(rawIdempotencyKey);
        String hash = IdempotencyJdbcStore.sha256Hex("QR_INTENT:" + tripId);

        Optional<IdempotencyJdbcStore.StoredRecord> cached =
                idempotencyStore.findExistingForUpdate(commuterId, key, hash);
        if (cached.isPresent()) {
            return idempotencyStore.deserialize(cached.get().responseBodyJson(), PaymentModels.QrIntentResponse.class);
        }

        paymentRepo.lockTripPaymentScope(tripId);
        TripQueryPort.TripAuthorizationSnapshot trip = requireTrip(tripId);
        if (!commuterId.equals(trip.commuterId())) {
            throw new TulparException(ErrorCode.FORBIDDEN, "Only the trip commuter can initiate QR payment.");
        }
        if (trip.paymentMethod() != PaymentMethod.MOCK_QR) {
            throw new TulparException(ErrorCode.VALIDATION_ERROR, "Trip paymentMethod is not MOCK_QR.");
        }
        if (trip.status() != TripStatus.IN_PROGRESS && trip.status() != TripStatus.COMPLETED) {
            throw new TulparException(
                    ErrorCode.INVALID_TRIP_TRANSITION,
                    "QR payment intent requires trip to be IN_PROGRESS or COMPLETED."
            );
        }

        Instant now = timeProvider.now();
        Optional<PaymentJdbcRepository.PaymentRow> existingOpt = paymentRepo.findByTripIdForUpdate(tripId);
        if (existingOpt.isPresent() && existingOpt.get().status() == PaymentStatus.PAID) {
            throw new TulparException(ErrorCode.INVALID_TRIP_TRANSITION, "Trip payment is already PAID.");
        }

        UUID paymentId = existingOpt.map(PaymentJdbcRepository.PaymentRow::id).orElseGet(UUID::randomUUID);
        PaymentGateway.QrIntentDescriptor intent =
                paymentGateway.createQrIntent(paymentId, trip.lockedFareMinorUnits(), now);

        paymentRepo.upsertPayment(new PaymentJdbcRepository.PaymentRow(
                paymentId, tripId, PaymentMethod.MOCK_QR, PaymentStatus.PENDING,
                trip.lockedFareMinorUnits(), trip.currency(), intent.providerRef(), intent.qrPayload(),
                intent.expiresAt(), null, 0L, now
        ));

        PaymentModels.QrIntentResponse response = new PaymentModels.QrIntentResponse(
                paymentId, intent.provider(), PaymentStatus.PENDING,
                trip.lockedFareMinorUnits(), trip.currency(), intent.qrPayload(), intent.expiresAt()
        );
        idempotencyStore.save(commuterId, key, hash, 200, response);
        return response;
    }

    @Transactional
    public PaymentModels.MockConfirmResponse confirmMockQr(
            UUID paymentId, UUID commuterId, String outcome, String rawIdempotencyKey
    ) {
        if (environment.acceptsProfiles(Profiles.of("prod"))) {
            throw new TulparException(ErrorCode.FORBIDDEN, "Mock QR confirmation is disabled in production.");
        }

        UUID key = IdempotencyJdbcStore.parseKey(rawIdempotencyKey);
        String cleanOutcome = outcome != null ? outcome.trim().toUpperCase() : "SUCCESS";
        String hash = IdempotencyJdbcStore.sha256Hex("MOCK_CONFIRM:" + paymentId + ":" + cleanOutcome);

        Optional<IdempotencyJdbcStore.StoredRecord> cached =
                idempotencyStore.findExistingForUpdate(commuterId, key, hash);
        if (cached.isPresent()) {
            return idempotencyStore.deserialize(
                    cached.get().responseBodyJson(), PaymentModels.MockConfirmResponse.class);
        }

        PaymentJdbcRepository.PaymentRow payment = paymentRepo.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Payment not found."));
        if (payment.method() != PaymentMethod.MOCK_QR) {
            throw new TulparException(ErrorCode.VALIDATION_ERROR, "Payment method is not MOCK_QR.");
        }

        TripQueryPort.TripAuthorizationSnapshot trip = requireTrip(payment.tripId());
        if (!commuterId.equals(trip.commuterId())) {
            throw new TulparException(ErrorCode.FORBIDDEN, "Only the trip commuter can confirm this payment.");
        }
        if (trip.status() != TripStatus.IN_PROGRESS && trip.status() != TripStatus.COMPLETED) {
            throw new TulparException(
                    ErrorCode.INVALID_TRIP_TRANSITION,
                    "QR payment confirmation requires trip to be IN_PROGRESS or COMPLETED."
            );
        }
        if (payment.status() == PaymentStatus.PAID) {
            throw new TulparException(ErrorCode.INVALID_TRIP_TRANSITION, "Payment is already PAID.");
        }

        Instant now = timeProvider.now();
        if (payment.expiresAt() != null && !payment.expiresAt().isAfter(now)) {
            throw new TulparException(ErrorCode.INVALID_TRIP_TRANSITION, "QR payment intent has expired.");
        }

        boolean success = paymentGateway.evaluateMockOutcome(cleanOutcome);
        PaymentStatus targetStatus = success ? PaymentStatus.PAID : PaymentStatus.FAILED;
        Instant paidAt = success ? now : null;

        paymentRepo.upsertPayment(new PaymentJdbcRepository.PaymentRow(
                payment.id(), payment.tripId(), payment.method(), targetStatus,
                payment.amountMinorUnits(), payment.currency(), payment.providerRef(), payment.qrPayload(),
                payment.expiresAt(), paidAt, payment.version(), payment.createdAt()
        ));

        if (success && trip.driverId() != null) {
            int bps = commissionRateProvider.commissionRateBps();
            long commissionMinor = PaymentModels.computeCommissionMinor(trip.lockedFareMinorUnits(), bps);
            long driverCreditMinor = trip.lockedFareMinorUnits() - commissionMinor;
            ledgerRepo.insertLedgerEntry(
                    trip.driverId(),
                    trip.tripId(),
                    LedgerEntryType.QR_TRIP_CREDIT,
                    driverCreditMinor,
                    bps,
                    trip.lockedFareMinorUnits(),
                    now
            );
        }

        eventPublisher.publishEvent(new PaymentStatusChangedEvent(
                trip.tripId(), payment.id(), trip.commuterId(), trip.driverId(), targetStatus, now));

        PaymentModels.MockConfirmResponse response =
                new PaymentModels.MockConfirmResponse(payment.id(), targetStatus, paidAt);
        idempotencyStore.save(commuterId, key, hash, 200, response);
        return response;
    }

    private TripQueryPort.TripAuthorizationSnapshot requireTrip(UUID tripId) {
        return tripQueryPort.findAuthorizationSnapshot(tripId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Trip not found."));
    }
}
