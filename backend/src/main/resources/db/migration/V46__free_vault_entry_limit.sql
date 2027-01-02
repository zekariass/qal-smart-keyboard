-- The password vault is a Premium feature with a free allowance (owner decision 2027-01-02): accounts without
-- PASSWORD_VAULT_UNLIMITED may hold a limited number of vault entries, 3 by default, edited in the admin console. The
-- server sees ciphertext only, so logins and secure notes count alike. Entries over the limit (a lowered limit, an
-- expired plan) are never deleted or locked: only adding more is refused.

INSERT INTO feature_catalog
    (feature_code, display_name, category, metering_unit, is_entitlement_gated, credit_cost_per_unit, release_phase, description)
VALUES
    ('PASSWORD_VAULT_UNLIMITED', 'Unlimited saved passwords', 'PLATFORM', 'NONE', TRUE, 0, 'P2',
     'No limit on password vault entries; without it the free limit of password_vault_settings applies.')
ON CONFLICT (feature_code) DO NOTHING;

WITH enabled_seed (plan_code, feature_code, included_units, reset_period) AS (
    VALUES
    ('PREMIUM', 'PASSWORD_VAULT_UNLIMITED', NULL::BIGINT, 'NONE')
)
INSERT INTO plan_entitlements
    (plan_id, feature_code, metering_unit, is_entitlement_gated, access_enabled, included_units, reset_period, configuration)
SELECT p.id, f.feature_code, f.metering_unit, TRUE, TRUE, e.included_units, e.reset_period,
       jsonb_build_object('quotaPolicyVersion', 'TIME_BASED_V3', 'requiresServerEnforcement', TRUE)
FROM enabled_seed e
JOIN subscription_plans p ON p.plan_code = e.plan_code
JOIN feature_catalog f ON f.feature_code = e.feature_code
ON CONFLICT (plan_id, feature_code) DO NOTHING;

-- Explicit "disabled" rows for every other plan (same rule as V1 and V18).
INSERT INTO plan_entitlements
    (plan_id, feature_code, metering_unit, is_entitlement_gated, access_enabled, included_units, reset_period, configuration)
SELECT p.id, f.feature_code, f.metering_unit, TRUE, FALSE, NULL, 'NONE',
       jsonb_build_object('quotaPolicyVersion', 'TIME_BASED_V3', 'requiresServerEnforcement', TRUE)
FROM subscription_plans p
CROSS JOIN feature_catalog f
WHERE f.feature_code = 'PASSWORD_VAULT_UNLIMITED'
ON CONFLICT (plan_id, feature_code) DO NOTHING;

-- The owner's number (admin console "Password vault"). Exactly one row.
CREATE TABLE password_vault_settings (
    id                  SMALLINT PRIMARY KEY DEFAULT 1 CONSTRAINT ck_password_vault_settings_single CHECK (id = 1),
    -- vault entries an account without PASSWORD_VAULT_UNLIMITED may hold (0: none)
    free_entry_limit    INTEGER NOT NULL CHECK (free_entry_limit BETWEEN 0 AND 100000),
    revision            INTEGER NOT NULL DEFAULT 1 CHECK (revision >= 1),
    updated_by_user_id  UUID REFERENCES users (id) ON DELETE SET NULL,
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

INSERT INTO password_vault_settings (id, free_entry_limit) VALUES (1, 3);
