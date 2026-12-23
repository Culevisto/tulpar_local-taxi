"""FastAPI entrypoint for Tulpar's internal stateless pricing engine."""

from __future__ import annotations

import os
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from dataclasses import dataclass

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


@dataclass
class _EngineRuntime:
    calculator: PricingCalculator
    router: OsrmRouter
    tomtom: TomTomTrafficProvider


_runtime: _EngineRuntime | None = None


def _build_runtime() -> _EngineRuntime:
    osrm_url = os.getenv("OSRM_URL", "")
    tomtom_key = os.getenv("TOMTOM_API_KEY", "")
    pricing_version = os.getenv("PRICING_VERSION", "v1.2.0")

    router = OsrmRouter(osrm_url=osrm_url)
    tomtom = TomTomTrafficProvider(api_key=tomtom_key)
    providers: list[TrafficProvider] = [
        tomtom,
        HistoricalProfileTrafficProvider(enabled=True),
    ]
    traffic_service = TrafficService(providers=providers, fallback=SyntheticTrafficProvider())
    calculator = PricingCalculator(
        router=router, traffic_service=traffic_service, pricing_version=pricing_version
    )
    return _EngineRuntime(calculator=calculator, router=router, tomtom=tomtom)


def get_calculator() -> PricingCalculator:
    global _runtime
    if _runtime is None:
        _runtime = _build_runtime()
    return _runtime.calculator


@asynccontextmanager
async def lifespan(_app: FastAPI) -> AsyncIterator[None]:
    get_calculator()
    yield
    global _runtime
    if _runtime is not None:
        _runtime.router.close()
        _runtime.tomtom.close()
        _runtime = None


app = FastAPI(title="Tulpar Routing & Pricing Engine", version="1.2.0", lifespan=lifespan)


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
