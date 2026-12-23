package kg.tulpar.pricing.domain;

import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.CongestionLevel;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.TrafficSource;

import java.time.Instant;
import java.util.List;

public interface PricingEngineClientPort {

    record EngineStop(double lat, double lng) {
    }

    record EngineBreakdown(
            long baseFareMinorUnits,
            long distanceFareMinorUnits,
            long timeFareMinorUnits,
            long trafficAdjustmentMinorUnits,
            long multiStopFeeMinorUnits
    ) {
    }

    record EngineEstimate(
            CarClass carClass,
            String currency,
            long totalAmountMinorUnits,
            EngineBreakdown breakdown
    ) {
    }

    record EngineCalculationResult(
            String pricingVersion,
            int distanceMeters,
            int freeFlowDurationSeconds,
            int trafficAdjustedDurationSeconds,
            double congestionRatio,
            CongestionLevel congestionLevel,
            TrafficSource trafficSource,
            String routePolyline,
            List<EngineEstimate> estimates
    ) {
    }

    EngineCalculationResult calculate(
            List<EngineStop> stops,
            List<CarClass> carClasses,
            OrderType orderType,
            Instant timestampUtc
    );
}
