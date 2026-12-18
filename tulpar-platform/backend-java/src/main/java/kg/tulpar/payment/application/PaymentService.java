package kg.tulpar.payment.application;

import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.api.PageInfo;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.Money;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.LedgerEntryType;
import kg.tulpar.common.domain.enums.PaymentMethod;
import kg.tulpar.common.domain.enums.PaymentStatus;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.driver.domain.DriverFinanceLookupPort;
import kg.tulpar.organization.domain.OrganizationInvoicePort;
import kg.tulpar.payment.domain.CommissionRateProvider;
import kg.tulpar.payment.domain.PaymentGateway;
import kg.tulpar.payment.infrastructure.persistence.PaymentJdbcRepository;
import kg.tulpar.trip.domain.TripDefaultPortsConfig;
import kg.tulpar.trip.domain.TripQueryPort;
import kg.tulpar.trip.domain.events.TripDomainEvents;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Primary;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@Primary
public class PaymentService implements DriverFinanceLookupPort, TripDefaultPortsConfig.TripPaymentSnapshotPort {

    private static final ZoneId BISHKEK_ZONE = ZoneId.of("Asia/Bishkek");

    public record QrIntentResponse(
            UUID paymentId,
            String provider,
            PaymentStatus status,
            long amountMinorUnits,
            String currency,
            String qrPayload,
            Instant expiresAt
    ) {
    }

    public record MockConfirmResponse(
            UUID paymentId,
            PaymentStatus status,
            Instant paidAt
    ) {
    }

    public record CashConfirmResponse(
            UUID paymentId,
            PaymentStatus status,
            long commissionDebitedMinorUnits,
            Instant paidAt
    ) {
    }

    public record LedgerSummaryView(
            long currentBalanceMinorUnits,
            long todayEarningsMinorUnits,
            long todayCommissionMinorUnits,
            int todayCompletedTrips,
            String currency
    ) {
    }

    public record LedgerItemView(
            UUID id,
            UUID tripId,
            LedgerEntryType type,
            long amountMinorUnits,
            double commissionRatePercent,
            Long tripFareMinorUnits,
            Instant createdAt
    ) {
    }

    public record DriverLedgerResponse(
            LedgerSummaryView summary,
            List<LedgerItemView> items,
            PageInfo pageInfo
    ) {
    }

    public record PaymentStatusChangedEvent(
            UUID tripId,
            UUID paymentId,
            UUID commuterId,
            UUID driverId,
            PaymentStatus paymentStatus,
            Instant timestamp
    ) {
    }

    public record StompPaymentMessage(
            String eventType,
            UUID tripId,
            UUID paymentId,
            PaymentStatus paymentStatus,
            Instant timestamp
    ) {
    }

    private final PaymentJdbcRepository paymentRepo;
    private final TripQueryPort tripQueryPort;
    private final OrganizationInvoicePort invoicePort;
    private final PaymentGateway paymentGateway;
    private final CommissionRateProvider commissionRateProvider;
    private final ApplicationEventPublisher eventPublisher;
    private final SimpMessagingTemplate messagingTemplate;
    private final Environment environment;
    private final TimeProvider timeProvider;

    public PaymentService(
            PaymentJdbcRepository paymentRepo,
            TripQueryPort tripQueryPort,
            OrganizationInvoicePort invoicePort,
            PaymentGateway paymentGateway,
            CommissionRateProvider commissionRateProvider,
            ApplicationEventPublisher eventPublisher,
            SimpMessagingTemplate messagingTemplate,
            Environment environment,
            TimeProvider timeProvider
    ) {
        this.paymentRepo = paymentRepo;
        this.tripQueryPort = tripQueryPort;
        this.invoicePort = invoicePort;
        this.paymentGateway = paymentGateway;
        this.commissionRateProvider = commissionRateProvider;
        this.eventPublisher = eventPublisher;
        this.messagingTemplate = messagingTemplate;
        this.environment = environment;
        this.timeProvider = timeProvider;
    }

