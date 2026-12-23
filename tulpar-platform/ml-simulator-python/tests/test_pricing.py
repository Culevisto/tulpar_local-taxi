"""Unit and FastAPI integration tests for Tulpar's pricing engine."""

from __future__ import annotations

import json
from datetime import UTC, datetime

import httpx
from fastapi.testclient import TestClient

from calculator import EXTRA_B2B_STOP_FEE_MINOR, PricingCalculator
from main import app
from pricing_models import (
    CarClass,
    CongestionLevel,
    CoordinatePoint,
    OrderType,
    PricingCalculateRequest,
    TrafficSource,
)
from routing import OsrmRouter, encode_polyline
from traffic import (
    HistoricalProfileTrafficProvider,
    SyntheticTrafficProvider,
    TomTomTrafficProvider,
    TrafficService,
)

ASANBAY = CoordinatePoint(lat=42.81842, lng=74.62891)
MIDTOWN = CoordinatePoint(lat=42.84500, lng=74.61400)
CHUY = CoordinatePoint(lat=42.87592, lng=74.60371)


def _mock_osrm_transport(
    distance_m: float = 7840.0, duration_s: float = 840.0, fail: bool = False
) -> httpx.MockTransport:
    def handler(request: httpx.Request) -> httpx.Response:
        if fail:
            return httpx.Response(status_code=503, text="OSRM unavailable")
        body = {
            "routes": [
                {
                    "distance": distance_m,
                    "duration": duration_s,
                    "geometry": encode_polyline([(ASANBAY.lat, ASANBAY.lng), (CHUY.lat, CHUY.lng)]),
                }
            ]
        }
        return httpx.Response(status_code=200, content=json.dumps(body))

    return httpx.MockTransport(handler)


def _mock_tomtom_transport(
    current_speed: float = 26.0, free_flow_speed: float = 40.0, status_code: int = 200
) -> httpx.MockTransport:
    def handler(request: httpx.Request) -> httpx.Response:
        if status_code != 200:
            return httpx.Response(status_code=status_code, text="error")
        body = {
            "flowSegmentData": {
                "currentSpeed": current_speed,
                "freeFlowSpeed": free_flow_speed,
            }
        }
        return httpx.Response(status_code=200, content=json.dumps(body))

    return httpx.MockTransport(handler)


def test_health_endpoint() -> None:
    client = TestClient(app)
    res = client.get("/health")
    assert res.status_code == 200
    payload = res.json()
    assert payload["status"] == "UP"
    assert payload["pricingVersion"] == "v1.2.0"


def test_tomtom_then_historical_then_synthetic_fallback_chain() -> None:
    ts = datetime(2026, 12, 18, 12, 30, tzinfo=UTC)

    # 1. TomTom live succeeds
    live_transport = _mock_tomtom_transport(current_speed=26.0, free_flow_speed=40.0)
    live_client = httpx.Client(transport=live_transport)
    svc_live = TrafficService(
        providers=[
            TomTomTrafficProvider(api_key="test-key", http_client=live_client),
            HistoricalProfileTrafficProvider(enabled=True),
        ],
        fallback=SyntheticTrafficProvider(),
    )
    live_result = svc_live.evaluate([ASANBAY, CHUY], ts)
    assert live_result.traffic_source == TrafficSource.TOMTOM_LIVE
    assert live_result.congestion_ratio == 0.65
    assert live_result.congestion_level == CongestionLevel.MODERATE

    # 2. TomTom fails 3 times -> circuit opens, Historical profile handles request
    failing_client = httpx.Client(transport=_mock_tomtom_transport(status_code=503))
    tomtom_failing = TomTomTrafficProvider(api_key="test-key", http_client=failing_client)
    svc_hist = TrafficService(
        providers=[tomtom_failing, HistoricalProfileTrafficProvider(enabled=True)],
        fallback=SyntheticTrafficProvider(),
    )
    hist_result = svc_hist.evaluate([ASANBAY, CHUY], ts)
    assert hist_result.traffic_source == TrafficSource.HISTORICAL_PROFILE
    assert hist_result.congestion_level in (CongestionLevel.HEAVY, CongestionLevel.SEVERE)

    # 3. TomTom + Historical disabled -> Synthetic fallback guarantees response
    svc_synth = TrafficService(
        providers=[
            TomTomTrafficProvider(api_key="", http_client=failing_client),
            HistoricalProfileTrafficProvider(enabled=False),
        ],
        fallback=SyntheticTrafficProvider(),
    )
    synth_result = svc_synth.evaluate([ASANBAY, CHUY], ts)
    assert synth_result.traffic_source == TrafficSource.SYNTHETIC_FALLBACK


