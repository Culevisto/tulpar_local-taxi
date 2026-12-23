CREATE TABLE driver_profiles (
    user_id UUID PRIMARY KEY REFERENCES users(id),
    verification_status VARCHAR(24) NOT NULL DEFAULT 'UNSUBMITTED'
        CHECK (verification_status IN ('UNSUBMITTED', 'PENDING_VERIFICATION', 'VERIFIED', 'REJECTED', 'SUSPENDED')),
    rejection_reason TEXT,
    license_number VARCHAR(64),
    women_verified BOOLEAN NOT NULL DEFAULT FALSE,
    is_online BOOLEAN NOT NULL DEFAULT FALSE,
    last_location GEOGRAPHY(Point, 4326),
    last_heading REAL,
    last_speed_kmh REAL,
    last_location_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (NOT (is_online AND verification_status <> 'VERIFIED'))
) WITH (fillfactor = 70);

CREATE TABLE vehicles (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    driver_user_id UUID NOT NULL UNIQUE REFERENCES driver_profiles(user_id),
    make VARCHAR(60) NOT NULL,
    model VARCHAR(60) NOT NULL,
    year SMALLINT NOT NULL,
    color VARCHAR(40) NOT NULL,
    plate_number VARCHAR(32) NOT NULL UNIQUE,
    car_class VARCHAR(16) NOT NULL CHECK (car_class IN ('ECONOMY', 'COMFORT', 'BUSINESS', 'MINIVAN')),
    approved BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE entry_points (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name_en VARCHAR(160) NOT NULL,
    name_ky VARCHAR(160) NOT NULL,
    address VARCHAR(240) NOT NULL,
    location GEOGRAPHY(Point, 4326) NOT NULL,
    barrier_code VARCHAR(32),
    driver_instructions_en TEXT,
    driver_instructions_ky TEXT,
    deleted_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX ix_drivers_online_geo
    ON driver_profiles USING GIST (last_location)
    WHERE is_online = TRUE AND verification_status = 'VERIFIED';

CREATE INDEX ix_entry_points_active_geo
    ON entry_points USING GIST (location)
    WHERE deleted_at IS NULL;
