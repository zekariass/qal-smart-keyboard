-- LOCAL DEV ONLY. Used by infra/scripts/dev-grant-credits.sh (psql variables).
-- Variables: :'user_id' (uuid), :'units' (numeric text), :'days' (integer text, expiry; 0 = no expiry).
-- Creates the credit account when missing, then inserts a GRANT lot **and its ledger row**, then bumps the
-- denormalised balance. The ledger row is not optional: the hold path chains `balance_after` off the account's
-- balance, so a lot without its GRANT transaction makes every later hold violate the non-negative balance check.
-- The chain is arithmetic (old balance + units), so sharing one snapshot across the CTEs is correct here;
-- what is NOT correct is summing the lots in the same statement as the INSERT (the new lot is invisible).

INSERT INTO ai_credit_accounts (user_id)
VALUES (:'user_id'::uuid)
ON CONFLICT DO NOTHING;

WITH lot AS (
    INSERT INTO ai_credit_lots (credit_account_id, lot_source, initial_units, remaining_units, expires_at)
    SELECT a.id, 'GRANT', (:'units')::numeric, (:'units')::numeric,
           CASE WHEN (:'days')::int > 0 THEN now() + (:'days')::int * INTERVAL '1 day' ELSE NULL END
    FROM ai_credit_accounts a
    WHERE a.user_id = :'user_id'::uuid
    RETURNING id, credit_account_id, initial_units, expires_at
),
ledger AS (
    INSERT INTO ai_credit_transactions (credit_account_id, lot_id, transaction_type, delta_units, balance_after,
                                        idempotency_key, description)
    SELECT l.credit_account_id, l.id, 'GRANT', l.initial_units,
           a.balance_units + l.initial_units,
           'grant:GRANT:dev-script:' || l.id, 'GRANT dev-script'
    FROM lot l
    JOIN ai_credit_accounts a ON a.id = l.credit_account_id
    RETURNING balance_after
),
sync AS (
    UPDATE ai_credit_accounts a
    SET balance_units = balance_units + (:'units')::numeric,
        updated_at = now()
    WHERE a.id = (SELECT credit_account_id FROM lot)
    RETURNING a.balance_units
)
SELECT l.id AS lot_id, l.initial_units, l.expires_at, s.balance_units FROM lot l, sync s;
