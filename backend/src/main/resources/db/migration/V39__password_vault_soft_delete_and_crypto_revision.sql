-- Zekey Password Manager: soft-deleted vaults and a compare-and-set counter for key material.
--
-- Deleting a vault now keeps its rows with vault_status = 'DELETED' until the retention job purges them (rule
-- deleted-password-vaults, 30 days after deleted_at). V37's partial unique index ux_password_vaults_user_active already
-- allows a new ACTIVE vault beside DELETED ones. Account deletion still removes every vault row at once.

ALTER TABLE password_vaults
    ADD COLUMN crypto_revision BIGINT NOT NULL DEFAULT 0 CHECK (crypto_revision >= 0),
    ADD COLUMN deleted_at      TIMESTAMPTZ;

-- No release wrote DELETED rows; any that exist get a purge date from their last change.
UPDATE password_vaults SET deleted_at = updated_at WHERE vault_status = 'DELETED';

ALTER TABLE password_vaults
    ADD CONSTRAINT ck_password_vault_deletion CHECK ((vault_status = 'DELETED') = (deleted_at IS NOT NULL));

CREATE INDEX ix_password_vaults_deleted
    ON password_vaults (deleted_at)
    WHERE vault_status = 'DELETED';

COMMENT ON COLUMN password_vaults.crypto_revision IS
    'Compare-and-set counter of the key material (KDF metadata and wrapped DEKs). Bumped by every replacement and by reactivation of a deleted vault; independent of the entry revision.';
COMMENT ON COLUMN password_vaults.deleted_at IS
    'When the owner deleted the vault. A DELETED vault is invisible to the vault API and is purged by the retention job.';
