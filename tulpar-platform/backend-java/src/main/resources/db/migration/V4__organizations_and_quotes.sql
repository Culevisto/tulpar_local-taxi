CREATE TABLE organizations (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name VARCHAR(160) NOT NULL,
    tax_id VARCHAR(32) UNIQUE,
    billing_email VARCHAR(160) NOT NULL,
    contact_phone VARCHAR(16),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE organization_members (
    organization_id UUID NOT NULL REFERENCES organizations(id),
    user_id UUID NOT NULL REFERENCES users(id),
    added_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (organization_id, user_id),
    UNIQUE (user_id)
);

CREATE TABLE price_quotes (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    commuter_id UUID NOT NULL REFERENCES users(id),
    organization_id UUID REFERENCES organizations(id),
    order_type VARCHAR(16) NOT NULL CHECK (order_type IN ('SINGLE', 'B2B_BATCH')),
    car_class VARCHAR(16) NOT NULL CHECK (car_class IN ('ECONOMY', 'COMFORT', 'BUSINESS', 'MINIVAN')),
    women_only BOOLEAN NOT NULL DEFAULT FALSE,
    pricing_version VARCHAR(24) NOT NULL,
    traffic_source VARCHAR(24) NOT NULL CHECK (traffic_source IN ('TOMTOM_LIVE', 'HISTORICAL_PROFILE', 'SYNTHETIC_FALLBACK')),
    congestion_level VARCHAR(16) NOT NULL CHECK (congestion_level IN ('FREE_FLOW', 'MODERATE', 'HEAVY', 'SEVERE')),
    congestion_ratio REAL NOT NULL,
    distance_meters INT NOT NULL,
    free_flow_duration_s INT NOT NULL,
    traffic_duration_s INT NOT NULL,
    route_polyline TEXT NOT NULL,
    total_amount_minor BIGINT NOT NULL CHECK (total_amount_minor > 0),
    breakdown_json JSONB NOT NULL,
    stops_snapshot_json JSONB NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    consumed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX ix_price_quotes_commuter ON price_quotes (commuter_id, created_at DESC);
