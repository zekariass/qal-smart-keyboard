-- Rewarded advertising, backend-configurable themes and theme entitlements.
-- Everything is disabled by default: turning the feature on is an operator decision that also needs real
-- AdMob application/ad-unit ids in the native app and AdMob console. The seeded Google test ad-unit profile is
-- inactive and exists only so an administrator can see the expected mapping shape.

BEGIN;

-- Credits earned through verified rewarded ads are first-class credit lots/ledger rows (the same wallet as
-- purchases and grants), so reporting can distinguish their source without a parallel wallet.
ALTER TABLE ai_credit_lots DROP CONSTRAINT IF EXISTS ai_credit_lots_lot_source_check;
ALTER TABLE ai_credit_lots ADD CONSTRAINT ai_credit_lots_lot_source_check
    CHECK (lot_source IN ('PURCHASE', 'GRANT', 'PROMOTION', 'REFUND', 'ADJUSTMENT', 'REWARDED_AD'));

ALTER TABLE ai_credit_transactions DROP CONSTRAINT IF EXISTS ai_credit_transactions_transaction_type_check;
ALTER TABLE ai_credit_transactions ADD CONSTRAINT ai_credit_transactions_transaction_type_check
    CHECK (transaction_type IN ('PURCHASE', 'GRANT', 'CONSUMPTION', 'REFUND', 'EXPIRY', 'ADJUSTMENT', 'REVERSAL', 'REWARDED_AD'));
ALTER TABLE ai_credit_transactions DROP CONSTRAINT IF EXISTS ck_credit_tx_sign;
ALTER TABLE ai_credit_transactions ADD CONSTRAINT ck_credit_tx_sign CHECK (
    (transaction_type IN ('PURCHASE', 'GRANT', 'REFUND', 'REWARDED_AD') AND delta_units > 0)
    OR (transaction_type IN ('CONSUMPTION', 'EXPIRY', 'REVERSAL') AND delta_units < 0)
    OR transaction_type = 'ADJUSTMENT'
);

-- ---------------------------------------------------------------------------
-- Advertising configuration and geographic credit-reward rules
-- ---------------------------------------------------------------------------

CREATE TABLE admob_ad_unit_profiles (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    profile_code        VARCHAR(60) NOT NULL UNIQUE
                        CHECK (profile_code ~ '^[A-Z][A-Z0-9_]{1,59}$'),
    platform            VARCHAR(20) NOT NULL CHECK (platform IN ('ANDROID', 'IOS')),
    ad_unit_id          VARCHAR(160) NOT NULL,
    environment         VARCHAR(20) NOT NULL DEFAULT 'TEST' CHECK (environment IN ('TEST', 'PRODUCTION')),
    expected_reward_item VARCHAR(80) NOT NULL CHECK (length(expected_reward_item) BETWEEN 1 AND 80),
    expected_reward_amount INTEGER NOT NULL CHECK (expected_reward_amount > 0),
    profile_status      VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' CHECK (profile_status IN ('ACTIVE', 'INACTIVE')),
    min_app_version     VARCHAR(20),
    notes               VARCHAR(500),
    created_by_user_id  UUID REFERENCES users(id) ON DELETE SET NULL,
    updated_by_user_id  UUID REFERENCES users(id) ON DELETE SET NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT ux_admob_profile_platform_unit UNIQUE (platform, ad_unit_id, environment)
);

