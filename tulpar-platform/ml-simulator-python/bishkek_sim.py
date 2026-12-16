import os
import time
import random
import math
import requests

API_URL = os.getenv("BACKEND_API_URL", "http://localhost:8080/api/v1")

def run_simulation():
    print(f"[Tulpar Sim] Подключение к бэкенду: {API_URL}")
    while True:
        try:
            res = requests.get(f"{API_URL}/drivers", timeout=3)
            if res.status_code == 200:
                drivers = res.json()
                for d in drivers:
                    if d.get("visibilityStatus") != "BUSY":
                        d_lat = random.uniform(-0.00035, 0.00035)
                        d_lng = random.uniform(-0.00050, 0.00050)
                        new_lat = d["lat"] + d_lat
                        new_lng = d["lng"] + d_lng
                        heading = round(math.degrees(math.atan2(d_lng, d_lat)) % 360, 1)

                        requests.post(
                            f"{API_URL}/drivers/{d['id']}/location",
                            json={"lat": new_lat, "lng": new_lng, "heading": heading},
                            timeout=2
                        )
        except Exception as e:
            print(f"[Tulpar Sim] Ожидание Java Backend... ({e})")
        time.sleep(2)

if __name__ == "__main__":
    run_simulation()