def test_pricing_calculator_invariants_and_b2b_multistop_fee() -> None:
    osrm_transport = _mock_osrm_transport(distance_m=7840.0, duration_s=840.0)
    osrm = OsrmRouter(
        osrm_url="http://osrm.local",
        http_client=httpx.Client(transport=osrm_transport),
    )
    tt_transport = _mock_tomtom_transport(current_speed=26.0, free_flow_speed=40.0)
    tomtom = TomTomTrafficProvider(
        api_key="test-key",
        http_client=httpx.Client(transport=tt_transport),
    )
    calc = PricingCalculator(
        router=osrm,
        traffic_service=TrafficService(providers=[tomtom]),
        pricing_version="v1.2.0",
    )

    single_resp = calc.calculate(
        PricingCalculateRequest(
            stops=[ASANBAY, CHUY],
            orderType=OrderType.SINGLE,
            timestampUtc=datetime(2026, 12, 18, 12, 30, tzinfo=UTC),
        )
    )
    assert single_resp.distanceMeters == 7840
    assert single_resp.trafficSource == TrafficSource.TOMTOM_LIVE
    totals = {e.carClass: e.totalAmountMinorUnits for e in single_resp.estimates}
    assert totals[CarClass.ECONOMY] < totals[CarClass.COMFORT] < totals[CarClass.BUSINESS]
    for est in single_resp.estimates:
        b = est.breakdown
        assert est.totalAmountMinorUnits == (
            b.baseFareMinorUnits
            + b.distanceFareMinorUnits
            + b.timeFareMinorUnits
            + b.trafficAdjustmentMinorUnits
            + b.multiStopFeeMinorUnits
        )
        assert b.multiStopFeeMinorUnits == 0

    b2b_resp = calc.calculate(
        PricingCalculateRequest(
            stops=[ASANBAY, MIDTOWN, CHUY],
            carClasses=[CarClass.COMFORT],
            orderType=OrderType.B2B_BATCH,
        )
    )
    assert len(b2b_resp.estimates) == 1
    assert b2b_resp.estimates[0].breakdown.multiStopFeeMinorUnits == EXTRA_B2B_STOP_FEE_MINOR


def test_osrm_manhattan_fallback_and_fastapi_validation() -> None:
    osrm_fallback = OsrmRouter(
        osrm_url="http://unreachable-osrm.local",
        http_client=httpx.Client(transport=_mock_osrm_transport(fail=True)),
    )
    route = osrm_fallback.route([ASANBAY, CHUY])
    assert route.used_fallback is True
    assert route.distance_meters > 6000
    assert len(route.route_polyline) > 5

    client = TestClient(app)
    ok_res = client.post(
        "/internal/v1/pricing/calculate",
        json={
            "stops": [
                {"lat": ASANBAY.lat, "lng": ASANBAY.lng},
                {"lat": CHUY.lat, "lng": CHUY.lng},
            ],
            "carClasses": ["ECONOMY", "COMFORT"],
            "orderType": "SINGLE",
            "timestampUtc": "2026-12-18T14:30:00Z",
        },
    )
    assert ok_res.status_code == 200
    data = ok_res.json()
    assert data["pricingVersion"] == "v1.2.0"
    assert len(data["estimates"]) == 2

    bad_res = client.post(
        "/internal/v1/pricing/calculate",
        json={
            "stops": [
                {"lat": ASANBAY.lat, "lng": ASANBAY.lng},
                {"lat": CHUY.lat, "lng": CHUY.lng},
            ],
            "orderType": "B2B_BATCH",
        },
    )
    assert bad_res.status_code == 400


