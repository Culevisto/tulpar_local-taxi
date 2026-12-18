CREATE TABLE trips (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    quote_id UUID NOT NULL UNIQUE REFERENCES price_quotes(id),
    commuter_id UUID NOT NULL REFERENCES users(id),
    driver_id UUID REFERENCES driver_profiles(user_id),
    organization_id UUID REFERENCES organizations(id),
    status VARCHAR(24) NOT NULL
        CHECK (status IN (
            'CREATED', 'SEARCHING_DRIVER', 'DRIVER_ASSIGNED',
            'DRIVER_EN_ROUTE', 'DRIVER_ARRIVED', 'IN_PROGRESS',
            'COMPLETED', 'CANCELLED', 'NO_DRIVER_FOUND'
        )),
    order_type VARCHAR(16) NOT NULL CHECK (order_type IN ('SINGLE', 'B2B_BATCH')),
    car_class VARCHAR(16) NOT NULL CHECK (car_class IN ('ECONOMY', 'COMFORT', 'BUSINESS', 'MINIVAN')),
    women_only BOOLEAN NOT NULL DEFAULT FALSE,
    payment_method VARCHAR(24) NOT NULL CHECK (payment_method IN ('CASH', 'MOCK_QR', 'ORGANIZATION_INVOICE')),
    locked_fare_minor BIGINT NOT NULL CHECK (locked_fare_minor > 0),
    currency VARCHAR(3) NOT NULL DEFAULT 'KGS',
    planned_distance_meters INT NOT NULL,
    covered_distance_meters INT NOT NULL DEFAULT 0 CHECK (covered_distance_meters >= 0),
    planned_eta_seconds INT NOT NULL,
    actual_duration_seconds INT,
    traffic_source VARCHAR(24) NOT NULL CHECK (traffic_source IN ('TOMTOM_LIVE', 'HISTORICAL_PROFILE', 'SYNTHETIC_FALLBACK')),
    route_polyline TEXT NOT NULL,
    comment VARCHAR(300),
    cancel_reason TEXT,
    cancelled_by_role VARCHAR(16),
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    assigned_at TIMESTAMPTZ,
    arrived_at TIMESTAMPTZ,
    started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    cancelled_at TIMESTAMPTZ,
    CHECK (order_type <> 'B2B_BATCH' OR (organization_id IS NOT NULL AND payment_method = 'ORGANIZATION_INVOICE'))
);

CREATE TABLE trip_stops (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    trip_id UUID NOT NULL REFERENCES trips(id) ON DELETE RESTRICT,
    sequence SMALLINT NOT NULL,
    stop_type VARCHAR(20) NOT NULL CHECK (stop_type IN ('PICKUP', 'WAYPOINT_PICKUP', 'WAYPOINT_DROPOFF', 'DROPOFF')),
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'REACHED', 'COMPLETED')),
    location GEOGRAPHY(Point, 4326) NOT NULL,
    address VARCHAR(240) NOT NULL,
    entry_point_id UUID REFERENCES entry_points(id),
    barrier_code_snapshot VARCHAR(32),
    driver_instructions_snapshot TEXT,
    contact_note VARCHAR(240),
    reached_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    UNIQUE (trip_id, sequence)
);

CREATE TABLE dispatch_offers (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    trip_id UUID NOT NULL REFERENCES trips(id),
    driver_id UUID NOT NULL REFERENCES driver_profiles(user_id),
    sequence_no SMALLINT NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('PENDING', 'ACCEPTED', 'DECLINED', 'EXPIRED', 'CANCELLED')),
    expires_at TIMESTAMPTZ NOT NULL,
    responded_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (trip_id, driver_id)
);

CREATE TABLE trip_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    trip_id UUID NOT NULL REFERENCES trips(id),
    event_type VARCHAR(40) NOT NULL,
    from_status VARCHAR(24),
    to_status VARCHAR(24),
    actor_id UUID,
    actor_role VARCHAR(16),
    metadata JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE trip_telemetry_points (
    id BIGSERIAL PRIMARY KEY,
    trip_id UUID NOT NULL REFERENCES trips(id),
    driver_id UUID NOT NULL,
    location GEOGRAPHY(Point, 4326) NOT NULL,
    heading REAL,
    speed_kmh REAL,
    accuracy_m REAL,
    recorded_at TIMESTAMPTZ NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE idempotency_keys (
    user_id UUID NOT NULL,
    idempotency_key UUID NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    response_status SMALLINT NOT NULL,
    response_body JSONB NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, idempotency_key)
);

-- Max 1 active non-terminal trip per commuter & per driver
CREATE UNIQUE INDEX ux_trips_active_commuter
    ON trips (commuter_id)
    WHERE status NOT IN ('COMPLETED', 'CANCELLED', 'NO_DRIVER_FOUND');

CREATE UNIQUE INDEX ux_trips_active_driver
    ON trips (driver_id)
    WHERE driver_id IS NOT NULL AND status NOT IN ('COMPLETED', 'CANCELLED', 'NO_DRIVER_FOUND');

-- Sequential dispatch invariant: max 1 PENDING offer per driver at any moment
CREATE UNIQUE INDEX ux_offers_pending_driver
    ON dispatch_offers (driver_id)
    WHERE status = 'PENDING';

CREATE INDEX ix_offers_pending_expires
    ON dispatch_offers (expires_at)
    WHERE status = 'PENDING';

CREATE INDEX ix_trips_commuter_cursor
    ON trips (commuter_id, created_at DESC, id DESC);

CREATE INDEX ix_trips_driver_cursor
    ON trips (driver_id, created_at DESC, id DESC)
    WHERE driver_id IS NOT NULL;

CREATE INDEX ix_telemetry_trip_time
    ON trip_telemetry_points (trip_id, recorded_at ASC);

CREATE INDEX ix_telemetry_recorded_at
    ON trip_telemetry_points (recorded_at);

CREATE INDEX ix_idempotency_expires
    ON idempotency_keys (expires_at);
