CREATE EXTENSION IF NOT EXISTS postgis;
CREATE EXTENSION IF NOT EXISTS pgcrypto;

CREATE TABLE system_settings (
    key VARCHAR(64) PRIMARY KEY,
    value_json JSONB NOT NULL,
    updated_by_staff_id UUID,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

INSERT INTO system_settings (key, value_json) VALUES
    ('commission_rate_bps', '300'::jsonb),
    ('dispatch_offer_timeout_s', '20'::jsonb),
    ('quote_ttl_s', '300'::jsonb),
    ('allowed_kg_prefixes', '["220","221","222","223","224","225","226","227","500","501","502","503","504","505","507","508","509","550","551","552","553","554","555","556","557","558","559","700","701","702","703","704","705","706","707","708","709","755","770","771","772","773","774","775","776","777","778","779","990","995","997","998","999"]'::jsonb);
