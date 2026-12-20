"""OSRM routing client with thread-safe TTL caching and Bishkek Manhattan road-factor fallback."""

from __future__ import annotations

import logging
import math
import threading
import time
from dataclasses import dataclass
from typing import Protocol

import httpx

from pricing_models import CoordinatePoint

logger = logging.getLogger(__name__)

EARTH_RADIUS_METERS = 6_371_000.0
BISHKEK_MANHATTAN_FACTOR = 1.35
FALLBACK_FREE_FLOW_SPEED_KMH = 34.0
DEFAULT_ROUTE_CACHE_TTL_SECONDS = 60.0
MAX_CACHE_ENTRIES = 512


@dataclass(frozen=True)
class RouteResult:
    distance_meters: int
    free_flow_duration_seconds: int
    route_polyline: str
    used_fallback: bool


class Router(Protocol):
    def route(self, stops: list[CoordinatePoint]) -> RouteResult:
        """Compute road distance, free-flow duration, and encoded polyline."""


def encode_polyline(points: list[tuple[float, float]]) -> str:
    """Encode a list of (lat, lng) tuples into Google 5-decimal encoded polyline format."""
    encoded: list[str] = []
    prev_lat = 0
    prev_lng = 0
    for lat, lng in points:
        lat_e5 = round(lat * 1e5)
        lng_e5 = round(lng * 1e5)
        _append_signed(encoded, lat_e5 - prev_lat)
        _append_signed(encoded, lng_e5 - prev_lng)
        prev_lat = lat_e5
        prev_lng = lng_e5
    return "".join(encoded)


def _append_signed(out: list[str], delta: int) -> None:
    value = ~(delta << 1) if delta < 0 else (delta << 1)
    while value >= 0x20:
        out.append(chr((0x20 | (value & 0x1F)) + 63))
        value >>= 5
    out.append(chr(value + 63))


def haversine_meters(a: CoordinatePoint, b: CoordinatePoint) -> float:
    lat1 = math.radians(a.lat)
    lat2 = math.radians(b.lat)
    d_lat = math.radians(b.lat - a.lat)
    d_lng = math.radians(b.lng - a.lng)
    sin_lat = math.sin(d_lat / 2.0)
    sin_lng = math.sin(d_lng / 2.0)
    h = sin_lat * sin_lat + math.cos(lat1) * math.cos(lat2) * sin_lng * sin_lng
    return 2.0 * EARTH_RADIUS_METERS * math.atan2(math.sqrt(h), math.sqrt(max(0.0, 1.0 - h)))


class OsrmRouter:
    """Calls self-hosted OSRM with thread-safe 60s rounded cache and Manhattan fallback."""

    def __init__(
        self,
        osrm_url: str,
        http_client: httpx.Client | None = None,
        cache_ttl_seconds: float = DEFAULT_ROUTE_CACHE_TTL_SECONDS,
    ) -> None:
        self._osrm_url = osrm_url.rstrip("/")
        self._owns_client = http_client is None
        self._client = http_client or httpx.Client(
            timeout=httpx.Timeout(1.2, connect=0.6)
        )
        self._cache_ttl = cache_ttl_seconds
        self._cache: dict[str, tuple[float, RouteResult]] = {}
        self._lock = threading.Lock()

    def route(self, stops: list[CoordinatePoint]) -> RouteResult:
        cache_key = ";".join(f"{round(s.lat, 4)},{round(s.lng, 4)}" for s in stops)
        now = time.monotonic()
        with self._lock:
            cached = self._cache.get(cache_key)
            if cached is not None and cached[0] > now:
                return cached[1]

        result = self._query_osrm_with_retry(stops)
        with self._lock:
            if len(self._cache) >= MAX_CACHE_ENTRIES:
                self._cache.clear()
            self._cache[cache_key] = (time.monotonic() + self._cache_ttl, result)
        return result

    def close(self) -> None:
        if self._owns_client:
            self._client.close()

    def _query_osrm_with_retry(self, stops: list[CoordinatePoint]) -> RouteResult:
        if not self._osrm_url:
            return self._manhattan_fallback(stops)

        coords = ";".join(f"{s.lng:.6f},{s.lat:.6f}" for s in stops)
        url = f"{self._osrm_url}/route/v1/driving/{coords}?overview=full&geometries=polyline"

        for attempt in range(2):
            try:
                response = self._client.get(url)
                if response.status_code == 200:
                    payload = response.json()
                    routes = payload.get("routes")
                    if isinstance(routes, list) and routes:
                        primary = routes[0]
                        distance = max(100, int(round(float(primary["distance"]))))
                        duration = max(60, int(round(float(primary["duration"]))))
                        geometry = str(primary.get("geometry") or "")
                        if not geometry:
                            geometry = encode_polyline([(s.lat, s.lng) for s in stops])
                        return RouteResult(
                            distance_meters=distance,
                            free_flow_duration_seconds=duration,
                            route_polyline=geometry,
                            used_fallback=False,
                        )
                    break
                if response.status_code < 500:
                    logger.warning("OSRM rejected route with HTTP %d", response.status_code)
                    break
            except (httpx.HTTPError, KeyError, ValueError, TypeError) as exc:
                if attempt == 1:
                    logger.warning(
                        "OSRM routing failed (%s); falling back to Manhattan factor",
                        type(exc).__name__,
                    )

        return self._manhattan_fallback(stops)

    @staticmethod
    def _manhattan_fallback(stops: list[CoordinatePoint]) -> RouteResult:
        total_straight_m = 0.0
        for idx in range(len(stops) - 1):
            total_straight_m += haversine_meters(stops[idx], stops[idx + 1])

        road_meters = max(300, int(round(total_straight_m * BISHKEK_MANHATTAN_FACTOR)))
        speed_mps = (FALLBACK_FREE_FLOW_SPEED_KMH * 1000.0) / 3600.0
        duration_seconds = max(120, int(round(road_meters / speed_mps)))
        polyline = encode_polyline([(s.lat, s.lng) for s in stops])
        return RouteResult(
            distance_meters=road_meters,
            free_flow_duration_seconds=duration_seconds,
            route_polyline=polyline,
            used_fallback=True,
        )