CREATE TABLE advertising_settings (
    singleton           BOOLEAN PRIMARY KEY DEFAULT TRUE CHECK (singleton = TRUE),
    ads_enabled         BOOLEAN NOT NULL DEFAULT FALSE,
    rewarded_ads_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    credit_rewards_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    theme_rewards_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    android_enabled     BOOLEAN NOT NULL DEFAULT FALSE,
    premium_theme_access_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    updated_by_user_id  UUID REFERENCES users(id) ON DELETE SET NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

INSERT INTO advertising_settings (singleton) VALUES (TRUE) ON CONFLICT DO NOTHING;

CREATE TABLE advertising_placements (
    placement_code      VARCHAR(40) PRIMARY KEY
                        CHECK (placement_code IN ('REWARDED_CREDITS', 'REWARDED_THEME')),
    reward_type         VARCHAR(20) NOT NULL CHECK (reward_type IN ('CREDITS', 'THEME')),
    enabled             BOOLEAN NOT NULL DEFAULT FALSE,
    platform            VARCHAR(20) NOT NULL DEFAULT 'ANDROID' CHECK (platform IN ('ANDROID', 'IOS')),
    default_ad_unit_profile_id UUID REFERENCES admob_ad_unit_profiles(id) ON DELETE RESTRICT,
    daily_limit         INTEGER NOT NULL DEFAULT 5 CHECK (daily_limit >= 0),
    cooldown_seconds    INTEGER NOT NULL DEFAULT 300 CHECK (cooldown_seconds >= 0),
    eligibility         JSONB NOT NULL DEFAULT '{}'::jsonb,
    min_app_version     VARCHAR(20),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

INSERT INTO advertising_placements
    (placement_code, reward_type, enabled, platform, daily_limit, cooldown_seconds)
VALUES
    ('REWARDED_CREDITS', 'CREDITS', FALSE, 'ANDROID', 5, 300),
    ('REWARDED_THEME', 'THEME', FALSE, 'ANDROID', 3, 300)
ON CONFLICT (placement_code) DO NOTHING;

CREATE TABLE reward_regions (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    region_code         VARCHAR(60) NOT NULL UNIQUE
                        CHECK (region_code ~ '^[A-Z][A-Z0-9_]{1,59}$'),
    display_name        VARCHAR(120) NOT NULL,
    active              BOOLEAN NOT NULL DEFAULT TRUE,
    priority            INTEGER NOT NULL DEFAULT 0,
    created_by_user_id  UUID REFERENCES users(id) ON DELETE SET NULL,
    updated_by_user_id  UUID REFERENCES users(id) ON DELETE SET NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- A country belongs to at most one region. This removes ambiguous resolution by construction; reassignment is
-- explicit in the admin API.
CREATE TABLE reward_region_countries (
    region_id           UUID NOT NULL REFERENCES reward_regions(id) ON DELETE CASCADE,
    country_code        CHAR(2) NOT NULL CHECK (country_code ~ '^[A-Z]{2}$'),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (region_id, country_code),
    CONSTRAINT ux_reward_country_one_region UNIQUE (country_code)
);

CREATE TABLE advertising_reward_rules (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    scope_type          VARCHAR(20) NOT NULL CHECK (scope_type IN ('GLOBAL', 'COUNTRY', 'REGION')),
    country_code        CHAR(2) CHECK (country_code IS NULL OR country_code ~ '^[A-Z]{2}$'),
    region_id           UUID REFERENCES reward_regions(id) ON DELETE CASCADE,
    credits             INTEGER NOT NULL CHECK (credits > 0),
    daily_limit         INTEGER NOT NULL CHECK (daily_limit >= 0),
    cooldown_seconds    INTEGER NOT NULL CHECK (cooldown_seconds >= 0),
    active              BOOLEAN NOT NULL DEFAULT TRUE,
    ad_unit_profile_id  UUID NOT NULL REFERENCES admob_ad_unit_profiles(id) ON DELETE RESTRICT,
    created_by_user_id  UUID REFERENCES users(id) ON DELETE SET NULL,
    updated_by_user_id  UUID REFERENCES users(id) ON DELETE SET NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_reward_rule_scope CHECK (
        (scope_type = 'GLOBAL' AND country_code IS NULL AND region_id IS NULL)
        OR (scope_type = 'COUNTRY' AND country_code IS NOT NULL AND region_id IS NULL)
        OR (scope_type = 'REGION' AND country_code IS NULL AND region_id IS NOT NULL)
    )
);

CREATE UNIQUE INDEX ux_reward_rule_global ON advertising_reward_rules (scope_type) WHERE scope_type = 'GLOBAL';
CREATE UNIQUE INDEX ux_reward_rule_country ON advertising_reward_rules (country_code) WHERE scope_type = 'COUNTRY';
CREATE UNIQUE INDEX ux_reward_rule_region ON advertising_reward_rules (region_id) WHERE scope_type = 'REGION';

-- Safe development placeholder: Google's public rewarded test unit, inactive until an administrator consciously
-- turns it on. Production units are separate rows (environment PRODUCTION).
INSERT INTO admob_ad_unit_profiles
    (profile_code, platform, ad_unit_id, environment, expected_reward_item, expected_reward_amount, profile_status, notes)
VALUES
    ('GOOGLE_TEST_REWARDED', 'ANDROID', 'ca-app-pub-3940256099942544/5224354917', 'TEST', 'credits', 1, 'INACTIVE',
     'Google public rewarded test unit. Never use in production.')
ON CONFLICT (profile_code) DO NOTHING;

INSERT INTO advertising_reward_rules
    (scope_type, credits, daily_limit, cooldown_seconds, active, ad_unit_profile_id)
SELECT 'GLOBAL', 1, 5, 300, TRUE, id FROM admob_ad_unit_profiles WHERE profile_code = 'GOOGLE_TEST_REWARDED'
ON CONFLICT DO NOTHING;

-- ---------------------------------------------------------------------------
-- Reward sessions and verified AdMob callbacks
-- ---------------------------------------------------------------------------

CREATE TABLE reward_sessions (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    verification_token_hash CHAR(64) NOT NULL UNIQUE,
    user_id             UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    placement_code      VARCHAR(40) NOT NULL REFERENCES advertising_placements(placement_code) ON DELETE RESTRICT,
    reward_type         VARCHAR(20) NOT NULL CHECK (reward_type IN ('CREDITS', 'THEME')),
    theme_id            UUID,
    theme_key           VARCHAR(40),
    country_code        CHAR(2),
    region_id           UUID REFERENCES reward_regions(id) ON DELETE SET NULL,
    reward_credits      INTEGER CHECK (reward_credits IS NULL OR reward_credits > 0),
    reward_permanent    BOOLEAN,
    reward_duration_seconds INTEGER CHECK (reward_duration_seconds IS NULL OR reward_duration_seconds > 0),
    ad_unit_profile_id  UUID NOT NULL REFERENCES admob_ad_unit_profiles(id) ON DELETE RESTRICT,
    ad_unit_id          VARCHAR(160) NOT NULL,
    expected_reward_item VARCHAR(80) NOT NULL,
    expected_reward_amount INTEGER NOT NULL,
    policy_snapshot     JSONB NOT NULL,
    session_status      VARCHAR(20) NOT NULL DEFAULT 'PENDING'
                        CHECK (session_status IN ('PENDING', 'VERIFIED', 'REWARDED', 'EXPIRED', 'FAILED')),
    failure_reason      VARCHAR(120),
    expires_at          TIMESTAMPTZ NOT NULL,
    verified_at         TIMESTAMPTZ,
    rewarded_at         TIMESTAMPTZ,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_reward_session_shape CHECK (
        (reward_type = 'CREDITS' AND reward_credits IS NOT NULL AND theme_id IS NULL AND theme_key IS NULL)
        OR (reward_type = 'THEME' AND reward_credits IS NULL AND theme_id IS NOT NULL AND theme_key IS NOT NULL
            AND reward_permanent IS NOT NULL)
    ),
    CONSTRAINT ck_reward_session_expiry CHECK (expires_at > created_at)
);

CREATE INDEX ix_reward_sessions_user_placement_created
    ON reward_sessions (user_id, placement_code, created_at DESC);
CREATE INDEX ix_reward_sessions_status_expiry
    ON reward_sessions (session_status, expires_at) WHERE session_status IN ('PENDING', 'VERIFIED');
CREATE INDEX ix_reward_sessions_user_theme
    ON reward_sessions (user_id, theme_id, created_at DESC) WHERE theme_id IS NOT NULL;

CREATE TABLE admob_ssv_transactions (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    transaction_id      VARCHAR(128) NOT NULL UNIQUE,
    reward_session_id   UUID REFERENCES reward_sessions(id) ON DELETE SET NULL,
    ad_network          VARCHAR(80),
    ad_unit_id          VARCHAR(160),
    reward_item         VARCHAR(80),
    reward_amount       INTEGER,
    key_id              BIGINT,
    custom_data_hash    CHAR(64),
    callback_timestamp  TIMESTAMPTZ,
    verification_status VARCHAR(20) NOT NULL
                        CHECK (verification_status IN ('VERIFIED', 'REJECTED', 'DUPLICATE')),
    failure_reason      VARCHAR(160),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX ix_admob_ssv_created ON admob_ssv_transactions (created_at DESC);
CREATE INDEX ix_admob_ssv_session ON admob_ssv_transactions (reward_session_id) WHERE reward_session_id IS NOT NULL;

-- ---------------------------------------------------------------------------
-- Backend-managed themes and user entitlements
-- ---------------------------------------------------------------------------

CREATE TABLE themes (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    theme_key           VARCHAR(40) NOT NULL UNIQUE
                        CHECK (theme_key ~ '^[a-z][a-z0-9_]{0,39}$'),
    display_name        VARCHAR(120) NOT NULL,
    description         TEXT,
    preview_image_url   VARCHAR(1000),
    manifest            JSONB NOT NULL,
    manifest_version    INTEGER NOT NULL DEFAULT 1 CHECK (manifest_version > 0),
    display_order       INTEGER NOT NULL DEFAULT 100,
    supported_languages TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[],
    supported_layouts   TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[],
    access_type         VARCHAR(20) NOT NULL CHECK (access_type IN ('FREE', 'PREMIUM', 'REWARDED_AD')),
    publication_status  VARCHAR(20) NOT NULL DEFAULT 'DRAFT'
                        CHECK (publication_status IN ('DRAFT', 'PUBLISHED', 'UNPUBLISHED', 'ARCHIVED')),
    published_at        TIMESTAMPTZ,
    created_by_user_id  UUID REFERENCES users(id) ON DELETE SET NULL,
    updated_by_user_id  UUID REFERENCES users(id) ON DELETE SET NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX ix_published_themes ON themes (display_order, theme_key) WHERE publication_status = 'PUBLISHED';

CREATE TABLE theme_reward_configs (
    theme_id            UUID PRIMARY KEY REFERENCES themes(id) ON DELETE CASCADE,
    enabled             BOOLEAN NOT NULL DEFAULT FALSE,
    ad_unit_profile_id  UUID REFERENCES admob_ad_unit_profiles(id) ON DELETE RESTRICT,
    reward_duration_type VARCHAR(20) NOT NULL DEFAULT 'TEMPORARY'
                        CHECK (reward_duration_type IN ('PERMANENT', 'TEMPORARY')),
    duration_seconds    INTEGER CHECK (duration_seconds IS NULL OR duration_seconds > 0),
    repeat_activation   BOOLEAN NOT NULL DEFAULT TRUE,
    daily_limit         INTEGER NOT NULL DEFAULT 1 CHECK (daily_limit >= 0),
    cooldown_seconds    INTEGER NOT NULL DEFAULT 300 CHECK (cooldown_seconds >= 0),
    eligibility         JSONB NOT NULL DEFAULT '{}'::jsonb,
    active              BOOLEAN NOT NULL DEFAULT TRUE,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_theme_reward_duration CHECK (
        (reward_duration_type = 'PERMANENT' AND duration_seconds IS NULL)
        OR (reward_duration_type = 'TEMPORARY' AND duration_seconds IS NOT NULL)
    )
);

ALTER TABLE reward_sessions
    ADD CONSTRAINT fk_reward_sessions_theme FOREIGN KEY (theme_id) REFERENCES themes(id) ON DELETE RESTRICT;

CREATE TABLE user_theme_entitlements (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id             UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    theme_id            UUID NOT NULL REFERENCES themes(id) ON DELETE RESTRICT,
    unlock_source       VARCHAR(30) NOT NULL CHECK (unlock_source IN ('FREE', 'PREMIUM_SUBSCRIPTION', 'REWARDED_AD')),
    unlocked_at         TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    activation_starts_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at          TIMESTAMPTZ,
    reward_session_id   UUID REFERENCES reward_sessions(id) ON DELETE SET NULL,
    entitlement_status  VARCHAR(20) NOT NULL DEFAULT 'ACTIVE'
                        CHECK (entitlement_status IN ('ACTIVE', 'EXPIRED', 'REVOKED')),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_theme_entitlement_window CHECK (expires_at IS NULL OR expires_at > activation_starts_at)
);

-- A permanent rewarded unlock is idempotent per user/theme. Temporary rows may recur, but the service serialises
-- activation per user/theme and refuses overlap unless repeat activation is configured.
CREATE UNIQUE INDEX ux_theme_permanent_entitlement
    ON user_theme_entitlements (user_id, theme_id)
    WHERE expires_at IS NULL AND entitlement_status = 'ACTIVE';
CREATE INDEX ix_theme_entitlements_user
    ON user_theme_entitlements (user_id, entitlement_status, expires_at);
CREATE UNIQUE INDEX ux_theme_entitlement_reward_session
    ON user_theme_entitlements (reward_session_id) WHERE reward_session_id IS NOT NULL;

-- The built-in catalogue becomes backend-manageable metadata. Its manifests use the remote visual-token format
-- (schemaVersion 1), so administrators can clone/edit them without an app release.
INSERT INTO themes (theme_key, display_name, description, manifest, display_order, access_type, publication_status, published_at)
VALUES
    ('classic_light', 'Classic Light', NULL, '{"schemaVersion":1,"tokens":{"isLight":true,"bgTop":"FFE4E5EA","bgBottom":"FFE4E5EA","key":"FFFFFFFF","special":"FFC9CBD3","pressed":"FFA9ABB5","accent":"FF2E7D32","onAccent":"FFFFFFFF","accentText":"FF2E7D32","keyText":"FF1B1B1F","specialText":"FF1B1B1F","hintText":"FF4F505A","border":"00000000","borderWidthDp":0,"shadow":"00000000","shadowDyDp":0,"cornerRadiusDp":6.0,"stripBg":"FFE4E5EA","stripText":"FF1B1B1F","stripDivider":"FFC9CBD3","warn":"FF8A5100","popupBg":"FFFFFFFF","popupText":"FF1B1B1F","popupBorder":"FFA9ABB5"}}'::jsonb, 1, 'FREE', 'PUBLISHED', NOW()),
    ('classic_dark', 'Classic Dark', NULL, '{"schemaVersion":1,"tokens":{"isLight":false,"bgTop":"FF1B1B1F","bgBottom":"FF1B1B1F","key":"FF3A3B40","special":"FF2A2B30","pressed":"FF5A5C66","accent":"FF2E7D32","onAccent":"FFFFFFFF","accentText":"FF66BB6A","keyText":"FFF1F1F4","specialText":"FFF1F1F4","hintText":"FFBEBFC6","border":"00000000","borderWidthDp":0,"shadow":"00000000","shadowDyDp":0,"cornerRadiusDp":6.0,"stripBg":"FF1B1B1F","stripText":"FFF1F1F4","stripDivider":"FF2A2B30","warn":"FFFFB74D","popupBg":"FF3A3B40","popupText":"FFF1F1F4","popupBorder":"FF5A5C66"}}'::jsonb, 2, 'FREE', 'PUBLISHED', NOW()),
    ('minimal_white', 'Minimal White', NULL, '{"schemaVersion":1,"tokens":{"isLight":true,"bgTop":"FFFFFFFF","bgBottom":"FFFFFFFF","key":"FFFFFFFF","special":"FFF1F2F4","pressed":"FFDADCE0","accent":"FF202124","onAccent":"FFFFFFFF","accentText":"FF202124","keyText":"FF202124","specialText":"FF202124","hintText":"FF5F6368","border":"FFDADCE0","borderWidthDp":1,"shadow":"00000000","shadowDyDp":0,"cornerRadiusDp":8.0,"stripBg":"FFFFFFFF","stripText":"FF202124","stripDivider":"FFF1F2F4","warn":"FF8A5100","popupBg":"FFFFFFFF","popupText":"FF202124","popupBorder":"FFDADCE0"}}'::jsonb, 3, 'FREE', 'PUBLISHED', NOW()),
    ('midnight', 'Midnight', NULL, '{"schemaVersion":1,"tokens":{"isLight":false,"bgTop":"FF0F1626","bgBottom":"FF0F1626","key":"FF222D45","special":"FF18213A","pressed":"FF3A4A70","accent":"FF5B8DEF","onAccent":"FF000000","accentText":"FF8AB4FF","keyText":"FFE8EEFB","specialText":"FFE8EEFB","hintText":"FF9FB0D0","border":"00000000","borderWidthDp":0,"shadow":"55000000","shadowDyDp":1,"cornerRadiusDp":7.0,"stripBg":"FF0F1626","stripText":"FFE8EEFB","stripDivider":"FF18213A","warn":"FFFFB74D","popupBg":"FF222D45","popupText":"FFE8EEFB","popupBorder":"FF3A4A70"}}'::jsonb, 4, 'FREE', 'PUBLISHED', NOW()),
    ('forest_green', 'Forest Green', NULL, '{"schemaVersion":1,"tokens":{"isLight":false,"bgTop":"FF15251B","bgBottom":"FF15251B","key":"FF24402F","special":"FF1A3024","pressed":"FF3B6249","accent":"FF43A047","onAccent":"FF000000","accentText":"FF81C784","keyText":"FFEAF5EC","specialText":"FFEAF5EC","hintText":"FFA3C4AB","border":"00000000","borderWidthDp":0,"shadow":"55000000","shadowDyDp":1,"cornerRadiusDp":7.0,"stripBg":"FF15251B","stripText":"FFEAF5EC","stripDivider":"FF1A3024","warn":"FFFFB74D","popupBg":"FF24402F","popupText":"FFEAF5EC","popupBorder":"FF3B6249"}}'::jsonb, 5, 'FREE', 'PUBLISHED', NOW()),
    ('ocean_blue', 'Ocean Blue', NULL, '{"schemaVersion":1,"tokens":{"isLight":true,"bgTop":"FFD6E6F5","bgBottom":"FFD6E6F5","key":"FFFFFFFF","special":"FFB7D0EA","pressed":"FF93B6D9","accent":"FF1565C0","onAccent":"FFFFFFFF","accentText":"FF1565C0","keyText":"FF0D2A45","specialText":"FF0D2A45","hintText":"FF3F5F80","border":"00000000","borderWidthDp":0,"shadow":"551A3A5C","shadowDyDp":1,"cornerRadiusDp":7.0,"stripBg":"FFD6E6F5","stripText":"FF0D2A45","stripDivider":"FFB7D0EA","warn":"FF8A5100","popupBg":"FFFFFFFF","popupText":"FF0D2A45","popupBorder":"FF93B6D9"}}'::jsonb, 6, 'FREE', 'PUBLISHED', NOW()),
    ('lavender', 'Lavender', NULL, '{"schemaVersion":1,"tokens":{"isLight":true,"bgTop":"FFE6E1F4","bgBottom":"FFE6E1F4","key":"FFFFFFFF","special":"FFCDC5E8","pressed":"FFB2A7DC","accent":"FF5E35B1","onAccent":"FFFFFFFF","accentText":"FF5E35B1","keyText":"FF2A2145","specialText":"FF2A2145","hintText":"FF5A4F7E","border":"00000000","borderWidthDp":0,"shadow":"553A2E66","shadowDyDp":1,"cornerRadiusDp":7.0,"stripBg":"FFE6E1F4","stripText":"FF2A2145","stripDivider":"FFCDC5E8","warn":"FF8A5100","popupBg":"FFFFFFFF","popupText":"FF2A2145","popupBorder":"FFB2A7DC"}}'::jsonb, 7, 'FREE', 'PUBLISHED', NOW()),
    ('soft_pink', 'Soft Pink', NULL, '{"schemaVersion":1,"tokens":{"isLight":true,"bgTop":"FFF8E4EA","bgBottom":"FFF8E4EA","key":"FFFFFFFF","special":"FFEFC8D4","pressed":"FFE3A9BC","accent":"FFAD1457","onAccent":"FFFFFFFF","accentText":"FFAD1457","keyText":"FF3D1A27","specialText":"FF3D1A27","hintText":"FF7A4A5B","border":"00000000","borderWidthDp":0,"shadow":"556B2A42","shadowDyDp":1,"cornerRadiusDp":7.0,"stripBg":"FFF8E4EA","stripText":"FF3D1A27","stripDivider":"FFEFC8D4","warn":"FF8A5100","popupBg":"FFFFFFFF","popupText":"FF3D1A27","popupBorder":"FFE3A9BC"}}'::jsonb, 8, 'FREE', 'PUBLISHED', NOW()),
    ('premium_purple', 'Premium Purple', NULL, '{"schemaVersion":1,"tokens":{"isLight":false,"bgTop":"FF1E1033","bgBottom":"FF2D1654","key":"FF3D2766","special":"FF2A1B4A","pressed":"FF5C3F99","accent":"FF9C6BFF","onAccent":"FF000000","accentText":"FFC3A6FF","keyText":"FFF3ECFF","specialText":"FFF3ECFF","hintText":"FFBBA8E0","border":"FF5A3E93","borderWidthDp":1,"shadow":"550B0418","shadowDyDp":1,"cornerRadiusDp":8.0,"stripBg":"FF1E1033","stripText":"FFF3ECFF","stripDivider":"FF2A1B4A","warn":"FFFFB74D","popupBg":"FF3D2766","popupText":"FFF3ECFF","popupBorder":"FF5C3F99"}}'::jsonb, 9, 'PREMIUM', 'PUBLISHED', NOW()),
    ('amoled_black', 'AMOLED Black', NULL, '{"schemaVersion":1,"tokens":{"isLight":false,"bgTop":"FF000000","bgBottom":"FF000000","key":"FF16161A","special":"FF0C0C0F","pressed":"FF33343C","accent":"FF00C853","onAccent":"FF000000","accentText":"FF4CE08A","keyText":"FFF5F5F7","specialText":"FFF5F5F7","hintText":"FFA0A1A8","border":"FF2A2A30","borderWidthDp":1,"shadow":"00000000","shadowDyDp":0,"cornerRadiusDp":8.0,"stripBg":"FF000000","stripText":"FFF5F5F7","stripDivider":"FF0C0C0F","warn":"FFFFB74D","popupBg":"FF16161A","popupText":"FFF5F5F7","popupBorder":"FF33343C"}}'::jsonb, 10, 'PREMIUM', 'PUBLISHED', NOW()),
    ('emerald', 'Emerald', NULL, '{"schemaVersion":1,"tokens":{"isLight":false,"bgTop":"FF062B24","bgBottom":"FF0B3D33","key":"FF12594A","special":"FF0A4036","pressed":"FF1E8069","accent":"FF2EE6A6","onAccent":"FF000000","accentText":"FF6EF0C4","keyText":"FFE9FBF5","specialText":"FFE9FBF5","hintText":"FF9ED8C6","border":"FF1E8069","borderWidthDp":1,"shadow":"55021612","shadowDyDp":1,"cornerRadiusDp":8.0,"stripBg":"FF062B24","stripText":"FFE9FBF5","stripDivider":"FF0A4036","warn":"FFFFB74D","popupBg":"FF12594A","popupText":"FFE9FBF5","popupBorder":"FF1E8069"}}'::jsonb, 11, 'PREMIUM', 'PUBLISHED', NOW()),
    ('sunset', 'Sunset', NULL, '{"schemaVersion":1,"tokens":{"isLight":false,"bgTop":"FF3A1030","bgBottom":"FF7A2A1E","key":"FF5E2440","special":"FF4A1C36","pressed":"FF8E3B3A","accent":"FFFF8A3D","onAccent":"FF000000","accentText":"FFFFB27A","keyText":"FFFFF1E8","specialText":"FFFFF1E8","hintText":"FFF0BFA6","border":"FFA44A4A","borderWidthDp":1,"shadow":"551F0818","shadowDyDp":1,"cornerRadiusDp":8.0,"stripBg":"FF3A1030","stripText":"FFFFF1E8","stripDivider":"FF4A1C36","warn":"FFFFB74D","popupBg":"FF5E2440","popupText":"FFFFF1E8","popupBorder":"FF8E3B3A"}}'::jsonb, 12, 'PREMIUM', 'PUBLISHED', NOW()),
    ('aurora', 'Aurora', NULL, '{"schemaVersion":1,"tokens":{"isLight":false,"bgTop":"FF0B1E3A","bgBottom":"FF0F4C4A","key":"FF1D3F66","special":"FF15304F","pressed":"FF2D6A8F","accent":"FF3DDC97","onAccent":"FF000000","accentText":"FF7BEBB7","keyText":"FFEAF6FF","specialText":"FFEAF6FF","hintText":"FFA7C8E0","border":"FF2F7FA0","borderWidthDp":1,"shadow":"5504101F","shadowDyDp":1,"cornerRadiusDp":8.0,"stripBg":"FF0B1E3A","stripText":"FFEAF6FF","stripDivider":"FF15304F","warn":"FFFFB74D","popupBg":"FF1D3F66","popupText":"FFEAF6FF","popupBorder":"FF2D6A8F"}}'::jsonb, 13, 'PREMIUM', 'PUBLISHED', NOW()),
    ('elegant_gold', 'Elegant Gold', NULL, '{"schemaVersion":1,"tokens":{"isLight":false,"bgTop":"FF17140F","bgBottom":"FF17140F","key":"FF2B261B","special":"FF1F1B13","pressed":"FF4A4026","accent":"FFC9A227","onAccent":"FF000000","accentText":"FFE6C65A","keyText":"FFF6EFD9","specialText":"FFF6EFD9","hintText":"FFC2B48A","border":"FF6B5A22","borderWidthDp":1,"shadow":"55000000","shadowDyDp":1,"cornerRadiusDp":8.0,"stripBg":"FF17140F","stripText":"FFF6EFD9","stripDivider":"FF1F1B13","warn":"FFFFB74D","popupBg":"FF2B261B","popupText":"FFF6EFD9","popupBorder":"FF4A4026"}}'::jsonb, 14, 'PREMIUM', 'PUBLISHED', NOW()),
    ('modern_gradient', 'Modern Gradient', NULL, '{"schemaVersion":1,"tokens":{"isLight":true,"bgTop":"FFE9EEFF","bgBottom":"FFFBE9F3","key":"FFFFFFFF","special":"FFD9DFF7","pressed":"FFB9C3EE","accent":"FF4F46E5","onAccent":"FFFFFFFF","accentText":"FF4F46E5","keyText":"FF1E1B3A","specialText":"FF1E1B3A","hintText":"FF55587A","border":"FFD5D9F2","borderWidthDp":1,"shadow":"552B2A6B","shadowDyDp":1,"cornerRadiusDp":9.0,"stripBg":"FFE9EEFF","stripText":"FF1E1B3A","stripDivider":"FFD9DFF7","warn":"FF8A5100","popupBg":"FFFFFFFF","popupText":"FF1E1B3A","popupBorder":"FFB9C3EE"}}'::jsonb, 15, 'PREMIUM', 'PUBLISHED', NOW()),
    ('graphite', 'Graphite', NULL, '{"schemaVersion":1,"tokens":{"isLight":false,"bgTop":"FF25272B","bgBottom":"FF25272B","key":"FF3B3E44","special":"FF2F3237","pressed":"FF555962","accent":"FF8A94A6","onAccent":"FF000000","accentText":"FFAEB7C6","keyText":"FFF2F3F5","specialText":"FFF2F3F5","hintText":"FFB0B4BC","border":"00000000","borderWidthDp":0,"shadow":"55101114","shadowDyDp":1,"cornerRadiusDp":6.0,"stripBg":"FF25272B","stripText":"FFF2F3F5","stripDivider":"FF2F3237","warn":"FFFFB74D","popupBg":"FF3B3E44","popupText":"FFF2F3F5","popupBorder":"FF555962"}}'::jsonb, 16, 'PREMIUM', 'PUBLISHED', NOW()),
    ('desert_sand', 'Desert Sand', NULL, '{"schemaVersion":1,"tokens":{"isLight":true,"bgTop":"FFEADFCB","bgBottom":"FFF3EBDC","key":"FFFFFBF2","special":"FFD9C9A8","pressed":"FFC4AE84","accent":"FF9A5B13","onAccent":"FFFFFFFF","accentText":"FF9A5B13","keyText":"FF33270F","specialText":"FF33270F","hintText":"FF6B5A38","border":"00000000","borderWidthDp":0,"shadow":"555A4318","shadowDyDp":1,"cornerRadiusDp":8.0,"stripBg":"FFEADFCB","stripText":"FF33270F","stripDivider":"FFD9C9A8","warn":"FF8A5100","popupBg":"FFFFFBF2","popupText":"FF33270F","popupBorder":"FFC4AE84"}}'::jsonb, 17, 'PREMIUM', 'PUBLISHED', NOW()),
    ('deep_sea', 'Deep Sea', NULL, '{"schemaVersion":1,"tokens":{"isLight":false,"bgTop":"FF052B3A","bgBottom":"FF0A4A5C","key":"FF155F75","special":"FF0E4558","pressed":"FF1D6F87","accent":"FF26C6DA","onAccent":"FF000000","accentText":"FF7EE0EC","keyText":"FFE6F8FC","specialText":"FFE6F8FC","hintText":"FFB4DEE8","border":"FF2A8AA6","borderWidthDp":1,"shadow":"55021820","shadowDyDp":1,"cornerRadiusDp":8.0,"stripBg":"FF052B3A","stripText":"FFE6F8FC","stripDivider":"FF0E4558","warn":"FFFFB74D","popupBg":"FF155F75","popupText":"FFE6F8FC","popupBorder":"FF1D6F87"}}'::jsonb, 18, 'PREMIUM', 'PUBLISHED', NOW()),
    ('berry_dusk', 'Berry Dusk', NULL, '{"schemaVersion":1,"tokens":{"isLight":false,"bgTop":"FF2A0F2B","bgBottom":"FF4A1A45","key":"FF5A2A56","special":"FF41203E","pressed":"FF7E4378","accent":"FFE05AA8","onAccent":"FF000000","accentText":"FFF095C8","keyText":"FFFCEEFA","specialText":"FFFCEEFA","hintText":"FFD9ABD2","border":"FF8A4C84","borderWidthDp":1,"shadow":"5513051A","shadowDyDp":1,"cornerRadiusDp":8.0,"stripBg":"FF2A0F2B","stripText":"FFFCEEFA","stripDivider":"FF41203E","warn":"FFFFB74D","popupBg":"FF5A2A56","popupText":"FFFCEEFA","popupBorder":"FF7E4378"}}'::jsonb, 19, 'PREMIUM', 'PUBLISHED', NOW()),
    ('mint_frost', 'Mint Frost', NULL, '{"schemaVersion":1,"tokens":{"isLight":true,"bgTop":"FFDDF3EC","bgBottom":"FFEAF7F9","key":"FFFFFFFF","special":"FFBFE3D8","pressed":"FF9CD0C1","accent":"FF00796B","onAccent":"FFFFFFFF","accentText":"FF00796B","keyText":"FF0C2E29","specialText":"FF0C2E29","hintText":"FF3F6B63","border":"FFC4E4DA","borderWidthDp":1,"shadow":"551B5A4F","shadowDyDp":1,"cornerRadiusDp":8.0,"stripBg":"FFDDF3EC","stripText":"FF0C2E29","stripDivider":"FFBFE3D8","warn":"FF8A5100","popupBg":"FFFFFFFF","popupText":"FF0C2E29","popupBorder":"FF9CD0C1"}}'::jsonb, 20, 'PREMIUM', 'PUBLISHED', NOW()),
    ('soft_grey', 'Soft Grey', NULL, '{"schemaVersion":1,"tokens":{"isLight":true,"bgTop":"FFEDEEF0","bgBottom":"FFEDEEF0","key":"FFFFFFFF","special":"FFD7D9DD","pressed":"FFB4B7BE","accent":"FF455A64","onAccent":"FFFFFFFF","accentText":"FF455A64","keyText":"FF1F2328","specialText":"FF1F2328","hintText":"FF555B63","border":"00000000","borderWidthDp":0,"shadow":"552A3038","shadowDyDp":1,"cornerRadiusDp":7.0,"stripBg":"FFEDEEF0","stripText":"FF1F2328","stripDivider":"FFD7D9DD","warn":"FF8A5100","popupBg":"FFFFFFFF","popupText":"FF1F2328","popupBorder":"FFB4B7BE"}}'::jsonb, 21, 'FREE', 'PUBLISHED', NOW()),
    ('cream', 'Cream', NULL, '{"schemaVersion":1,"tokens":{"isLight":true,"bgTop":"FFF7F0DF","bgBottom":"FFF7F0DF","key":"FFFFFDF6","special":"FFE8DDC2","pressed":"FFCDBF9C","accent":"FF8D5A00","onAccent":"FFFFFFFF","accentText":"FF8D5A00","keyText":"FF2E2616","specialText":"FF2E2616","hintText":"FF62573C","border":"00000000","borderWidthDp":0,"shadow":"555A4A20","shadowDyDp":1,"cornerRadiusDp":8.0,"stripBg":"FFF7F0DF","stripText":"FF2E2616","stripDivider":"FFE8DDC2","warn":"FF8A5100","popupBg":"FFFFFDF6","popupText":"FF2E2616","popupBorder":"FFCDBF9C"}}'::jsonb, 22, 'FREE', 'PUBLISHED', NOW()),
    ('warm_beige', 'Warm Beige', NULL, '{"schemaVersion":1,"tokens":{"isLight":true,"bgTop":"FFEADFD2","bgBottom":"FFEADFD2","key":"FFFBF7F1","special":"FFD9C9B6","pressed":"FFBDA88F","accent":"FF7A4B2A","onAccent":"FFFFFFFF","accentText":"FF7A4B2A","keyText":"FF2B2118","specialText":"FF2B2118","hintText":"FF5F5042","border":"00000000","borderWidthDp":0,"shadow":"554A3520","shadowDyDp":1,"cornerRadiusDp":7.0,"stripBg":"FFEADFD2","stripText":"FF2B2118","stripDivider":"FFD9C9B6","warn":"FF8A5100","popupBg":"FFFBF7F1","popupText":"FF2B2118","popupBorder":"FFBDA88F"}}'::jsonb, 23, 'FREE', 'PUBLISHED', NOW()),
    ('sky', 'Sky', NULL, '{"schemaVersion":1,"tokens":{"isLight":true,"bgTop":"FFDCEEFB","bgBottom":"FFDCEEFB","key":"FFFFFFFF","special":"FFBFDDF3","pressed":"FF9BC6E6","accent":"FF0277BD","onAccent":"FFFFFFFF","accentText":"FF01579B","keyText":"FF0B2740","specialText":"FF0B2740","hintText":"FF3C5F7E","border":"00000000","borderWidthDp":0,"shadow":"551F4A70","shadowDyDp":1,"cornerRadiusDp":8.0,"stripBg":"FFDCEEFB","stripText":"FF0B2740","stripDivider":"FFBFDDF3","warn":"FF8A5100","popupBg":"FFFFFFFF","popupText":"FF0B2740","popupBorder":"FF9BC6E6"}}'::jsonb, 24, 'FREE', 'PUBLISHED', NOW()),
    ('peach', 'Peach', NULL, '{"schemaVersion":1,"tokens":{"isLight":true,"bgTop":"FFFCE6DA","bgBottom":"FFFCE6DA","key":"FFFFFFFF","special":"FFF6CDB9","pressed":"FFEBAE92","accent":"FFBF4A1E","onAccent":"FFFFFFFF","accentText":"FFB23C12","keyText":"FF40200F","specialText":"FF40200F","hintText":"FF7A4A36","border":"00000000","borderWidthDp":0,"shadow":"557A3A1E","shadowDyDp":1,"cornerRadiusDp":8.0,"stripBg":"FFFCE6DA","stripText":"FF40200F","stripDivider":"FFF6CDB9","warn":"FF8A5100","popupBg":"FFFFFFFF","popupText":"FF40200F","popupBorder":"FFEBAE92"}}'::jsonb, 25, 'FREE', 'PUBLISHED', NOW()),
    ('rose', 'Rose', NULL, '{"schemaVersion":1,"tokens":{"isLight":true,"bgTop":"FFF9E3E6","bgBottom":"FFF9E3E6","key":"FFFFFFFF","special":"FFF0C6CC","pressed":"FFE2A3AC","accent":"FFC2185B","onAccent":"FFFFFFFF","accentText":"FFB0124F","keyText":"FF3E1822","specialText":"FF3E1822","hintText":"FF7A4752","border":"00000000","borderWidthDp":0,"shadow":"557A2F40","shadowDyDp":1,"cornerRadiusDp":8.0,"stripBg":"FFF9E3E6","stripText":"FF3E1822","stripDivider":"FFF0C6CC","warn":"FF8A5100","popupBg":"FFFFFFFF","popupText":"FF3E1822","popupBorder":"FFE2A3AC"}}'::jsonb, 26, 'FREE', 'PUBLISHED', NOW()),
    ('ice_blue', 'Ice Blue', NULL, '{"schemaVersion":1,"tokens":{"isLight":true,"bgTop":"FFEAF3F8","bgBottom":"FFEAF3F8","key":"FFFFFFFF","special":"FFD3E5EF","pressed":"FFB3D0E1","accent":"FF00838F","onAccent":"FFFFFFFF","accentText":"FF00696F","keyText":"FF10303A","specialText":"FF10303A","hintText":"FF436571","border":"FFC9DDE8","borderWidthDp":1,"shadow":"00000000","shadowDyDp":0,"cornerRadiusDp":9.0,"stripBg":"FFEAF3F8","stripText":"FF10303A","stripDivider":"FFD3E5EF","warn":"FF8A5100","popupBg":"FFFFFFFF","popupText":"FF10303A","popupBorder":"FFB3D0E1"}}'::jsonb, 27, 'FREE', 'PUBLISHED', NOW()),
    ('sage', 'Sage', NULL, '{"schemaVersion":1,"tokens":{"isLight":true,"bgTop":"FFE3EBDD","bgBottom":"FFE3EBDD","key":"FFFAFCF7","special":"FFCBD8C1","pressed":"FFAEC0A2","accent":"FF4E6B2E","onAccent":"FFFFFFFF","accentText":"FF4E6B2E","keyText":"FF1E2A17","specialText":"FF1E2A17","hintText":"FF51604A","border":"FFBFCFB3","borderWidthDp":1,"shadow":"00000000","shadowDyDp":0,"cornerRadiusDp":8.0,"stripBg":"FFE3EBDD","stripText":"FF1E2A17","stripDivider":"FFCBD8C1","warn":"FF8A5100","popupBg":"FFFAFCF7","popupText":"FF1E2A17","popupBorder":"FFAEC0A2"}}'::jsonb, 28, 'FREE', 'PUBLISHED', NOW()),
    ('coral', 'Coral', NULL, '{"schemaVersion":1,"tokens":{"isLight":true,"bgTop":"FFFDE5E1","bgBottom":"FFFDE5E1","key":"FFFFFFFF","special":"FFF8C9C2","pressed":"FFEEA79D","accent":"FFC62828","onAccent":"FFFFFFFF","accentText":"FFB71C1C","keyText":"FF40181A","specialText":"FF40181A","hintText":"FF7D4A48","border":"00000000","borderWidthDp":0,"shadow":"5580302C","shadowDyDp":1,"cornerRadiusDp":8.0,"stripBg":"FFFDE5E1","stripText":"FF40181A","stripDivider":"FFF8C9C2","warn":"FF8A5100","popupBg":"FFFFFFFF","popupText":"FF40181A","popupBorder":"FFEEA79D"}}'::jsonb, 29, 'FREE', 'PUBLISHED', NOW()),
    ('tibeb', 'Tibeb', NULL, '{"schemaVersion":1,"tokens":{"isLight":true,"bgTop":"FFF6F1E4","bgBottom":"FFF6F1E4","key":"FFFFFFFF","special":"FFE6DEC6","pressed":"FFC9BD9A","accent":"FF1B6B3A","onAccent":"FFFFFFFF","accentText":"FF1B6B3A","keyText":"FF23201A","specialText":"FF23201A","hintText":"FF5A5440","border":"FFCDBE8A","borderWidthDp":1,"shadow":"00000000","shadowDyDp":0,"cornerRadiusDp":6.0,"stripBg":"FFF6F1E4","stripText":"FF23201A","stripDivider":"FFE6DEC6","warn":"FF8A5100","popupBg":"FFFFFFFF","popupText":"FF23201A","popupBorder":"FFC9BD9A"}}'::jsonb, 30, 'FREE', 'PUBLISHED', NOW()),
    ('deep_navy', 'Deep Navy', NULL, '{"schemaVersion":1,"tokens":{"isLight":false,"bgTop":"FF0B1730","bgBottom":"FF0B1730","key":"FF1B2B4B","special":"FF13213C","pressed":"FF34497A","accent":"FF4C8DFF","onAccent":"FF000000","accentText":"FF8DB6FF","keyText":"FFE9EFFC","specialText":"FFE9EFFC","hintText":"FFA4B4D6","border":"00000000","borderWidthDp":0,"shadow":"00000000","shadowDyDp":0,"cornerRadiusDp":7.0,"stripBg":"FF0B1730","stripText":"FFE9EFFC","stripDivider":"FF13213C","warn":"FFFFB74D","popupBg":"FF1B2B4B","popupText":"FFE9EFFC","popupBorder":"FF34497A"}}'::jsonb, 31, 'FREE', 'PUBLISHED', NOW()),
    ('slate', 'Slate', NULL, '{"schemaVersion":1,"tokens":{"isLight":false,"bgTop":"FF232B33","bgBottom":"FF232B33","key":"FF3A4650","special":"FF2D3740","pressed":"FF56646F","accent":"FF78A9C4","onAccent":"FF000000","accentText":"FF9CC4DA","keyText":"FFECF1F4","specialText":"FFECF1F4","hintText":"FFB5C0C8","border":"00000000","borderWidthDp":0,"shadow":"00000000","shadowDyDp":0,"cornerRadiusDp":7.0,"stripBg":"FF232B33","stripText":"FFECF1F4","stripDivider":"FF2D3740","warn":"FFFFB74D","popupBg":"FF3A4650","popupText":"FFECF1F4","popupBorder":"FF56646F"}}'::jsonb, 32, 'FREE', 'PUBLISHED', NOW()),
    ('charcoal', 'Charcoal', NULL, '{"schemaVersion":1,"tokens":{"isLight":false,"bgTop":"FF17181A","bgBottom":"FF17181A","key":"FF2C2E31","special":"FF222427","pressed":"FF4B4E53","accent":"FFE0E0E0","onAccent":"FF000000","accentText":"FFE0E0E0","keyText":"FFF2F2F2","specialText":"FFF2F2F2","hintText":"FFB4B6BA","border":"FF3C3F43","borderWidthDp":1,"shadow":"00000000","shadowDyDp":0,"cornerRadiusDp":6.0,"stripBg":"FF17181A","stripText":"FFF2F2F2","stripDivider":"FF222427","warn":"FFFFB74D","popupBg":"FF2C2E31","popupText":"FFF2F2F2","popupBorder":"FF4B4E53"}}'::jsonb, 33, 'FREE', 'PUBLISHED', NOW()),
    ('teal_night', 'Teal Night', NULL, '{"schemaVersion":1,"tokens":{"isLight":false,"bgTop":"FF0E2224","bgBottom":"FF0E2224","key":"FF1B3C3F","special":"FF142E31","pressed":"FF2F6064","accent":"FF26C6B0","onAccent":"FF000000","accentText":"FF5EE0CD","keyText":"FFE6F6F4","specialText":"FFE6F6F4","hintText":"FF9FC6C2","border":"00000000","borderWidthDp":0,"shadow":"00000000","shadowDyDp":0,"cornerRadiusDp":8.0,"stripBg":"FF0E2224","stripText":"FFE6F6F4","stripDivider":"FF142E31","warn":"FFFFB74D","popupBg":"FF1B3C3F","popupText":"FFE6F6F4","popupBorder":"FF2F6064"}}'::jsonb, 34, 'FREE', 'PUBLISHED', NOW()),
    ('plum', 'Plum', NULL, '{"schemaVersion":1,"tokens":{"isLight":false,"bgTop":"FF2A1426","bgBottom":"FF2A1426","key":"FF44253E","special":"FF351C30","pressed":"FF6A3F61","accent":"FFE07BC4","onAccent":"FF000000","accentText":"FFF0A3DA","keyText":"FFF8E9F4","specialText":"FFF8E9F4","hintText":"FFC9A3C0","border":"00000000","borderWidthDp":0,"shadow":"00000000","shadowDyDp":0,"cornerRadiusDp":8.0,"stripBg":"FF2A1426","stripText":"FFF8E9F4","stripDivider":"FF351C30","warn":"FFFFB74D","popupBg":"FF44253E","popupText":"FFF8E9F4","popupBorder":"FF6A3F61"}}'::jsonb, 35, 'FREE', 'PUBLISHED', NOW()),
    ('cocoa', 'Cocoa', NULL, '{"schemaVersion":1,"tokens":{"isLight":false,"bgTop":"FF241914","bgBottom":"FF241914","key":"FF3D2C24","special":"FF30221C","pressed":"FF624A3D","accent":"FFE0A870","onAccent":"FF000000","accentText":"FFE9BD8E","keyText":"FFF6ECE4","specialText":"FFF6ECE4","hintText":"FFC4AE9F","border":"00000000","borderWidthDp":0,"shadow":"00000000","shadowDyDp":0,"cornerRadiusDp":7.0,"stripBg":"FF241914","stripText":"FFF6ECE4","stripDivider":"FF30221C","warn":"FFFFB74D","popupBg":"FF3D2C24","popupText":"FFF6ECE4","popupBorder":"FF624A3D"}}'::jsonb, 36, 'FREE', 'PUBLISHED', NOW()),
    ('meskel', 'Meskel', NULL, '{"schemaVersion":1,"tokens":{"isLight":false,"bgTop":"FF14201A","bgBottom":"FF14201A","key":"FF22352A","special":"FF1A2A21","pressed":"FF3C5A48","accent":"FFF2B705","onAccent":"FF000000","accentText":"FFF2B705","keyText":"FFF3F0E2","specialText":"FFF3F0E2","hintText":"FFB3C2B6","border":"FF4A6B57","borderWidthDp":1,"shadow":"00000000","shadowDyDp":0,"cornerRadiusDp":7.0,"stripBg":"FF14201A","stripText":"FFF3F0E2","stripDivider":"FF1A2A21","warn":"FFFFB74D","popupBg":"FF22352A","popupText":"FFF3F0E2","popupBorder":"FF3C5A48"}}'::jsonb, 37, 'FREE', 'PUBLISHED', NOW()),
    ('night_gradient', 'Night Gradient', NULL, '{"schemaVersion":1,"tokens":{"isLight":false,"bgTop":"FF131A3A","bgBottom":"FF27204D","key":"FF2B3566","special":"FF1E2650","pressed":"FF4A5594","accent":"FF7C9CFF","onAccent":"FF000000","accentText":"FFA3BAFF","keyText":"FFEEF0FF","specialText":"FFEEF0FF","hintText":"FFAEB6E0","border":"00000000","borderWidthDp":0,"shadow":"55070A1E","shadowDyDp":1,"cornerRadiusDp":9.0,"stripBg":"FF131A3A","stripText":"FFEEF0FF","stripDivider":"FF1E2650","warn":"FFFFB74D","popupBg":"FF2B3566","popupText":"FFEEF0FF","popupBorder":"FF4A5594"}}'::jsonb, 38, 'FREE', 'PUBLISHED', NOW()),
    ('sunrise_gradient', 'Sunrise Gradient', NULL, '{"schemaVersion":1,"tokens":{"isLight":true,"bgTop":"FFFFE6CF","bgBottom":"FFFFF3D6","key":"FFFFFFFF","special":"FFF8D4B0","pressed":"FFE9B57F","accent":"FFC24E00","onAccent":"FFFFFFFF","accentText":"FFB24400","keyText":"FF3F1F08","specialText":"FF3F1F08","hintText":"FF7B5028","border":"00000000","borderWidthDp":0,"shadow":"558A4A12","shadowDyDp":1,"cornerRadiusDp":9.0,"stripBg":"FFFFE6CF","stripText":"FF3F1F08","stripDivider":"FFF8D4B0","warn":"FF8A5100","popupBg":"FFFFFFFF","popupText":"FF3F1F08","popupBorder":"FFE9B57F"}}'::jsonb, 39, 'FREE', 'PUBLISHED', NOW()),
    ('pastel_rainbow', 'Pastel Rainbow', NULL, '{"schemaVersion":1,"tokens":{"isLight":true,"bgTop":"FFFBE3EF","bgBottom":"FFDFE9FB","key":"FFFFFFFF","special":"FFE4D6F2","pressed":"FFC7B4E3","accent":"FF6A4CC2","onAccent":"FFFFFFFF","accentText":"FF5B3DB5","keyText":"FF2B2145","specialText":"FF2B2145","hintText":"FF5C5280","border":"00000000","borderWidthDp":0,"shadow":"554A3A8A","shadowDyDp":1,"cornerRadiusDp":10.0,"stripBg":"FFFBE3EF","stripText":"FF2B2145","stripDivider":"FFE4D6F2","warn":"FF8A5100","popupBg":"FFFFFFFF","popupText":"FF2B2145","popupBorder":"FFC7B4E3"}}'::jsonb, 40, 'FREE', 'PUBLISHED', NOW())
ON CONFLICT (theme_key) DO NOTHING;

COMMENT ON TABLE themes IS
    'Backend-managed keyboard themes. manifest is validated visual configuration only (schemaVersion 1 tokens); never executable code.';
COMMENT ON TABLE reward_sessions IS
    'Short-lived single-use rewarded-ad sessions. Reward amounts and policy are snapshotted at creation.';
COMMENT ON TABLE admob_ssv_transactions IS
    'Cryptographically verified or rejected AdMob SSV callbacks; transaction_id is unique for exactly-once rewards.';

-- Product/finance operators can manage monetisation; auditors can inspect it. SUPER_ADMIN already has wildcard access.
UPDATE admin_roles SET permissions = array(SELECT DISTINCT unnest(permissions || ARRAY['ads:read','ads:manage','themes:read','themes:manage','rewards:read']))
WHERE role_code IN ('FINANCE','AI_OPERATOR');
UPDATE admin_roles SET permissions = array(SELECT DISTINCT unnest(permissions || ARRAY['ads:read','themes:read','rewards:read']))
WHERE role_code = 'AUDITOR';

COMMIT;
