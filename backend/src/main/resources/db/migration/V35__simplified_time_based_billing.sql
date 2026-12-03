-- Simplified billing model (owner decision 2026-11-29): one consumer paid plan with every feature, differentiated
-- only by how long it runs (monthly / 6-monthly / yearly); every metered AI feature is alternatively usable
-- pay-per-use with AI credits on any plan, including the free one; guests no longer hold per-feature allowances —
-- their free usage is a daily credit grant (the grant job writes GRANT lots, see usage/daily-grant properties).
--
-- Idempotent. Nothing here deletes a user-visible entitlement mid-period: RETIRED plans/products simply stop being
-- sold, and allowance changes apply going forward. Existing credit lots are untouched.

-- ---------------------------------------------------------------------------
-- 1. SEMIANNUAL joins the billing periods (the "6-monthly" tier). The term length is code (OrderPricing.term): the
--    constraint only admits the value.
-- ---------------------------------------------------------------------------
ALTER TABLE billing_prices DROP CONSTRAINT IF EXISTS billing_prices_billing_period_check;
ALTER TABLE billing_prices ADD CONSTRAINT billing_prices_billing_period_check
    CHECK (billing_period IN ('ONE_TIME', 'WEEKLY', 'MONTHLY', 'QUARTERLY', 'SEMIANNUAL', 'ANNUAL', 'LIFETIME'));

-- ---------------------------------------------------------------------------
-- 2. One consumer paid plan. PREMIUM_PLUS is retired (kept for history; existing grants still resolve until they end,
--    since entitlement resolution reads user_subscriptions rows, not is_sellable). BUSINESS stays DRAFT as before.
-- ---------------------------------------------------------------------------
UPDATE subscription_plans
   SET plan_status = 'RETIRED', is_sellable = FALSE,
       description = 'Retired 2026-11-29: folded into the single all-feature Premium plan.', updated_at = NOW()
 WHERE plan_code = 'PREMIUM_PLUS' AND plan_status <> 'RETIRED';

UPDATE subscription_plans
   SET display_name = 'Premium',
       description = 'Every AI feature. Monthly, 6-monthly or yearly; AI credits cover usage beyond the allowance.',
       updated_at = NOW()
 WHERE plan_code = 'PREMIUM';

UPDATE billing_products SET product_status = 'RETIRED', updated_at = NOW()
 WHERE product_code = 'PLAN_PREMIUM_PLUS' AND product_status <> 'RETIRED';

-- ---------------------------------------------------------------------------
-- 3. PREMIUM entitlements: every feature in the catalogue is ON. Metered features carry generous monthly allowances
--    (cost control; credits settle the overflow, SD 15.4). Boolean (NONE-unit) features are simple access switches.
--    Rows are upserted so features added after V1 (V27 media/chat tools, V33 chat capabilities) are covered too.
-- ---------------------------------------------------------------------------
WITH premium_seed(feature_code, included_units, reset_period) AS (
    VALUES
    -- text AI: generous monthly request allowances
    ('TRANSLATE',            600::BIGINT,  'MONTHLY'),
    ('GRAMMAR_CORRECTION',   600::BIGINT,  'MONTHLY'),
    ('REWRITE',              300::BIGINT,  'MONTHLY'),
    ('TONE_ADJUST',          300::BIGINT,  'MONTHLY'),
    ('SMART_REPLY',          150::BIGINT,  'MONTHLY'),
    ('SUMMARIZE',            100::BIGINT,  'MONTHLY'),
    ('EXPLAIN_TEXT',         100::BIGINT,  'MONTHLY'),
    ('DRAFT_DOCUMENT',       50::BIGINT,   'MONTHLY'),
    ('SCRIPT_CONVERSION',    300::BIGINT,  'MONTHLY'),
    ('FORMAT_TEXT',          300::BIGINT,  'MONTHLY'),
    ('AI_CHAT',              300::BIGINT,  'MONTHLY'),
    ('SOCIAL_POST',          100::BIGINT,  'MONTHLY'),
    ('FORM_ASSIST',          100::BIGINT,  'MONTHLY'),
    ('OCR_SCAN',             100::BIGINT,  'MONTHLY'),
    -- media AI
    ('SKETCH_ENHANCE',       100::BIGINT,  'MONTHLY'),
    ('DOODLE_TO_IMAGE',      100::BIGINT,  'MONTHLY'),
    ('HANDWRITING_RECOGNITION', 100::BIGINT, 'MONTHLY'),
    ('AI_STICKER_GEN',       200::BIGINT,  'MONTHLY'),
    ('AI_IMAGE_GEN',         100::BIGINT,  'MONTHLY'),
    -- voice and realtime stay second-metered (cost control)
    ('SPEECH_TO_TEXT',       3600::BIGINT, 'MONTHLY'),
    ('SPEECH_TRANSLATE',     1800::BIGINT, 'MONTHLY'),
    ('TEXT_TO_SPEECH',       100000::BIGINT, 'MONTHLY'),
    ('VOICE_TO_VOICE',       900::BIGINT,  'MONTHLY'),
    ('LIVE_CONVERSATION',    1800::BIGINT, 'MONTHLY')
)
INSERT INTO plan_entitlements
    (plan_id, feature_code, metering_unit, is_entitlement_gated, access_enabled, included_units, reset_period,
     configuration)
