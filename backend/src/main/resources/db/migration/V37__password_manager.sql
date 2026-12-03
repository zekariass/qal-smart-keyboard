-- Zekey Password Manager: zero-knowledge encrypted vault sync and the backend-managed website catalogue.
--
-- Threat-model invariant: this schema stores NO plaintext credential fields. A vault row carries the KDF metadata and
-- two independently wrapped copies of the client's random Data Encryption Key; an entry row carries only the client's
-- AEAD nonce/ciphertext, sync revisions and timestamps. The server cannot decrypt either one.

CREATE TABLE password_vaults (
    id                              UUID PRIMARY KEY, -- client-generated random vault id; part of the client's entry AAD
    user_id                         UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    vault_status                    VARCHAR(16) NOT NULL DEFAULT 'ACTIVE'
                                    CHECK (vault_status IN ('ACTIVE', 'DELETED')),
    kdf_algorithm                   VARCHAR(20) NOT NULL CHECK (kdf_algorithm = 'ARGON2ID'),
    kdf_version                     INTEGER NOT NULL CHECK (kdf_version = 1),
    kdf_salt                        BYTEA NOT NULL CHECK (octet_length(kdf_salt) BETWEEN 16 AND 64),
    kdf_parameters                  JSONB NOT NULL,
    wrapped_dek_nonce               BYTEA NOT NULL CHECK (octet_length(wrapped_dek_nonce) = 12),
    wrapped_dek_ciphertext          BYTEA NOT NULL CHECK (octet_length(wrapped_dek_ciphertext) = 48),
    recovery_wrapped_dek_nonce      BYTEA NOT NULL CHECK (octet_length(recovery_wrapped_dek_nonce) = 12),
    recovery_wrapped_dek_ciphertext BYTEA NOT NULL CHECK (octet_length(recovery_wrapped_dek_ciphertext) = 48),
    crypto_version                  INTEGER NOT NULL CHECK (crypto_version = 1),
    revision                        BIGINT NOT NULL DEFAULT 0 CHECK (revision >= 0),
    created_at                      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at                      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_password_vault_kdf_parameters CHECK (
        jsonb_typeof(kdf_parameters) = 'object'
        AND (kdf_parameters->>'memoryKiB')::INTEGER BETWEEN 8192 AND 1048576
        AND (kdf_parameters->>'iterations')::INTEGER BETWEEN 1 AND 20
        AND (kdf_parameters->>'parallelism')::INTEGER BETWEEN 1 AND 8
    )
);

-- One live vault per account. A deleted row is retained only until the explicit delete transaction removes it; this
-- partial unique index is the invariant if a later retention policy keeps a tombstone.
CREATE UNIQUE INDEX ux_password_vaults_user_active
    ON password_vaults (user_id)
    WHERE vault_status = 'ACTIVE';

CREATE INDEX ix_password_vaults_user ON password_vaults (user_id);

COMMENT ON TABLE password_vaults IS
    'Zero-knowledge password vault sync metadata. KDF salt/parameters and wrapped DEKs only; never a master password, KEK, plaintext DEK or plaintext credential.';
COMMENT ON COLUMN password_vaults.wrapped_dek_ciphertext IS
    '32-byte client DEK wrapped with AES-256-GCM under the Argon2id master-password KEK (48 bytes including the GCM tag).';
COMMENT ON COLUMN password_vaults.recovery_wrapped_dek_ciphertext IS
    'The same client DEK wrapped under an HKDF-SHA-256 key derived from the random recovery secret.';

CREATE TABLE password_vault_entries (
    vault_id        UUID NOT NULL REFERENCES password_vaults(id) ON DELETE CASCADE,
    entry_id        UUID NOT NULL,
    nonce           BYTEA CHECK (nonce IS NULL OR octet_length(nonce) = 12),
    ciphertext      BYTEA CHECK (ciphertext IS NULL OR octet_length(ciphertext) BETWEEN 17 AND 131072),
    crypto_version  INTEGER NOT NULL CHECK (crypto_version = 1),
    -- Server-assigned from the vault-wide monotonically increasing revision sequence; also the incremental-sync cursor.
    revision        BIGINT NOT NULL CHECK (revision > 0),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    deleted_at      TIMESTAMPTZ,
    PRIMARY KEY (vault_id, entry_id),
    CONSTRAINT ck_password_entry_shape CHECK (
        (deleted_at IS NULL AND nonce IS NOT NULL AND ciphertext IS NOT NULL)
        OR (deleted_at IS NOT NULL AND nonce IS NULL AND ciphertext IS NULL)
    )
);

