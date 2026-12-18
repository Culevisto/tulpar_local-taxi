CREATE TABLE payments (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    trip_id UUID NOT NULL UNIQUE REFERENCES trips(id),
    method VARCHAR(24) NOT NULL CHECK (method IN ('CASH', 'MOCK_QR', 'ORGANIZATION_INVOICE')),
    status VARCHAR(16) NOT NULL CHECK (status IN ('PENDING', 'PAID', 'FAILED', 'REFUNDED')),
    amount_minor BIGINT NOT NULL CHECK (amount_minor > 0),
    currency VARCHAR(3) NOT NULL DEFAULT 'KGS',
    provider_ref VARCHAR(128),
    qr_payload TEXT,
    expires_at TIMESTAMPTZ,
    paid_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE driver_ledger_entries (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    driver_id UUID NOT NULL REFERENCES driver_profiles(user_id),
    trip_id UUID REFERENCES trips(id),
    entry_type VARCHAR(32) NOT NULL
        CHECK (entry_type IN ('CASH_COMMISSION_DEBIT', 'QR_TRIP_CREDIT', 'B2B_TRIP_CREDIT', 'MANUAL_ADJUSTMENT')),
    amount_minor BIGINT NOT NULL,
    commission_rate_bps INT NOT NULL CHECK (commission_rate_bps BETWEEN 0 AND 10000),
    trip_fare_minor BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE organization_invoices (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id UUID NOT NULL REFERENCES organizations(id),
    trip_id UUID NOT NULL UNIQUE REFERENCES trips(id),
    amount_minor BIGINT NOT NULL CHECK (amount_minor > 0),
    status VARCHAR(16) NOT NULL DEFAULT 'UNPAID' CHECK (status IN ('UNPAID', 'PAID', 'VOID')),
    billed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX ix_ledger_driver_cursor
    ON driver_ledger_entries (driver_id, created_at DESC, id DESC);

CREATE INDEX ix_org_invoices_org
    ON organization_invoices (organization_id, billed_at DESC);
