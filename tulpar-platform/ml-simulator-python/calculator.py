"""Deterministic integer minor-unit pricing calculator for Bishkek."""

from __future__ import annotations

from dataclasses import dataclass
from datetime import UTC, datetime

from pricing_models import (
    CarClass,
    CarClassEstimate,
    FareBreakdown,
    OrderType,
    PricingCalculateRequest,
    PricingCalculateResponse,
)
from routing import Router
from traffic import TrafficService


@dataclass(frozen=True)
class ClassTariff:
    base_minor: int
    per_km_minor: int
    per_min_minor: int
    traffic_delay_per_min_minor: int


TARIFFS: dict[CarClass, ClassTariff] = {
    CarClass.ECONOMY: ClassTariff(
        base_minor=7000,
        per_km_minor=1200,
        per_min_minor=220,
        traffic_delay_per_min_minor=265,
    ),
    CarClass.COMFORT: ClassTariff(
        base_minor=9500,
        per_km_minor=1467,
        per_min_minor=285,
        traffic_delay_per_min_minor=335,
    ),
    CarClass.BUSINESS: ClassTariff(
        base_minor=14000,
        per_km_minor=2100,
        per_min_minor=420,
        traffic_delay_per_min_minor=480,
    ),
    CarClass.MINIVAN: ClassTariff(
        base_minor=12500,
        per_km_minor=1850,
        per_min_minor=350,
        traffic_delay_per_min_minor=400,
    ),
}

EXTRA_B2B_STOP_FEE_MINOR = 4000
CURRENCY_KGS = "KGS"


def _round_to_100_minor(value: int) -> int:
    """Round tyiyn to whole 1.00 KGS (100 tyiyn) using standard half-up integer rounding."""
    return ((value + 50) // 100) * 100


class PricingCalculator:
    """Calculates locked KGS integer-minor-unit quotes using routing and traffic providers."""

    def __init__(
        self,
        router: Router,
        traffic_service: TrafficService,
        pricing_version: str = "v1.2.0",
    ) -> None:
        self._router = router
        self._traffic_service = traffic_service
        self._pricing_version = pricing_version

    def calculate(self, request: PricingCalculateRequest) -> PricingCalculateResponse:
        if request.orderType == OrderType.SINGLE and len(request.stops) != 2:
            raise ValueError("SINGLE orders require exactly 2 stops")
        if request.orderType == OrderType.B2B_BATCH and not (3 <= len(request.stops) <= 4):
            raise ValueError("B2B_BATCH orders require 3 or 4 stops")

        ts = request.timestampUtc or datetime.now(UTC)
        if ts.tzinfo is None:
            ts = ts.replace(tzinfo=UTC)

        route = self._router.route(request.stops)
        traffic = self._traffic_service.evaluate(request.stops, ts)

        free_flow_s = route.free_flow_duration_seconds
        safe_ratio = max(0.25, min(1.0, traffic.congestion_ratio))
        traffic_duration_s = max(
            free_flow_s, int(round(free_flow_s / safe_ratio))
        )
        delay_seconds = max(0, traffic_duration_s - free_flow_s)

        distance_km = route.distance_meters / 1000.0
        free_flow_min = free_flow_s / 60.0
        delay_min = delay_seconds / 60.0
        extra_stops = max(0, len(request.stops) - 2)
        multi_stop_fee = (
            extra_stops * EXTRA_B2B_STOP_FEE_MINOR
            if request.orderType == OrderType.B2B_BATCH
            else 0
        )

        seen_classes: list[CarClass] = []
        for car_class in request.carClasses:
            if car_class not in seen_classes:
                seen_classes.append(car_class)

        estimates: list[CarClassEstimate] = []
        for car_class in seen_classes:
            tariff = TARIFFS[car_class]
            base = tariff.base_minor
            dist_fee = _round_to_100_minor(int(round(distance_km * tariff.per_km_minor)))
            time_fee = _round_to_100_minor(int(round(free_flow_min * tariff.per_min_minor)))
            traffic_fee = _round_to_100_minor(
                int(round(delay_min * tariff.traffic_delay_per_min_minor))
            )
            breakdown = FareBreakdown(
                baseFareMinorUnits=base,
                distanceFareMinorUnits=dist_fee,
                timeFareMinorUnits=time_fee,
                trafficAdjustmentMinorUnits=traffic_fee,
                multiStopFeeMinorUnits=multi_stop_fee,
            )
            total = base + dist_fee + time_fee + traffic_fee + multi_stop_fee
            estimates.append(
                CarClassEstimate(
                    carClass=car_class,
                    currency=CURRENCY_KGS,
                    totalAmountMinorUnits=total,
                    breakdown=breakdown,
                )
            )

        return PricingCalculateResponse(
            pricingVersion=self._pricing_version,
            distanceMeters=route.distance_meters,
            freeFlowDurationSeconds=free_flow_s,
            trafficAdjustedDurationSeconds=traffic_duration_s,
            congestionRatio=traffic.congestion_ratio,
            congestionLevel=traffic.congestion_level,
            trafficSource=traffic.traffic_source,
            routePolyline=route.route_polyline,
            estimates=estimates,
        )