CREATE INDEX ix_password_vault_entries_sync
    ON password_vault_entries (vault_id, revision);

COMMENT ON TABLE password_vault_entries IS
    'Opaque client-encrypted vault entries and tombstones. nonce/ciphertext are one AEAD payload; the server has no plaintext username, password, URL or note.';
COMMENT ON COLUMN password_vault_entries.revision IS
    'Vault-wide mutation revision assigned by the server. Deletes keep a tombstone at a new revision.';

CREATE TABLE password_vault_devices (
    id                 UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    vault_id           UUID NOT NULL REFERENCES password_vaults(id) ON DELETE CASCADE,
    user_id            UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    device_id          UUID NOT NULL, -- client-generated random id of this installation for vault sync; not a hardware id
    device_name        VARCHAR(120) NOT NULL,
    platform           VARCHAR(20) NOT NULL CHECK (platform IN ('ANDROID')),
    status             VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'REVOKED')),
    last_sync_revision BIGINT NOT NULL DEFAULT 0 CHECK (last_sync_revision >= 0),
    last_sync_at       TIMESTAMPTZ,
    registered_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    revoked_at         TIMESTAMPTZ,
    CONSTRAINT ux_password_vault_device UNIQUE (vault_id, device_id),
    CONSTRAINT ck_password_device_revocation CHECK (
        (status = 'ACTIVE' AND revoked_at IS NULL) OR (status = 'REVOKED' AND revoked_at IS NOT NULL)
    )
);

CREATE INDEX ix_password_vault_devices_user ON password_vault_devices (user_id, vault_id);

COMMENT ON TABLE password_vault_devices IS
    'Installations authorised for encrypted vault sync. Revocation blocks subsequent sync calls that present that vault device id.';