SELECT p.id, s.feature_code, f.metering_unit, TRUE, TRUE, s.included_units, s.reset_period,
       jsonb_build_object('quotaPolicyVersion', 'TIME_BASED_V3', 'requiresServerEnforcement', TRUE)
FROM premium_seed s
JOIN subscription_plans p ON p.plan_code = 'PREMIUM'
JOIN feature_catalog f ON f.feature_code = s.feature_code
ON CONFLICT (plan_id, feature_code) DO UPDATE
    SET access_enabled = TRUE, included_units = EXCLUDED.included_units, reset_period = EXCLUDED.reset_period,
        configuration = EXCLUDED.configuration, updated_at = NOW();

-- boolean platform features: full access for premium (no metering possible)
INSERT INTO plan_entitlements
    (plan_id, feature_code, metering_unit, is_entitlement_gated, access_enabled, included_units, reset_period,
     configuration)
SELECT p.id, f.feature_code, f.metering_unit, TRUE, TRUE, NULL, 'NONE',
       jsonb_build_object('quotaPolicyVersion', 'TIME_BASED_V3', 'requiresServerEnforcement', TRUE)
FROM subscription_plans p
JOIN feature_catalog f ON f.metering_unit = 'NONE' AND f.is_entitlement_gated = TRUE
WHERE p.plan_code = 'PREMIUM'
ON CONFLICT (plan_id, feature_code) DO UPDATE
    SET access_enabled = TRUE, included_units = NULL, reset_period = 'NONE',
        configuration = EXCLUDED.configuration, updated_at = NOW();

-- ---------------------------------------------------------------------------
-- 4. Pay-per-use for everyone: every consumer plan has access_enabled = TRUE on every metered feature, so nothing
--    metered is ever locked behind the plan itself — the plan only decides how much is included before credits are
--    charged. GUEST allowances become zero: the free guest usage is the daily credit grant. FREE keeps its small
--    trial allowances. Boolean NONE-unit features stay plan-gated as before (they cannot be credit-metered).
-- ---------------------------------------------------------------------------
UPDATE plan_entitlements pe
   SET access_enabled = TRUE, included_units = 0, reset_period = 'DAILY',
       configuration = jsonb_build_object('quotaPolicyVersion', 'TIME_BASED_V3', 'requiresServerEnforcement', TRUE),
       updated_at = NOW()
  FROM subscription_plans p, feature_catalog f
 WHERE p.id = pe.plan_id AND f.feature_code = pe.feature_code
   AND p.plan_code = 'GUEST' AND f.metering_unit <> 'NONE' AND f.is_entitlement_gated = TRUE;

