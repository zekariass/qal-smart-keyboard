-- Guest trial tiers (ADR 0008 amendment 2026-12-30, owner decision): POST /auth/guest never refuses a guest because
-- of Play Integrity. A guest with a valid verdict is VERIFIED, every other guest is BASIC (Play Integrity not set up,
-- no Google Play services, a sideloaded build, a failed verdict). The daily free credits depend on the tier; abuse is
-- bounded by a per-connection limit on new BASIC guests and by a daily pool shared by all guests.

-- The tier of a guest, fixed at creation. NULL (accounts that are not guests) counts as VERIFIED for a guest row,
-- which is what every guest created before this migration was (they all needed a valid verdict).
ALTER TABLE users ADD COLUMN guest_trial_tier VARCHAR(16)
    CONSTRAINT ck_users_guest_trial_tier CHECK (guest_trial_tier IS NULL OR guest_trial_tier IN ('VERIFIED', 'BASIC'));
-- A BASIC guest created over the per-connection limit of its day: no free credits on the market day it was created
-- (it gets the BASIC grant from the next day on).
ALTER TABLE users ADD COLUMN guest_trial_connection_limited BOOLEAN NOT NULL DEFAULT FALSE;

UPDATE users SET guest_trial_tier = 'VERIFIED' WHERE account_type = 'GUEST' AND guest_trial_tier IS NULL;

-- The owner's numbers (admin console "Guest trial"; usage module). Exactly one row.
CREATE TABLE guest_trial_settings (
    id                          SMALLINT PRIMARY KEY DEFAULT 1 CONSTRAINT ck_guest_trial_settings_single CHECK (id = 1),
    -- free credits per market day for a VERIFIED guest (0: none)
    verified_daily_credits      NUMERIC(18, 6) NOT NULL CHECK (verified_daily_credits >= 0),
    -- free credits per market day for a BASIC guest (0: none)
    basic_daily_credits         NUMERIC(18, 6) NOT NULL CHECK (basic_daily_credits >= 0),
    -- new BASIC guests per internet connection (client IP, never stored: a keyed daily hash) and UTC day that still get
    -- free credits on their first day; later ones get none that day
    basic_guests_per_connection INTEGER NOT NULL CHECK (basic_guests_per_connection >= 1),
    -- free credits granted to all guests together per market day (0: guests get no free credits)
    daily_pool_credits          NUMERIC(18, 6) NOT NULL CHECK (daily_pool_credits >= 0),
    revision                    INTEGER NOT NULL DEFAULT 1 CHECK (revision >= 1),
    updated_by_user_id          UUID REFERENCES users (id) ON DELETE SET NULL,
    updated_at                  TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

INSERT INTO guest_trial_settings (id, verified_daily_credits, basic_daily_credits, basic_guests_per_connection,
                                  daily_pool_credits)
VALUES (1, 5, 2, 10, 2000);

-- Free credits granted to guests per market day (the daily pool). One row per day, kept as a small history.
CREATE TABLE guest_trial_pool_days (
    pool_day        DATE PRIMARY KEY,
    granted_credits NUMERIC(18, 6) NOT NULL DEFAULT 0 CHECK (granted_credits >= 0),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- New BASIC guests per connection and UTC day (identity module). connection_hash is hex HMAC-SHA-256 of the day and the
-- client IP under a server key: the IP itself is never stored (ADR 0045). Rows older than yesterday are deleted on
-- the next guest creation.
CREATE TABLE guest_connection_daily_counts (
    count_day       DATE NOT NULL,
    connection_hash CHAR(64) NOT NULL,
    basic_guests    INTEGER NOT NULL CHECK (basic_guests >= 1),
    PRIMARY KEY (count_day, connection_hash)
);
