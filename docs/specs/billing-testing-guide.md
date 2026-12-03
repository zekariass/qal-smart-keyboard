# Billing: testing the simplified model before shipping

TIME_BASED_V3 (owner decision 2026-11-29, migration `V35__simplified_time_based_billing.sql`):

- **One consumer paid plan** (`PREMIUM`) with every feature, sold by duration only: monthly 299 ETB,
  6-monthly (`SEMIANNUAL`) 1,499 ETB, yearly 2,990 ETB. `PREMIUM_PLUS` is retired; existing grants resolve
  until they end.
- **Pay-per-use AI credits on every plan, including FREE and GUEST.** A metered feature outside the plan
  allowance is never a flat refusal: every unit is charged to credits (`feature_catalog.credit_cost_per_unit`,
  tunable in the DB without a deploy). Unfunded usage is `QUOTA_EXCEEDED` with upgrade options (plan + credit
  pack). Only an explicit per-user disabling override (`user_feature_overrides`) stays a hard
  `FEATURE_NOT_ENTITLED` — abuse control.
- **Guests are credit-only**: no per-feature allowances; a daily grant job (`qal.usage.daily-grant-*`,
  default 5 credits/day) writes idempotent `GRANT` lots (`daily-grant:<date>`). Registering re-homes the
  guest's lots to the target account (`UsageGuestMerge.carryCredits`) — free usage is never lost by signing up.

## Testing locally before shipping

All of this runs against the dev backend (`SERVER_PORT=8081 infra/scripts/run-backend-dev.sh`).

### 1. Purchases in the direct build ("Buying isn't available in this version")

That message is the fail-closed market policy working as designed: purchases stay off until a market policy
is reviewed and approved (four-eyes, `billing_market_channel_policies`). Two things must be true for the
direct-build purchase UI to open:

1. the backend resolves the market to **ET** — in dev, `DEV_MOCK_COUNTRY=ET` in
   `infra/scripts/.dev-secrets.env` (already added; the mechanism is refused under prod profiles);
2. the ET/DIRECT_DOWNLOAD policy is `APPROVED` with `purchase_ui_allowed` — already done in the local
   compose database. In production this approval is a deliberate legal step, not a code change.

Sanity check without the app:

```
python infra/scripts/dev-billing-check.py
```

Expected: `market: ET | flow: LOCAL_GATEWAY_IN_APP | uiAllowed: True`, method `ARIFPAY_CHECKOUT`,
products `PLAN_PREMIUM [ANNUAL, MONTHLY, SEMIANNUAL]` plus the three credit packs, no notice.

### 2. Money movement

- **Gateway (Chapa/ArifPay)**: sandbox keys go in `infra/scripts/.dev-secrets.env` (`ARIFPAY_SECRET_KEY` is
  already there). Checkout is a hosted redirect; the return lands on `qalkeyboard://billing/return`.
- **Store (Google Play)**: only testable in the `play` flavour through a closed test track with license
  testers — never in the direct APK, by design.

### 3. Entitlement and credit states without paying

```
infra/scripts/dev-grant-plan.sh <+E164 phone|uuid> PREMIUM [days]     # time-limited plan grant
infra/scripts/dev-grant-credits.sh <+E164 phone|uuid> <units> [days]  # credit lots (0 days = no expiry)
```

Useful matrix on one device: FREE + credits (pay-per-use kicks in past the trial allowance),
PREMIUM (everything included, credits only overflow), guest (daily grant only — sign out, open the AI grid
and the auto-guest flow recreates one). The backend caches entitlements ~30 s; reopen the plans screen or
the keyboard's AI row to refresh.

### 4. Credit cost tuning

`UPDATE feature_catalog SET credit_cost_per_unit = ... WHERE feature_code = 'TRANSLATE';` — read at reserve
time, no deploy. Unit semantics differ per feature (per request, per second of audio, per character of TTS);
check `metering_unit` first.