UPDATE plan_entitlements pe
   SET access_enabled = TRUE,
       configuration = pe.configuration || '{"payPerUse": true}'::JSONB,
       updated_at = NOW()
  FROM subscription_plans p, feature_catalog f
 WHERE p.id = pe.plan_id AND f.feature_code = pe.feature_code
   AND p.plan_code = 'FREE' AND f.metering_unit <> 'NONE' AND f.is_entitlement_gated = TRUE
   AND pe.access_enabled = FALSE;

-- features added after a plan's rows were seeded (no row at all): give FREE and GUEST the pay-per-use row
INSERT INTO plan_entitlements
    (plan_id, feature_code, metering_unit, is_entitlement_gated, access_enabled, included_units, reset_period,
     configuration)
SELECT p.id, f.feature_code, f.metering_unit, TRUE, TRUE, 0, 'DAILY',
       jsonb_build_object('quotaPolicyVersion', 'TIME_BASED_V3', 'requiresServerEnforcement', TRUE)
FROM subscription_plans p
CROSS JOIN feature_catalog f
WHERE p.plan_code IN ('GUEST', 'FREE') AND f.metering_unit <> 'NONE' AND f.is_entitlement_gated = TRUE
  AND NOT EXISTS (SELECT 1 FROM plan_entitlements pe WHERE pe.plan_id = p.id AND pe.feature_code = f.feature_code)
ON CONFLICT (plan_id, feature_code) DO NOTHING;

-- ---------------------------------------------------------------------------
-- 4b. One version tag for the new shape: every row of every plan — metered or boolean, old or new — is
--     re-tagged (grandfathered PREMIUM_PLUS grants and the BUSINESS draft must keep resolving after the flip).
--     Rows re-tagged TIME_BASED_V3 so the resolver's version flip (qal.entitlements.quota-policy-version) activates the
--     new model atomically. Row content (access, allowances) is untouched here; only the version key is rewritten.
-- ---------------------------------------------------------------------------
UPDATE plan_entitlements pe
   SET configuration = pe.configuration || '{"quotaPolicyVersion": "TIME_BASED_V3"}'::JSONB, updated_at = NOW()
  FROM subscription_plans p
 WHERE p.id = pe.plan_id
   AND COALESCE(pe.configuration ->> 'quotaPolicyVersion', '') <> 'TIME_BASED_V3';

-- ---------------------------------------------------------------------------
-- 5. Duration prices for the single plan (ET launch market; provisional, owner-tunable through the admin API).
--    Monthly 299 ETB (unchanged), 6-monthly 1,499 ETB (2 months free vs monthly), yearly 2,990 ETB (unchanged,
--    matches the former annual price). The old PREMIUM_PLUS prices die with the retired product; overlapping
--    MONTHLY/ANNUAL rows of PLAN_PREMIUM already exist from V25, so only SEMIANNUAL is inserted.
-- ---------------------------------------------------------------------------
INSERT INTO billing_prices
    (billing_product_id, market_country_code, sales_channel, currency_code, amount_minor, tax_behavior,
     billing_period, renewal_model, price_version, is_active, metadata)
SELECT bp.id, 'ET', ch.sales_channel, 'ETB', 149900, 'INCLUSIVE', 'SEMIANNUAL', 'MANUAL_RENEW', 1, TRUE,
       '{"provisional": true, "ownerDecision": "2026-11-29", "openItems": ["OI-05", "OI-10"], "source": "V35"}'::JSONB
FROM billing_products bp
CROSS JOIN (VALUES ('ANDROID_DIRECT'), ('ANDROID_GOOGLE_PLAY')) AS ch(sales_channel)
WHERE bp.product_code = 'PLAN_PREMIUM'
ON CONFLICT (billing_product_id, market_country_code, sales_channel, currency_code, billing_period, renewal_model,
             price_version) DO NOTHING;

-- the single-plan product is sellable as of this migration on the ET market (packs keep their own activation state)
UPDATE billing_products SET product_status = 'ACTIVE', updated_at = NOW()
 WHERE product_code = 'PLAN_PREMIUM' AND product_status = 'DRAFT';

COMMENT ON TABLE plan_entitlements IS
    'Plan allowances. TIME_BASED_V3 (V35): one paid plan with every feature; any metered feature is alternatively pay-per-use with AI credits; guests are credit-only.';
