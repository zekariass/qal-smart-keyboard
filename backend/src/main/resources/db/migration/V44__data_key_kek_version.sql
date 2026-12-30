-- KEK re-wrap job (ADR 0005 amendment 2026-12-30, "Re-wrap job"). Google Cloud KMS rotates the key-encryption key by
-- adding key versions; a wrapped data key names the version that wrapped it only inside its ciphertext. This column
-- records that version in the clear, as the KMS reported it on wrap (Cloud KMS: the CryptoKeyVersion resource name
-- projects/../cryptoKeys/../cryptoKeyVersions/N; the local development KMS: its key id). The re-wrap job uses it to
-- find the data keys still wrapped under an old version, and the owner to see when none are left, so that the old
-- version can be disabled.
--
-- NULL: wrapped before this migration, or by a KMS that does not report versions. The job treats an unknown version
-- as old and re-wraps the row. A DESTROYED row keeps whatever it had; nothing reads it there.
ALTER TABLE user_data_keys ADD COLUMN kms_key_version VARCHAR(512);

COMMENT ON COLUMN user_data_keys.kms_key_version IS
    'KEK version that wrapped wrapped_dek, as reported by the KMS on wrap; NULL when not known. Not secret.';