    @Transactional
    public QrIntentResponse createQrIntent(UUID tripId, UUID commuterId, String rawIdempotencyKey) {
        UUID key = PaymentJdbcRepository.parseIdempotencyKey(rawIdempotencyKey);
        String hash = PaymentJdbcRepository.sha256Hex("QR_INTENT:" + tripId);

        Optional<PaymentJdbcRepository.CachedIdempotency> cached =
                paymentRepo.findIdempotencyForUpdate(commuterId, key, hash);
        if (cached.isPresent()) {
            return paymentRepo.deserialize(cached.get().responseBodyJson(), QrIntentResponse.class);
        }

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

        QrIntentResponse response = new QrIntentResponse(
                paymentId, intent.provider(), PaymentStatus.PENDING,
                trip.lockedFareMinorUnits(), trip.currency(), intent.qrPayload(), intent.expiresAt()
        );
        paymentRepo.saveIdempotency(commuterId, key, hash, response);
        return response;
    }

    @Transactional
    public MockConfirmResponse confirmMockQr(
            UUID paymentId, UUID commuterId, String outcome, String rawIdempotencyKey
    ) {
        if (environment.acceptsProfiles(Profiles.of("prod"))) {
            throw new TulparException(ErrorCode.FORBIDDEN, "Mock QR confirmation is disabled in production.");
        }

        UUID key = PaymentJdbcRepository.parseIdempotencyKey(rawIdempotencyKey);
        String cleanOutcome = outcome != null ? outcome.trim().toUpperCase() : "SUCCESS";
        String hash = PaymentJdbcRepository.sha256Hex("MOCK_CONFIRM:" + paymentId + ":" + cleanOutcome);

        Optional<PaymentJdbcRepository.CachedIdempotency> cached =
                paymentRepo.findIdempotencyForUpdate(commuterId, key, hash);
        if (cached.isPresent()) {
            return paymentRepo.deserialize(cached.get().responseBodyJson(), MockConfirmResponse.class);
        }

        PaymentJdbcRepository.PaymentRow payment = paymentRepo.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Payment not found."));
        TripQueryPort.TripAuthorizationSnapshot trip = requireTrip(payment.tripId());

        if (!commuterId.equals(trip.commuterId())) {
            throw new TulparException(ErrorCode.FORBIDDEN, "Only the trip commuter can confirm this payment.");
        }
        if (payment.status() == PaymentStatus.PAID) {
            throw new TulparException(ErrorCode.INVALID_TRIP_TRANSITION, "Payment is already PAID.");
        }

        Instant now = timeProvider.now();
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
            long commissionMinor = computeCommissionMinor(trip.lockedFareMinorUnits(), bps);
            long driverCreditMinor = trip.lockedFareMinorUnits() - commissionMinor;
            paymentRepo.insertLedgerEntry(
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

        MockConfirmResponse response = new MockConfirmResponse(payment.id(), targetStatus, paidAt);
        paymentRepo.saveIdempotency(commuterId, key, hash, response);
        return response;
    }

    @Transactional
    public CashConfirmResponse confirmCash(UUID tripId, UUID driverId, String rawIdempotencyKey) {
        UUID key = PaymentJdbcRepository.parseIdempotencyKey(rawIdempotencyKey);
        String hash = PaymentJdbcRepository.sha256Hex("CONFIRM_CASH:" + tripId);

        Optional<PaymentJdbcRepository.CachedIdempotency> cached =
                paymentRepo.findIdempotencyForUpdate(driverId, key, hash);
        if (cached.isPresent()) {
            return paymentRepo.deserialize(cached.get().responseBodyJson(), CashConfirmResponse.class);
        }

        TripQueryPort.TripAuthorizationSnapshot trip = requireTrip(tripId);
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
        long commissionMinor = computeCommissionMinor(trip.lockedFareMinorUnits(), bps);
        paymentRepo.insertLedgerEntry(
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

        CashConfirmResponse response = new CashConfirmResponse(paymentId, PaymentStatus.PAID, commissionMinor, now);
        paymentRepo.saveIdempotency(driverId, key, hash, response);
        return response;
    }

    @EventListener
    @Transactional
    public void onTripCompleted(TripDomainEvents.TripCompletedEvent event) {
        if (event.paymentMethod() == PaymentMethod.ORGANIZATION_INVOICE) {
            Optional<PaymentJdbcRepository.PaymentRow> existing = paymentRepo.findByTripIdForUpdate(event.tripId());
            if (existing.isPresent() && existing.get().status() == PaymentStatus.PAID) {
                return;
            }
            UUID paymentId = existing.map(PaymentJdbcRepository.PaymentRow::id).orElseGet(UUID::randomUUID);
            paymentRepo.upsertPayment(new PaymentJdbcRepository.PaymentRow(
                    paymentId, event.tripId(), PaymentMethod.ORGANIZATION_INVOICE, PaymentStatus.PAID,
                    event.lockedFareMinorUnits(), Money.CURRENCY_KGS, "B2B_INVOICE", null,
                    null, event.completedAt(), 0L, event.completedAt()
            ));
            if (event.organizationId() != null) {
                invoicePort.recordTripInvoice(
                        event.organizationId(), event.tripId(), event.lockedFareMinorUnits(), event.completedAt());
            }
            if (event.driverId() != null) {
                int bps = commissionRateProvider.commissionRateBps();
                long commissionMinor = computeCommissionMinor(event.lockedFareMinorUnits(), bps);
                long driverCredit = event.lockedFareMinorUnits() - commissionMinor;
                paymentRepo.insertLedgerEntry(
                        event.driverId(), event.tripId(), LedgerEntryType.B2B_TRIP_CREDIT,
                        driverCredit, bps, event.lockedFareMinorUnits(), event.completedAt()
                );
            }
            eventPublisher.publishEvent(new PaymentStatusChangedEvent(
                    event.tripId(), paymentId, event.commuterId(), event.driverId(),
                    PaymentStatus.PAID, event.completedAt()));
        } else {
            paymentRepo.insertPendingPaymentIfAbsent(
                    event.tripId(), event.paymentMethod(), event.lockedFareMinorUnits(), event.completedAt());
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void broadcastPaymentChange(PaymentStatusChangedEvent event) {
        StompPaymentMessage msg = new StompPaymentMessage(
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

    @Transactional(readOnly = true)
    public DriverLedgerResponse getDriverLedger(
            UUID driverId, String cursor, Integer limit, Instant from, Instant to
    ) {
        Instant todayStart = LocalDate.now(BISHKEK_ZONE).atStartOfDay(BISHKEK_ZONE).toInstant();
        PaymentJdbcRepository.LedgerSummaryRow summaryRow = paymentRepo.summarizeTodayDriverLedger(driverId, todayStart);
        CursorPage<PaymentJdbcRepository.LedgerRow> page = paymentRepo.listDriverLedger(driverId, from, to, cursor, limit);

        LedgerSummaryView summary = new LedgerSummaryView(
                summaryRow.currentBalanceMinorUnits(),
                summaryRow.todayEarningsMinorUnits(),
                summaryRow.todayCommissionMinorUnits(),
                summaryRow.todayCompletedTrips(),
                Money.CURRENCY_KGS
        );
        List<LedgerItemView> items = page.items().stream()
                .map(r -> new LedgerItemView(
                        r.id(), r.tripId(), r.entryType(), r.amountMinorUnits(),
                        r.commissionRatePercent(), r.tripFareMinorUnits(), r.createdAt()))
                .toList();
        return new DriverLedgerResponse(summary, items, page.pageInfo());
    }

    @Override
    @Transactional(readOnly = true)
    public long currentBalanceMinorUnits(UUID driverId) {
        return paymentRepo.sumDriverBalance(driverId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<LedgerEntryPreview> recentLedgerEntries(UUID driverId, int limit) {
        return paymentRepo.recentLedgerPreviews(driverId, limit);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<TripDefaultPortsConfig.PaymentSummary> findByTripId(UUID tripId) {
        return paymentRepo.findByTripId(tripId)
                .map(p -> new TripDefaultPortsConfig.PaymentSummary(p.id(), p.status()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<TripDefaultPortsConfig.PaymentAdminSnapshot> findDetailByTripId(UUID tripId) {
        return paymentRepo.findByTripId(tripId)
                .map(p -> new TripDefaultPortsConfig.PaymentAdminSnapshot(
                        p.id(), p.method(), p.status(), p.amountMinorUnits(), p.currency(),
                        p.providerRef(), p.paidAt()));
    }

    static long computeCommissionMinor(long tripFareMinorUnits, int commissionRateBps) {
        return Money.kgs(tripFareMinorUnits).percentageBps(commissionRateBps).minorUnits();
    }

    private TripQueryPort.TripAuthorizationSnapshot requireTrip(UUID tripId) {
        return tripQueryPort.findAuthorizationSnapshot(tripId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Trip not found."));
    }
}
