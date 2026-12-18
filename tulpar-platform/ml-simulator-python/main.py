"""FastAPI entrypoint for Tulpar's internal stateless pricing engine."""

from __future__ import annotations

import os
from functools import lru_cache

from fastapi import FastAPI, HTTPException

from calculator import PricingCalculator
from pricing_models import PricingCalculateRequest, PricingCalculateResponse
from routing import OsrmRouter
from traffic import (
    HistoricalProfileTrafficProvider,
    SyntheticTrafficProvider,
    TomTomTrafficProvider,
    TrafficProvider,
    TrafficService,
)

app = FastAPI(title="Tulpar Routing & Pricing Engine", version="1.2.0")


@lru_cache(maxsize=1)
def get_calculator() -> PricingCalculator:
    osrm_url = os.getenv("OSRM_URL", "")
    tomtom_key = os.getenv("TOMTOM_API_KEY", "")
    pricing_version = os.getenv("PRICING_VERSION", "v1.2.0")

    router = OsrmRouter(osrm_url=osrm_url)
    providers: list[TrafficProvider] = [
        TomTomTrafficProvider(api_key=tomtom_key),
        HistoricalProfileTrafficProvider(enabled=True),
    ]
    traffic_service = TrafficService(providers=providers, fallback=SyntheticTrafficProvider())
    return PricingCalculator(
        router=router, traffic_service=traffic_service, pricing_version=pricing_version
    )


@app.get("/health")
def health() -> dict[str, str]:
    return {
        "status": "UP",
        "module": "tulpar-ml-pricing",
        "pricingVersion": os.getenv("PRICING_VERSION", "v1.2.0"),
    }


@app.post("/internal/v1/pricing/calculate", response_model=PricingCalculateResponse)
def calculate_pricing(request: PricingCalculateRequest) -> PricingCalculateResponse:
    try:
        return get_calculator().calculate(request)
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
