package kg.tulpar.pricing.domain;

import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.CongestionLevel;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.StopType;
import kg.tulpar.common.domain.enums.TrafficSource;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PricingQuotePort {

    record QuoteStopSnapshot(
            int sequence,
            StopType type,
            double lat,
            double lng,
            String address,
            UUID entryPointId,
            String barrierCodeSnapshot
    ) {
    }

    record LockedQuoteSnapshot(
            UUID id,
            UUID commuterId,
            UUID organizationId,
            OrderType orderType,
            CarClass carClass,
            boolean womenOnly,
            String pricingVersion,
            TrafficSource trafficSource,
            CongestionLevel congestionLevel,
            double congestionRatio,
            int distanceMeters,
            int freeFlowDurationSeconds,
            int trafficDurationSeconds,
            String routePolyline,
            long totalAmountMinorUnits,
            String currency,
            List<QuoteStopSnapshot> stops,
            Instant expiresAt,
            Instant consumedAt
    ) {
    }

    LockedQuoteSnapshot lockAndConsumeQuote(UUID quoteId, UUID commuterId, Instant now);

    Optional<PricingEngineClientPort.EngineBreakdown> findBreakdownByQuoteId(UUID quoteId);
}