def _decode_polyline(encoded: str) -> list[tuple[float, float]]:
    coords: list[tuple[float, float]] = []
    idx = 0
    lat = 0
    lng = 0
    while idx < len(encoded):
        for is_lng in (False, True):
            shift = 0
            result = 0
            while True:
                b = ord(encoded[idx]) - 63
                idx += 1
                result |= (b & 0x1F) << shift
                shift += 5
                if b < 0x20:
                    break
            delta = ~(result >> 1) if (result & 1) else (result >> 1)
            if is_lng:
                lng += delta
            else:
                lat += delta
        coords.append((lat / 1e5, lng / 1e5))
    return coords


def test_polyline_roundtrip_and_four_stop_b2b_and_all_car_classes() -> None:
    pts = [(ASANBAY.lat, ASANBAY.lng), (MIDTOWN.lat, MIDTOWN.lng), (CHUY.lat, CHUY.lng)]
    encoded = encode_polyline(pts)
    decoded = _decode_polyline(encoded)
    assert len(decoded) == 3
    for (exp_lat, exp_lng), (act_lat, act_lng) in zip(pts, decoded, strict=True):
        assert abs(exp_lat - act_lat) < 1e-5
        assert abs(exp_lng - act_lng) < 1e-5

    stop4 = CoordinatePoint(lat=42.85595, lng=74.58585)
    client = TestClient(app)
    res = client.post(
        "/internal/v1/pricing/calculate",
        json={
            "stops": [
                {"lat": ASANBAY.lat, "lng": ASANBAY.lng},
                {"lat": MIDTOWN.lat, "lng": MIDTOWN.lng},
                {"lat": stop4.lat, "lng": stop4.lng},
                {"lat": CHUY.lat, "lng": CHUY.lng},
            ],
            "orderType": "B2B_BATCH",
            "timestampUtc": "2026-12-18T14:30:00Z",
        },
    )
    assert res.status_code == 200
    payload = res.json()
    assert len(payload["estimates"]) == 4
    classes = {e["carClass"]: e for e in payload["estimates"]}
    assert set(classes.keys()) == {"ECONOMY", "COMFORT", "BUSINESS", "MINIVAN"}
    for est in payload["estimates"]:
        assert isinstance(est["totalAmountMinorUnits"], int)
        assert est["totalAmountMinorUnits"] > 0
        b = est["breakdown"]
        for field in (
            "baseFareMinorUnits",
            "distanceFareMinorUnits",
            "timeFareMinorUnits",
            "trafficAdjustmentMinorUnits",
            "multiStopFeeMinorUnits",
        ):
            assert isinstance(b[field], int)
        assert b["multiStopFeeMinorUnits"] == 2 * EXTRA_B2B_STOP_FEE_MINOR


def test_tomtom_timeout_malformed_json_and_circuit_breaker_short_circuit() -> None:
    calls = 0

    def handler(request: httpx.Request) -> httpx.Response:
        nonlocal calls
        calls += 1
        if calls == 1:
            raise httpx.ReadTimeout("TomTom timed out")
        if calls == 2:
            return httpx.Response(status_code=200, content=b"{not-json")
        return httpx.Response(status_code=200, json={"flowSegmentData": {"freeFlowSpeed": 0}})

    tt_client = httpx.Client(transport=httpx.MockTransport(handler))
    provider = TomTomTrafficProvider(api_key="test-key", http_client=tt_client)
    ts = datetime(2026, 12, 18, 12, 30, tzinfo=UTC)

    svc = TrafficService(
        providers=[provider, HistoricalProfileTrafficProvider(enabled=True)],
        fallback=SyntheticTrafficProvider(),
    )
    for _ in range(5):
        res = svc.evaluate([ASANBAY, CHUY], ts)
        assert res.traffic_source == TrafficSource.HISTORICAL_PROFILE

    # Circuit breaker opened after 3 failures (4th & 5th evaluations did not hit upstream HTTP)
    assert calls <= 4


