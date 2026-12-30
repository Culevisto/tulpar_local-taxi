ALTER TABLE trip_share_tokens
    ADD COLUMN IF NOT EXISTS token_encrypted TEXT;

ALTER TABLE staff_users
    ADD COLUMN IF NOT EXISTS must_change_password BOOLEAN NOT NULL DEFAULT FALSE;
