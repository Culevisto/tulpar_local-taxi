package kg.tulpar.payment.application;

import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.Money;
import kg.tulpar.payment.domain.PaymentModels;
import kg.tulpar.payment.infrastructure.persistence.DriverLedgerJdbcRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

@Service
public class DriverLedgerQueryService {

    private static final ZoneId BISHKEK_ZONE = ZoneId.of("Asia/Bishkek");

    private final DriverLedgerJdbcRepository ledgerRepo;

    public DriverLedgerQueryService(DriverLedgerJdbcRepository ledgerRepo) {
        this.ledgerRepo = ledgerRepo;
    }

    @Transactional(readOnly = true)
    public PaymentModels.DriverLedgerResponse getDriverLedger(
            UUID driverId, String cursor, Integer limit, Instant from, Instant to
    ) {
        Instant todayStart = LocalDate.now(BISHKEK_ZONE).atStartOfDay(BISHKEK_ZONE).toInstant();
        DriverLedgerJdbcRepository.LedgerSummaryRow summaryRow =
                ledgerRepo.summarizeTodayDriverLedger(driverId, todayStart);
        CursorPage<DriverLedgerJdbcRepository.LedgerRow> page =
                ledgerRepo.listDriverLedger(driverId, from, to, cursor, limit);

        PaymentModels.LedgerSummaryView summary = new PaymentModels.LedgerSummaryView(
                summaryRow.currentBalanceMinorUnits(),
                summaryRow.todayEarningsMinorUnits(),
                summaryRow.todayGrossFareMinorUnits(),
                summaryRow.todayCommissionMinorUnits(),
                summaryRow.todayCompletedTrips(),
                Money.CURRENCY_KGS
        );
        List<PaymentModels.LedgerItemView> items = page.items().stream()
                .map(r -> new PaymentModels.LedgerItemView(
                        r.id(), r.tripId(), r.entryType(), r.amountMinorUnits(),
                        r.commissionRatePercent(), r.tripFareMinorUnits(), r.createdAt()))
                .toList();
        return new PaymentModels.DriverLedgerResponse(summary, items, page.pageInfo());
    }
}
