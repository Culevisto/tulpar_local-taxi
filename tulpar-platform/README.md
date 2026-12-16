# Tulpar — Local Taxi & Delivery Platform (Bishkek MVP)

Готовый стартовый репозиторий для команды из 4 человек:
- `backend-java/` — Java 21 + Spring Boot (PostgreSQL + H2 fallback для локального запуска без Docker)
- `ml-simulator-python/` — Python FastAPI (ML-прогноз ETA/цены + симулятор движения водителей по Бишкеку)
- `frontend-map/index.html` — Интерактивная 3D-карта Бишкека (MapLibre GL JS + 3D-здания + OSRM маршруты + режим невидимок)

## Быстрый запуск через Docker (рекомендуется)
```bash
docker-compose up --build
```
После запуска:
- Java Backend API & Swagger UI: `http://localhost:8080/swagger-ui.html`
- Python ML Service: `http://localhost:8000/docs`
- 3D-карта: просто откройте `frontend-map/index.html` в браузере — индикатор в углу автоматически переключится на **Java API Online**.

## Запуск локально без Docker (если установлен только Java 17/21 и Maven)
1. Перейдите в `backend-java` и запустите:
```bash
mvn spring-boot:run -Dspring-boot.run.profiles=local
```
(Профиль `local` использует встроенную БД H2, PostgreSQL не требуется!)
2. Запустите Python-симулятор:
```bash
cd ml-simulator-python
pip install -r requirements.txt
python bishkek_sim.py
```
3. Откройте `frontend-map/index.html` в браузере.
