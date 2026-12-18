package kg.tulpar.driver.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface DriverFinanceLookupPort {

    record LedgerEntryPreview(
            UUID id,
            UUID tripId,
            String type,
            long amountMinorUnits,
            double commissionRatePercent,
            Long tripFareMinorUnits,
            Instant createdAt
    ) {
    }

    long currentBalanceMinorUnits(UUID driverId);

    List<LedgerEntryPreview> recentLedgerEntries(UUID driverId, int limit);
}