def test_fastapi_rejects_invalid_stop_counts_coords_and_timestamps() -> None:
    client = TestClient(app)

    # 1 stop -> 422
    r1 = client.post(
        "/internal/v1/pricing/calculate",
        json={"stops": [{"lat": ASANBAY.lat, "lng": ASANBAY.lng}]},
    )
    assert r1.status_code == 422

    # 5 stops -> 422
    r5 = client.post(
        "/internal/v1/pricing/calculate",
        json={"stops": [{"lat": ASANBAY.lat, "lng": ASANBAY.lng}] * 5},
    )
    assert r5.status_code == 422

    # SINGLE with 3 stops -> 400
    r_single3 = client.post(
        "/internal/v1/pricing/calculate",
        json={
            "stops": [
                {"lat": ASANBAY.lat, "lng": ASANBAY.lng},
                {"lat": MIDTOWN.lat, "lng": MIDTOWN.lng},
                {"lat": CHUY.lat, "lng": CHUY.lng},
            ],
            "orderType": "SINGLE",
        },
    )
    assert r_single3.status_code == 400

    # Invalid latitude and malformed timestamp -> 422
    r_bad = client.post(
        "/internal/v1/pricing/calculate",
        json={
            "stops": [
                {"lat": 95.0, "lng": ASANBAY.lng},
                {"lat": CHUY.lat, "lng": CHUY.lng},
            ],
            "timestampUtc": "not-a-timestamp",
        },
    )
    assert r_bad.status_code == 422


def test_tomtom_redacts_api_key_in_logs_and_traffic_service_handles_exceptions(
    caplog: object,
) -> None:
    import logging

    import pytest

    assert isinstance(caplog, pytest.LogCaptureFixture)
    caplog.set_level(logging.WARNING)
    secret_key = "SUPER-SECRET-TOMTOM-KEY-999"

    def failing_handler(request: httpx.Request) -> httpx.Response:
        raise httpx.ReadTimeout("timeout", request=request)

    provider = TomTomTrafficProvider(
        api_key=secret_key,
        http_client=httpx.Client(transport=httpx.MockTransport(failing_handler)),
    )
    res = TrafficService(
        providers=[provider],
        fallback=SyntheticTrafficProvider(),
    ).evaluate([ASANBAY, CHUY], datetime(2026, 12, 18, 12, 30, tzinfo=UTC))
    assert res.traffic_source == TrafficSource.SYNTHETIC_FALLBACK
    assert secret_key not in caplog.text

    class BrokenProvider:
        def assess(
            self, stops: list[CoordinatePoint], timestamp_utc: datetime
        ) -> None:
            raise RuntimeError("boom")

    safe_res = TrafficService(
        providers=[BrokenProvider()],
        fallback=SyntheticTrafficProvider(),
    ).evaluate([ASANBAY, CHUY], datetime(2026, 12, 18, 12, 30, tzinfo=UTC))
    assert safe_res.traffic_source == TrafficSource.SYNTHETIC_FALLBACK


def test_osrm_does_not_retry_client_4xx() -> None:
    attempts = 0

    def handler(_request: httpx.Request) -> httpx.Response:
        nonlocal attempts
        attempts += 1
        return httpx.Response(status_code=400, text="Bad request")

    router = OsrmRouter(
        osrm_url="http://osrm.local",
        http_client=httpx.Client(transport=httpx.MockTransport(handler)),
    )
    route = router.route([ASANBAY, CHUY])
    assert route.used_fallback is True
    assert attempts == 1


