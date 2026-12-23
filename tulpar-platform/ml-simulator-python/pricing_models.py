"""Canonical Pydantic schemas for Tulpar's internal pricing API."""

from datetime import datetime
from enum import StrEnum

from pydantic import BaseModel, Field


class CarClass(StrEnum):
    ECONOMY = "ECONOMY"
    COMFORT = "COMFORT"
    BUSINESS = "BUSINESS"
    MINIVAN = "MINIVAN"


class OrderType(StrEnum):
    SINGLE = "SINGLE"
    B2B_BATCH = "B2B_BATCH"


class TrafficSource(StrEnum):
    TOMTOM_LIVE = "TOMTOM_LIVE"
    HISTORICAL_PROFILE = "HISTORICAL_PROFILE"
    SYNTHETIC_FALLBACK = "SYNTHETIC_FALLBACK"


class CongestionLevel(StrEnum):
    FREE_FLOW = "FREE_FLOW"
    MODERATE = "MODERATE"
    HEAVY = "HEAVY"
    SEVERE = "SEVERE"


class CoordinatePoint(BaseModel):
    lat: float = Field(..., ge=-90.0, le=90.0)
    lng: float = Field(..., ge=-180.0, le=180.0)


class PricingCalculateRequest(BaseModel):
    stops: list[CoordinatePoint] = Field(..., min_length=2, max_length=4)
    carClasses: list[CarClass] = Field(
        default_factory=lambda: [
            CarClass.ECONOMY,
            CarClass.COMFORT,
            CarClass.BUSINESS,
            CarClass.MINIVAN,
        ],
        min_length=1,
    )
    orderType: OrderType = OrderType.SINGLE
    timestampUtc: datetime | None = None


class FareBreakdown(BaseModel):
    baseFareMinorUnits: int
    distanceFareMinorUnits: int
    timeFareMinorUnits: int
    trafficAdjustmentMinorUnits: int
    multiStopFeeMinorUnits: int


class CarClassEstimate(BaseModel):
    carClass: CarClass
    currency: str = "KGS"
    totalAmountMinorUnits: int
    breakdown: FareBreakdown


class PricingCalculateResponse(BaseModel):
    pricingVersion: str
    distanceMeters: int
    freeFlowDurationSeconds: int
    trafficAdjustedDurationSeconds: int
    congestionRatio: float
    congestionLevel: CongestionLevel
    trafficSource: TrafficSource
    routePolyline: str
    estimates: list[CarClassEstimate]
