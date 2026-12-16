from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware
from pydantic import BaseModel
from datetime import datetime
import math

app = FastAPI(title="Tulpar ML & Pricing Intelligence")

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["*"],
    allow_headers=["*"],
)

class TripEstimateRequest(BaseModel):
    pickup_lat: float
    pickup_lng: float
    dropoff_lat: float
    dropoff_lng: float
    tariff: str = "ECONOM"
    free_drivers_nearby: int = 4

@app.get("/health")
def health():
    return {"status": "UP", "module": "tulpar-ml-pricing"}

@app.post("/predict/trip")
def predict_trip(req: TripEstimateRequest):
    # Расчет расстояния по Хаверсину с коэффициентом дорожной сети Бишкека (1.28)
    R = 6371.0
    d_lat = math.radians(req.dropoff_lat - req.pickup_lat)
    d_lng = math.radians(req.dropoff_lng - req.pickup_lng)
    a = (math.sin(d_lat / 2) ** 2 +
         math.cos(math.radians(req.pickup_lat)) * math.cos(math.radians(req.dropoff_lat)) *
         math.sin(d_lng / 2) ** 2)
    straight_km = R * 2 * math.atan2(math.sqrt(a), math.sqrt(1 - a))
    road_km = round(straight_km * 1.28, 2)

    # Учет часа пик в Бишкеке (08:00-09:30 и 17:30-19:30)
    hour = datetime.now().hour
    rush_factor = 1.35 if (8 <= hour <= 9 or 17 <= hour <= 19) else 1.0
    supply_factor = 1.25 if req.free_drivers_nearby <= 2 else 1.0

    surge_multiplier = round(rush_factor * supply_factor, 2)
    tariff_mult = {"ECONOM": 1.0, "FEMALE": 1.15, "B2B_BATCH": 1.25}.get(req.tariff.upper(), 1.0)

    eta_minutes = max(4, round((road_km / 28.0) * 60 * rush_factor))
    fair_price_som = round(((70 + road_km * 18) * tariff_mult * surge_multiplier) / 10) * 10

    return {
        "road_km": road_km,
        "predicted_eta_min": eta_minutes,
        "surge_multiplier": surge_multiplier,
        "fair_price_som": fair_price_som,
        "min_auction_bid": max(80, fair_price_som - 30),
        "max_auction_bid": fair_price_som + 60
    }
