package kg.tulpar.payment.application;

import kg.tulpar.driver.domain.DriverFinanceLookupPort;
import kg.tulpar.payment.infrastructure.persistence.DriverLedgerJdbcRepository;
import kg.tulpar.payment.infrastructure.persistence.PaymentJdbcRepository;
import kg.tulpar.trip.domain.TripPaymentSnapshotPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Pure read-only payment and driver-ledger snapshot service.
 */
@Service
public class PaymentSnapshotQueryService implements
        DriverFinanceLookupPort,
        TripPaymentSnapshotPort {

    private final PaymentJdbcRepository paymentRepo;
    private final DriverLedgerJdbcRepository ledgerRepo;

    public PaymentSnapshotQueryService(
            PaymentJdbcRepository paymentRepo,
            DriverLedgerJdbcRepository ledgerRepo
    ) {
        this.paymentRepo = paymentRepo;
        this.ledgerRepo = ledgerRepo;
    }

    @Override
    @Transactional(readOnly = true)
    public long currentBalanceMinorUnits(UUID driverId) {
        return ledgerRepo.sumDriverBalance(driverId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<LedgerEntryPreview> recentLedgerEntries(UUID driverId, int limit) {
        return ledgerRepo.recentLedgerPreviews(driverId, limit);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<TripPaymentSnapshotPort.PaymentSummary> findByTripId(UUID tripId) {
        return paymentRepo.findByTripId(tripId)
                .map(p -> new TripPaymentSnapshotPort.PaymentSummary(p.id(), p.status()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<TripPaymentSnapshotPort.PaymentAdminSnapshot> findDetailByTripId(UUID tripId) {
        return paymentRepo.findByTripId(tripId)
                .map(p -> new TripPaymentSnapshotPort.PaymentAdminSnapshot(
                        p.id(), p.method(), p.status(), p.amountMinorUnits(), p.currency(),
                        p.providerRef(), p.paidAt()));
    }
}
