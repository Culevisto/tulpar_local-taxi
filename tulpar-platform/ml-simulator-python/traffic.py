"""Traffic Strategy Fallback Chain: TomTom -> HistoricalProfile -> SyntheticFallback."""

from __future__ import annotations

import logging
import time
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from typing import Protocol

import httpx

from pricing_models import CongestionLevel, CoordinatePoint, TrafficSource

logger = logging.getLogger(__name__)

BISHKEK_TZ = timezone(timedelta(hours=6))
SEGMENT_CACHE_TTL_SECONDS = 120.0
CIRCUIT_COOLDOWN_SECONDS = 60.0
CIRCUIT_FAILURE_THRESHOLD = 3
MAX_CACHE_ENTRIES = 512


@dataclass(frozen=True)
class TrafficAssessment:
    congestion_ratio: float
    congestion_level: CongestionLevel
    traffic_source: TrafficSource


class TrafficProvider(Protocol):
    def assess(
        self, stops: list[CoordinatePoint], timestamp_utc: datetime
    ) -> TrafficAssessment | None:
        """Return a traffic assessment or None if this provider is unavailable."""


def classify_congestion(ratio: float) -> CongestionLevel:
    if ratio >= 0.80:
        return CongestionLevel.FREE_FLOW
    if ratio >= 0.60:
        return CongestionLevel.MODERATE
    if ratio >= 0.40:
        return CongestionLevel.HEAVY
    return CongestionLevel.SEVERE


def _clamp_ratio(ratio: float) -> float:
    return round(max(0.25, min(1.0, ratio)), 2)


class TomTomTrafficProvider:
    """Queries TomTom Flow Segment Data with grid-cell caching and circuit breaker."""

    def __init__(
        self,
        api_key: str,
        http_client: httpx.Client | None = None,
        cache_ttl_seconds: float = SEGMENT_CACHE_TTL_SECONDS,
    ) -> None:
        self._api_key = api_key.strip()
        self._client = http_client or httpx.Client(
            timeout=httpx.Timeout(2.5, connect=1.5)
        )
        self._cache_ttl = cache_ttl_seconds
        self._cache: dict[str, tuple[float, TrafficAssessment]] = {}
        self._consecutive_failures = 0
        self._circuit_open_until = 0.0

    def assess(
        self, stops: list[CoordinatePoint], timestamp_utc: datetime
    ) -> TrafficAssessment | None:
        if not self._api_key:
            return None

        now = time.monotonic()
        if now < self._circuit_open_until:
            return None

        midpoint = self._midpoint(stops)
        grid_key = f"{round(midpoint.lat, 3)}:{round(midpoint.lng, 3)}"
        cached = self._cache.get(grid_key)
        if cached is not None and cached[0] > now:
            return cached[1]

        url = (
            "https://api.tomtom.com/traffic/services/4/flowSegmentData/absolute/10/json"
            f"?point={midpoint.lat:.5f},{midpoint.lng:.5f}&unit=KMPH&key={self._api_key}"
        )

        for attempt in range(2):
            try:
                response = self._client.get(url)
                if response.status_code == 200:
                    try:
                        data = response.json().get("flowSegmentData", {})
                        current = float(data["currentSpeed"])
                        free_flow = float(data["freeFlowSpeed"])
                    except (KeyError, ValueError, TypeError) as exc:
                        logger.warning("TomTom Flow returned invalid payload: %s", exc)
                        break
                    if free_flow > 0.0:
                        ratio = _clamp_ratio(current / free_flow)
                        assessment = TrafficAssessment(
                            congestion_ratio=ratio,
                            congestion_level=classify_congestion(ratio),
                            traffic_source=TrafficSource.TOMTOM_LIVE,
                        )
                        self._consecutive_failures = 0
                        if len(self._cache) >= MAX_CACHE_ENTRIES:
                            self._cache.clear()
                        self._cache[grid_key] = (now + self._cache_ttl, assessment)
                        return assessment
                    break
                if response.status_code < 500:
                    break
            except httpx.HTTPError as exc:
                if attempt == 1:
                    logger.warning("TomTom Flow request failed: %s", exc)

        self._record_failure(now)
        return None

    def _record_failure(self, now: float) -> None:
        self._consecutive_failures += 1
        if self._consecutive_failures >= CIRCUIT_FAILURE_THRESHOLD:
            self._circuit_open_until = now + CIRCUIT_COOLDOWN_SECONDS
            logger.warning("TomTom circuit breaker opened for %ss", CIRCUIT_COOLDOWN_SECONDS)

    @staticmethod
    def _midpoint(stops: list[CoordinatePoint]) -> CoordinatePoint:
        first = stops[0]
        last = stops[-1]
        return CoordinatePoint(
            lat=(first.lat + last.lat) / 2.0,
            lng=(first.lng + last.lng) / 2.0,
        )


class HistoricalProfileTrafficProvider:
    """Computes Bishkek weekday/hour traffic factors learned from typical city corridors."""

    def __init__(self, enabled: bool = True) -> None:
        self._enabled = enabled

    def assess(
        self, stops: list[CoordinatePoint], timestamp_utc: datetime
    ) -> TrafficAssessment | None:
        if not self._enabled:
            return None

        local_dt = timestamp_utc.astimezone(BISHKEK_TZ)
        hour = local_dt.hour
        is_weekend = local_dt.weekday() >= 5

        if is_weekend:
            ratio = 0.85 if (11 <= hour <= 19) else 0.94
        elif 8 <= hour <= 9:
            ratio = 0.56
        elif 17 <= hour <= 19:
            ratio = 0.52
        elif 10 <= hour <= 16:
            ratio = 0.72
        else:
            ratio = 0.92

        # Slight adjustment for central Bishkek (Chuy / Manas / Baytik Baatyr core).
        if any(42.86 <= s.lat <= 42.885 and 74.58 <= s.lng <= 74.63 for s in stops):
            ratio -= 0.05

        clamped = _clamp_ratio(ratio)
        return TrafficAssessment(
            congestion_ratio=clamped,
            congestion_level=classify_congestion(clamped),
            traffic_source=TrafficSource.HISTORICAL_PROFILE,
        )


class SyntheticTrafficProvider:
    """Deterministic Bishkek fallback guaranteed never to return None."""

    def assess(
        self, stops: list[CoordinatePoint], timestamp_utc: datetime
    ) -> TrafficAssessment:
        local_hour = timestamp_utc.astimezone(BISHKEK_TZ).hour
        is_rush = (8 <= local_hour <= 9) or (17 <= local_hour <= 19)
        ratio = _clamp_ratio(0.65 if is_rush else 0.85)
        return TrafficAssessment(
            congestion_ratio=ratio,
            congestion_level=classify_congestion(ratio),
            traffic_source=TrafficSource.SYNTHETIC_FALLBACK,
        )


class TrafficService:
    """Executes the ordered TrafficProvider fallback chain."""

    def __init__(
        self,
        providers: list[TrafficProvider] | None = None,
        fallback: SyntheticTrafficProvider | None = None,
    ) -> None:
        self._providers = providers if providers is not None else []
        self._fallback = fallback or SyntheticTrafficProvider()

    def evaluate(
        self, stops: list[CoordinatePoint], timestamp_utc: datetime
    ) -> TrafficAssessment:
        for provider in self._providers:
            result = provider.assess(stops, timestamp_utc)
            if result is not None:
                return result
        return self._fallback.assess(stops, timestamp_utc)
