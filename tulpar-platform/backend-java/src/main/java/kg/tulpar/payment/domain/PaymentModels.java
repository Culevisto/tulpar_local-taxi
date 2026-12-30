package kg.tulpar.payment.domain;

import kg.tulpar.common.api.PageInfo;
import kg.tulpar.common.domain.Money;
import kg.tulpar.common.domain.enums.LedgerEntryType;
import kg.tulpar.common.domain.enums.PaymentStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class PaymentModels {

    private PaymentModels() {
    }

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
            long todayGrossFareMinorUnits,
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

    public record StompPaymentMessage(
            String eventType,
            UUID tripId,
            UUID paymentId,
            PaymentStatus paymentStatus,
            Instant timestamp
    ) {
    }

    public static long computeCommissionMinor(long tripFareMinorUnits, int commissionRateBps) {
        return Money.kgs(tripFareMinorUnits).percentageBps(commissionRateBps).minorUnits();
    }
}
