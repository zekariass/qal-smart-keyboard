-- Admin console sign-in (ADR 0019 amendment 2026-12-30): after Google, a 6-digit code is e-mailed to the admin's second
-- ("code") address. Its challenges are email_challenges rows of the new purpose ADMIN_SIGN_IN: user_id is the admin,
-- email_hash the keyed hash of the code address, the code only as a keyed hash, as for the other purposes. They are
-- purged with the other e-mail challenges (24 h after expiry, IdentityRetention).

ALTER TABLE email_challenges DROP CONSTRAINT IF EXISTS email_challenges_purpose_check;
ALTER TABLE email_challenges ADD CONSTRAINT ck_email_challenge_purpose
    CHECK (purpose IN ('REGISTRATION', 'EMAIL_VERIFICATION', 'PASSWORD_RESET', 'ADMIN_SIGN_IN'));

CREATE INDEX ix_email_challenges_admin_user ON email_challenges (user_id, created_at DESC)
    WHERE purpose = 'ADMIN_SIGN_IN';

COMMENT ON TABLE email_challenges IS
    'ADR 0033: e-mail codes (sign-up verification, verification of an existing account, password reset) and, ADR 0019 amendment, the admin console sign-in code. Address and code only as keyed HMACs; a pending sign-up seals the address.';
