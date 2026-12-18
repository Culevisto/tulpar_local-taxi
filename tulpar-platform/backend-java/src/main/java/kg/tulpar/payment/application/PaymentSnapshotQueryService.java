package kg.tulpar.payment.application;

import kg.tulpar.driver.domain.DriverFinanceLookupPort;
import kg.tulpar.payment.infrastructure.persistence.PaymentJdbcRepository;
import kg.tulpar.trip.domain.TripDefaultPortsConfig;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Pure read-only payment and driver-ledger snapshot service backed only by PaymentJdbcRepository.
 */
@Service
@Primary
public class PaymentSnapshotQueryService implements
        DriverFinanceLookupPort,
        TripDefaultPortsConfig.TripPaymentSnapshotPort {

    private final PaymentJdbcRepository paymentRepo;

    public PaymentSnapshotQueryService(PaymentJdbcRepository paymentRepo) {
        this.paymentRepo = paymentRepo;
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
}