CREATE TABLE password_vault_audit_events (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    vault_id    UUID, -- logical reference; vault rows may be explicitly deleted
    user_id     UUID, -- logical reference; retained for security investigation after row deletion
    device_id   UUID,
    event_type  VARCHAR(48) NOT NULL CHECK (event_type IN (
        'VAULT_CREATED', 'VAULT_CRYPTO_UPDATED', 'VAULT_DELETED',
        'DEVICE_REGISTERED', 'DEVICE_REVOKED', 'ENTRIES_MUTATED', 'VAULT_EXPORTED'
    )),
    metadata    JSONB NOT NULL DEFAULT '{}'::JSONB,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX ix_password_vault_audit_user ON password_vault_audit_events (user_id, created_at DESC);
CREATE INDEX ix_password_vault_audit_vault ON password_vault_audit_events (vault_id, created_at DESC);

COMMENT ON TABLE password_vault_audit_events IS
    'Security metadata of password-vault operations only. Never credential plaintext, encrypted payloads, keys or master-password material.';

-- Backend-managed global website catalogue. It is application data, separate from every user's encrypted vault.
CREATE TABLE password_website_catalog (
    id                      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    slug                    VARCHAR(80) NOT NULL UNIQUE CHECK (slug ~ '^[a-z0-9][a-z0-9-]{0,79}$'),
    name                    VARCHAR(100) NOT NULL,
    canonical_url           VARCHAR(500) NOT NULL,
    domains                 TEXT[] NOT NULL,
    category                VARCHAR(40) NOT NULL CHECK (category IN (
        'SOCIAL_MEDIA', 'EMAIL_AND_ACCOUNTS', 'SHOPPING', 'ENTERTAINMENT', 'WORK_AND_DEVELOPMENT', 'OTHER'
    )),
    icon_url                VARCHAR(500),
    android_package_names   TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[],
    signing_certificates    TEXT[] NOT NULL DEFAULT ARRAY[]::TEXT[],
    description             VARCHAR(500),
    is_verified             BOOLEAN NOT NULL DEFAULT FALSE,
    is_active               BOOLEAN NOT NULL DEFAULT TRUE,
    sort_order              INTEGER NOT NULL DEFAULT 1000,
    catalog_version         BIGINT NOT NULL CHECK (catalog_version > 0),
    created_at              TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    deleted_at              TIMESTAMPTZ,
    CONSTRAINT ck_password_website_arrays CHECK (
        cardinality(domains) BETWEEN 1 AND 20
        AND cardinality(android_package_names) <= 10
        AND cardinality(signing_certificates) <= 20
    )
);

CREATE INDEX ix_password_website_catalog_public
    ON password_website_catalog (category, sort_order, name)
    WHERE is_active AND deleted_at IS NULL;
CREATE INDEX ix_password_website_catalog_changes
    ON password_website_catalog (catalog_version);
CREATE INDEX ix_password_website_catalog_name
    ON password_website_catalog (lower(name));

COMMENT ON TABLE password_website_catalog IS
    'Global backend-managed catalogue of common websites for the password manager. Not user vault data; administrators can update it without an app release.';

CREATE TABLE password_website_catalog_state (
    singleton BOOLEAN PRIMARY KEY DEFAULT TRUE CHECK (singleton),
    version   BIGINT NOT NULL CHECK (version >= 0),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

INSERT INTO password_website_catalog_state (singleton, version) VALUES (TRUE, 1);

-- Administration role for catalogue editors. SUPER_ADMIN already matches '*' and needs no row.
INSERT INTO admin_roles (role_code, description, permissions)
VALUES ('PASSWORD_CATALOG_MANAGER', 'Manages the global password-manager website catalogue.',
        ARRAY['password_catalog:read', 'password_catalog:manage'])
ON CONFLICT (role_code) DO NOTHING;

-- Initial catalogue entries. Domains are curated official domains. Android package ids are informational until an
-- administrator supplies verified signing-certificate fingerprints and marks the entry verified; clients must not use
-- unverified package associations for credential delivery. Icons are official-site assets and can be replaced with
-- approved object-storage/CDN URLs by administrators without an app release.
INSERT INTO password_website_catalog
    (slug, name, canonical_url, domains, category, icon_url, android_package_names, signing_certificates,
     description, is_verified, is_active, sort_order, catalog_version)
VALUES
    ('facebook', 'Facebook', 'https://www.facebook.com', ARRAY['facebook.com','www.facebook.com','m.facebook.com'], 'SOCIAL_MEDIA', 'https://www.facebook.com/favicon.ico', ARRAY['com.facebook.katana'], ARRAY[]::TEXT[], 'Social network', FALSE, TRUE, 10, 1),
    ('instagram', 'Instagram', 'https://www.instagram.com', ARRAY['instagram.com','www.instagram.com'], 'SOCIAL_MEDIA', 'https://www.instagram.com/favicon.ico', ARRAY['com.instagram.android'], ARRAY[]::TEXT[], 'Photo and video social network', FALSE, TRUE, 20, 1),
    ('tiktok', 'TikTok', 'https://www.tiktok.com', ARRAY['tiktok.com','www.tiktok.com'], 'SOCIAL_MEDIA', 'https://www.tiktok.com/favicon.ico', ARRAY['com.zhiliaoapp.musically'], ARRAY[]::TEXT[], 'Short-video social network', FALSE, TRUE, 30, 1),
    ('x', 'X', 'https://x.com', ARRAY['x.com','www.x.com','twitter.com','www.twitter.com'], 'SOCIAL_MEDIA', 'https://x.com/favicon.ico', ARRAY['com.twitter.android'], ARRAY[]::TEXT[], 'Social network formerly Twitter', FALSE, TRUE, 40, 1),
    ('linkedin', 'LinkedIn', 'https://www.linkedin.com', ARRAY['linkedin.com','www.linkedin.com'], 'SOCIAL_MEDIA', 'https://www.linkedin.com/favicon.ico', ARRAY['com.linkedin.android'], ARRAY[]::TEXT[], 'Professional network', FALSE, TRUE, 50, 1),
    ('reddit', 'Reddit', 'https://www.reddit.com', ARRAY['reddit.com','www.reddit.com','old.reddit.com'], 'SOCIAL_MEDIA', 'https://www.reddit.com/favicon.ico', ARRAY['com.reddit.frontpage'], ARRAY[]::TEXT[], 'Discussion communities', FALSE, TRUE, 60, 1),
    ('snapchat', 'Snapchat', 'https://www.snapchat.com', ARRAY['snapchat.com','www.snapchat.com','accounts.snapchat.com'], 'SOCIAL_MEDIA', 'https://www.snapchat.com/favicon.ico', ARRAY['com.snapchat.android'], ARRAY[]::TEXT[], 'Messaging and stories', FALSE, TRUE, 70, 1),

    ('google', 'Google', 'https://accounts.google.com', ARRAY['google.com','www.google.com','accounts.google.com'], 'EMAIL_AND_ACCOUNTS', 'https://www.google.com/favicon.ico', ARRAY[]::TEXT[], ARRAY[]::TEXT[], 'Google account', FALSE, TRUE, 110, 1),
    ('gmail', 'Gmail', 'https://mail.google.com', ARRAY['gmail.com','mail.google.com','accounts.google.com'], 'EMAIL_AND_ACCOUNTS', 'https://ssl.gstatic.com/ui/v1/icons/mail/rfr/gmail.ico', ARRAY['com.google.android.gm'], ARRAY[]::TEXT[], 'Google email', FALSE, TRUE, 120, 1),
    ('microsoft', 'Microsoft', 'https://account.microsoft.com', ARRAY['microsoft.com','www.microsoft.com','account.microsoft.com','login.microsoftonline.com'], 'EMAIL_AND_ACCOUNTS', 'https://www.microsoft.com/favicon.ico', ARRAY[]::TEXT[], ARRAY[]::TEXT[], 'Microsoft account', FALSE, TRUE, 130, 1),
    ('outlook', 'Outlook', 'https://outlook.com', ARRAY['outlook.com','www.outlook.com','live.com','login.live.com'], 'EMAIL_AND_ACCOUNTS', 'https://outlook.com/favicon.ico', ARRAY['com.microsoft.outlook'], ARRAY[]::TEXT[], 'Microsoft email and calendar', FALSE, TRUE, 140, 1),
    ('yahoo', 'Yahoo', 'https://login.yahoo.com', ARRAY['yahoo.com','login.yahoo.com','mail.yahoo.com'], 'EMAIL_AND_ACCOUNTS', 'https://www.yahoo.com/favicon.ico', ARRAY['com.yahoo.mobile.client.android.mail'], ARRAY[]::TEXT[], 'Yahoo account and email', FALSE, TRUE, 150, 1),
    ('apple', 'Apple', 'https://appleid.apple.com', ARRAY['apple.com','appleid.apple.com','icloud.com','www.icloud.com'], 'EMAIL_AND_ACCOUNTS', 'https://www.apple.com/favicon.ico', ARRAY[]::TEXT[], ARRAY[]::TEXT[], 'Apple account', FALSE, TRUE, 160, 1),

    ('amazon', 'Amazon', 'https://www.amazon.com', ARRAY['amazon.com','www.amazon.com'], 'SHOPPING', 'https://www.amazon.com/favicon.ico', ARRAY['com.amazon.mshop.android.shopping'], ARRAY[]::TEXT[], 'Online shopping', FALSE, TRUE, 210, 1),
    ('ebay', 'eBay', 'https://www.ebay.com', ARRAY['ebay.com','www.ebay.com'], 'SHOPPING', 'https://www.ebay.com/favicon.ico', ARRAY['com.ebay.mobile'], ARRAY[]::TEXT[], 'Marketplace and auctions', FALSE, TRUE, 220, 1),
    ('aliexpress', 'AliExpress', 'https://www.aliexpress.com', ARRAY['aliexpress.com','www.aliexpress.com'], 'SHOPPING', 'https://www.aliexpress.com/favicon.ico', ARRAY['com.alibaba.aliexpresshd'], ARRAY[]::TEXT[], 'Online marketplace', FALSE, TRUE, 230, 1),
    ('etsy', 'Etsy', 'https://www.etsy.com', ARRAY['etsy.com','www.etsy.com'], 'SHOPPING', 'https://www.etsy.com/favicon.ico', ARRAY['com.etsy.android'], ARRAY[]::TEXT[], 'Handmade and vintage marketplace', FALSE, TRUE, 240, 1),

    ('netflix', 'Netflix', 'https://www.netflix.com', ARRAY['netflix.com','www.netflix.com'], 'ENTERTAINMENT', 'https://www.netflix.com/favicon.ico', ARRAY['com.netflix.mediaclient'], ARRAY[]::TEXT[], 'Streaming films and series', FALSE, TRUE, 310, 1),
    ('spotify', 'Spotify', 'https://www.spotify.com', ARRAY['spotify.com','www.spotify.com','accounts.spotify.com','open.spotify.com'], 'ENTERTAINMENT', 'https://www.spotify.com/favicon.ico', ARRAY['com.spotify.music'], ARRAY[]::TEXT[], 'Music and podcasts', FALSE, TRUE, 320, 1),
    ('youtube', 'YouTube', 'https://www.youtube.com', ARRAY['youtube.com','www.youtube.com','m.youtube.com'], 'ENTERTAINMENT', 'https://www.youtube.com/favicon.ico', ARRAY['com.google.android.youtube'], ARRAY[]::TEXT[], 'Video sharing', FALSE, TRUE, 330, 1),
    ('disney-plus', 'Disney+', 'https://www.disneyplus.com', ARRAY['disneyplus.com','www.disneyplus.com'], 'ENTERTAINMENT', 'https://www.disneyplus.com/favicon.ico', ARRAY['com.disney.disneyplus'], ARRAY[]::TEXT[], 'Streaming films and series', FALSE, TRUE, 340, 1),

    ('github', 'GitHub', 'https://github.com', ARRAY['github.com','www.github.com','gist.github.com'], 'WORK_AND_DEVELOPMENT', 'https://github.com/favicon.ico', ARRAY['com.github.android'], ARRAY[]::TEXT[], 'Source-code hosting and collaboration', FALSE, TRUE, 410, 1),
    ('gitlab', 'GitLab', 'https://gitlab.com', ARRAY['gitlab.com','www.gitlab.com'], 'WORK_AND_DEVELOPMENT', 'https://gitlab.com/favicon.ico', ARRAY[]::TEXT[], ARRAY[]::TEXT[], 'DevOps and source-code hosting', FALSE, TRUE, 420, 1),
    ('microsoft-365', 'Microsoft 365', 'https://www.microsoft365.com', ARRAY['microsoft365.com','www.microsoft365.com','office.com','www.office.com','login.microsoftonline.com'], 'WORK_AND_DEVELOPMENT', 'https://www.microsoft365.com/favicon.ico', ARRAY['com.microsoft.office.officehubrow'], ARRAY[]::TEXT[], 'Office documents and collaboration', FALSE, TRUE, 430, 1),
    ('slack', 'Slack', 'https://slack.com', ARRAY['slack.com','www.slack.com'], 'WORK_AND_DEVELOPMENT', 'https://slack.com/favicon.ico', ARRAY['com.slack'], ARRAY[]::TEXT[], 'Work messaging', FALSE, TRUE, 440, 1),
    ('notion', 'Notion', 'https://www.notion.so', ARRAY['notion.so','www.notion.so'], 'WORK_AND_DEVELOPMENT', 'https://www.notion.so/favicon.ico', ARRAY['com.notion.id'], ARRAY[]::TEXT[], 'Notes and workspace', FALSE, TRUE, 450, 1);
