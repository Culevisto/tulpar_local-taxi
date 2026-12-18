CREATE OR REPLACE VIEW v_trip_analytics AS
SELECT
    t.id AS trip_id,
    t.status,
    t.order_type,
    t.car_class,
    t.women_only,
    t.payment_method,
    COALESCE(p.status, 'PENDING') AS payment_status,
    t.locked_fare_minor,
    COALESCE(l.platform_commission_minor, 0)::BIGINT AS platform_commission_minor,
    t.currency,
    t.planned_distance_meters,
    t.covered_distance_meters,
    t.planned_eta_seconds,
    t.actual_duration_seconds,
    CASE
        WHEN t.actual_duration_seconds IS NOT NULL
            THEN ABS(t.actual_duration_seconds - t.planned_eta_seconds)
        ELSE NULL
    END AS eta_error_seconds,
    q.congestion_ratio,
    q.congestion_level,
    t.traffic_source,
    ST_Y(pickup.location::geometry) AS pickup_lat,
    ST_X(pickup.location::geometry) AS pickup_lng,
    ST_Y(dropoff.location::geometry) AS dropoff_lat,
    ST_X(dropoff.location::geometry) AS dropoff_lng,
    t.created_at,
    t.completed_at,
    t.cancelled_at
FROM trips t
LEFT JOIN price_quotes q ON q.id = t.quote_id
LEFT JOIN payments p ON p.trip_id = t.id
LEFT JOIN trip_stops pickup ON pickup.trip_id = t.id AND pickup.sequence = 0
LEFT JOIN LATERAL (
    SELECT location FROM trip_stops s2 WHERE s2.trip_id = t.id ORDER BY sequence DESC LIMIT 1
) dropoff ON TRUE
LEFT JOIN LATERAL (
    SELECT SUM(
        CASE
            WHEN e.entry_type = 'CASH_COMMISSION_DEBIT' THEN -e.amount_minor
            WHEN e.trip_fare_minor IS NOT NULL THEN (e.trip_fare_minor - e.amount_minor)
            ELSE 0
        END
    ) AS platform_commission_minor
    FROM driver_ledger_entries e
    WHERE e.trip_id = t.id
) l ON TRUE;

CREATE OR REPLACE VIEW v_ml_eta_training_features AS
SELECT
    t.id AS trip_id,
    t.order_type,
    t.car_class,
    (SELECT COUNT(*)::INT FROM trip_stops ts WHERE ts.trip_id = t.id) AS stops_count,
    ST_Y(pickup.location::geometry) AS pickup_lat,
    ST_X(pickup.location::geometry) AS pickup_lng,
    ST_Y(dropoff.location::geometry) AS dropoff_lat,
    ST_X(dropoff.location::geometry) AS dropoff_lng,
    t.planned_distance_meters,
    t.covered_distance_meters,
    t.planned_eta_seconds,
    t.actual_duration_seconds,
    q.congestion_ratio,
    q.congestion_level,
    t.traffic_source,
    EXTRACT(HOUR FROM (t.created_at AT TIME ZONE 'Asia/Bishkek'))::INT AS hour_of_day_bishkek,
    EXTRACT(ISODOW FROM (t.created_at AT TIME ZONE 'Asia/Bishkek'))::INT AS day_of_week_bishkek,
    t.created_at,
    t.completed_at
FROM trips t
JOIN price_quotes q ON q.id = t.quote_id
LEFT JOIN trip_stops pickup ON pickup.trip_id = t.id AND pickup.sequence = 0
LEFT JOIN LATERAL (
    SELECT location FROM trip_stops s2 WHERE s2.trip_id = t.id ORDER BY sequence DESC LIMIT 1
) dropoff ON TRUE
WHERE t.status = 'COMPLETED'
  AND t.actual_duration_seconds IS NOT NULL;
