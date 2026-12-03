-- Single-plan catalog (owner decision 2026-11-30): PREMIUM_PLUS and BUSINESS are removed outright, not merely
-- retired. Neither plan was ever sellable — the product has not launched — so every row referencing them is a
-- development/test artifact by construction (the one shape observed in practice: a revoked admin grant). The
-- deletion is unconditional on purpose and ordered child-first; should a real user-visible entitlement ever exist
-- against them, the RESTRICT foreign keys of payment_orders/store_purchases/user_subscriptions stop this migration
-- loudly instead of orphaning money or access.
--
-- The sellable subscription shape afterwards: PLAN_PREMIUM in MONTHLY / SEMIANNUAL / ANNUAL on both covered
-- markets — ET (manual-renew ETB prices, V25/V35) and the global store market ZZ (STORE_MANAGED rows mapped to the
-- qal_premium base plans monthly / semiannual / annual). ZZ rows stay inactive placeholders: the store sets and
-- charges the customer price, and the go-live activation is an operator step exactly as in V26.
--
-- Idempotent throughout.

-- ---------------------------------------------------------------------------
-- 1. Reference rows of the removed plans, child-first. organization_subscriptions has no artifact rows anywhere
--    (organisations were never wired); the delete is here so the ordering is correct wherever a row exists.
-- ---------------------------------------------------------------------------
DELETE FROM user_subscriptions us
 USING subscription_plans sp
 WHERE us.plan_id = sp.id AND sp.plan_code IN ('PREMIUM_PLUS', 'BUSINESS');

DELETE FROM organization_subscriptions os
 USING subscription_plans sp
 WHERE os.plan_id = sp.id AND sp.plan_code IN ('PREMIUM_PLUS', 'BUSINESS');

-- ---------------------------------------------------------------------------
-- 2. The retired PLAN_PREMIUM_PLUS product and everything hanging off it (store mappings first: they reference the
--    price rows). No payment_orders or store_purchases reference it — impossible, it was never sellable — and the
--    RESTRICT keys prove it here.
-- ---------------------------------------------------------------------------
DELETE FROM external_product_mappings m
 USING billing_prices pr, billing_products bp
 WHERE m.billing_price_id = pr.id AND pr.billing_product_id = bp.id
   AND bp.product_code = 'PLAN_PREMIUM_PLUS';

DELETE FROM billing_prices pr
 USING billing_products bp
 WHERE pr.billing_product_id = bp.id AND bp.product_code = 'PLAN_PREMIUM_PLUS';

DELETE FROM billing_products WHERE product_code = 'PLAN_PREMIUM_PLUS';

-- ---------------------------------------------------------------------------
-- 3. The plan rows themselves, with their entitlement matrices.
-- ---------------------------------------------------------------------------
DELETE FROM plan_entitlements pe
 USING subscription_plans sp
 WHERE pe.plan_id = sp.id AND sp.plan_code IN ('PREMIUM_PLUS', 'BUSINESS');

DELETE FROM subscription_plans WHERE plan_code IN ('PREMIUM_PLUS', 'BUSINESS');

-- ---------------------------------------------------------------------------
-- 4. SEMIANNUAL joins the global store catalogue: the same STORE_MANAGED placeholder shape V26 gave MONTHLY and
--    ANNUAL (amount 0 USD, inactive — the store owns the customer price), mapped to the qal_premium base plan
--    "semiannual" the Android step creates in Play Console / the test store. ET already carries all three durations
--    as active manual-renew ETB prices (V25, V35).
-- ---------------------------------------------------------------------------
INSERT INTO billing_prices
    (billing_product_id, market_country_code, sales_channel, currency_code, amount_minor, tax_behavior,
     billing_period, renewal_model, price_version, is_active, metadata)
SELECT bp.id, 'ZZ', 'ANDROID_GOOGLE_PLAY', 'USD', 0, 'NOT_APPLICABLE', 'SEMIANNUAL', 'STORE_MANAGED', 1, FALSE,
       '{"storeManaged": true, "priceSetBy": "store", "amountMinorUnused": true, "source": "V36"}'::JSONB
FROM billing_products bp
WHERE bp.product_code = 'PLAN_PREMIUM'
ON CONFLICT (billing_product_id, market_country_code, sales_channel, currency_code, billing_period, renewal_model,
             price_version) DO NOTHING;

INSERT INTO external_product_mappings
    (billing_price_id, provider_id, external_product_id, external_offer_id, environment, is_active, metadata)
SELECT pr.id, p.id, 'qal_premium', 'semiannual', e.environment, FALSE,
       jsonb_build_object('source', 'V36', 'revenueCatProductId', 'qal_premium:semiannual',
                          'revenueCatEntitlement', 'premium')
FROM billing_products bp
JOIN billing_prices pr ON pr.billing_product_id = bp.id AND pr.market_country_code = 'ZZ'
     AND pr.sales_channel = 'ANDROID_GOOGLE_PLAY' AND pr.currency_code = 'USD' AND pr.billing_period = 'SEMIANNUAL'
     AND pr.renewal_model = 'STORE_MANAGED' AND pr.price_version = 1
JOIN payment_providers p ON p.provider_code = 'REVENUECAT'
CROSS JOIN (VALUES ('SANDBOX'), ('PRODUCTION')) AS e(environment)
WHERE bp.product_code = 'PLAN_PREMIUM'
ON CONFLICT ON CONSTRAINT ux_external_product_mapping DO NOTHING;
