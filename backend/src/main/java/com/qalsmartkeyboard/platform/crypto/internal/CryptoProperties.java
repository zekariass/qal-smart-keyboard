package com.qalsmartkeyboard.platform.crypto.internal;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code qal.crypto.*} settings (see backend/README.md and ADR 0005).
 *
 * @param kms      which KMS adapter wraps data keys
 * @param localKms settings of the development KMS ({@code provider=local})
 * @param cloudKms settings of the cloud KMS adapter ({@code provider=cloud})
 * @param dekCache in-memory cache of unwrapped data keys
 * @param rewrap   the KEK re-wrap job (ADR 0005 amendment 2026-12-30)
 */
@ConfigurationProperties("qal.crypto")
public record CryptoProperties(
		@DefaultValue Kms kms,
		@DefaultValue LocalKms localKms,
		@DefaultValue CloudKms cloudKms,
		@DefaultValue DekCache dekCache,
		@DefaultValue Rewrap rewrap) {

	/** @param provider {@code local} (development/tests only) or {@code cloud}; no default, startup fails if unset */
	public record Kms(String provider) {
	}

	/**
	 * @param kek               base64 of a 32-byte key-encryption key (env {@code ZEKEY_LOCAL_KMS_KEK}); never commit one
	 * @param kekId             identifier stored as {@code local:<kekId>} in {@code kms_key_id}
	 * @param allowEphemeralKek DEV/TEST ONLY: when no KEK is set, generate a random one at startup (data is
	 *                          unreadable after a restart)
	 */
	public record LocalKms(String kek, @DefaultValue("dev-1") String kekId,
			@DefaultValue("false") boolean allowEphemeralKek) {

		/** Never prints the KEK. */
		@Override
		public String toString() {
			return "LocalKms[kek=" + (kek == null || kek.isBlank() ? "<unset>" : "<redacted>") + ", kekId=" + kekId
					+ ", allowEphemeralKek=" + allowEphemeralKek + "]";
		}
	}

	/**
	 * Google Cloud KMS ({@code provider=cloud}, ADR 0005 amendment 2026-12-30). Exactly one credential source:
	 * {@code credentialsFile} or {@code useMetadataServer}.
	 *
	 * @param keyName           CryptoKey resource name used for new wraps, {@code projects/../cryptoKeys/..} (env
	 *                          {@code ZEKEY_CLOUD_KMS_KEY_NAME})
	 * @param credentialsFile   path of a service-account JSON key file (env {@code ZEKEY_CLOUD_KMS_CREDENTIALS_FILE});
	 *                          never in the repository
	 * @param useMetadataServer take the token of the instance's service account from the Compute Engine / Cloud Run
	 *                          metadata server (env {@code ZEKEY_CLOUD_KMS_USE_METADATA_SERVER})
	 * @param apiBaseUrl        Cloud KMS API origin (env {@code ZEKEY_CLOUD_KMS_API_BASE_URL}); blank =
	 *                          {@code https://cloudkms.googleapis.com}
	 * @param metadataServerUrl metadata server origin, for tests; blank = {@code http://metadata.google.internal}
	 * @param connectTimeout    HTTP connect timeout (env {@code ZEKEY_CLOUD_KMS_CONNECT_TIMEOUT}), at most 30s
	 * @param readTimeout       HTTP read timeout (env {@code ZEKEY_CLOUD_KMS_READ_TIMEOUT}), at most 30s
	 */
	public record CloudKms(String keyName, String credentialsFile, @DefaultValue("false") boolean useMetadataServer,
			String apiBaseUrl, String metadataServerUrl, @DefaultValue("2s") Duration connectTimeout,
			@DefaultValue("5s") Duration readTimeout) {

		/** Never prints the key file path. */
		@Override
		public String toString() {
			return "CloudKms[keyName=" + keyName + ", credentialsFile="
					+ (credentialsFile == null || credentialsFile.isBlank() ? "<unset>" : "<set>")
					+ ", useMetadataServer=" + useMetadataServer + ", apiBaseUrl=" + apiBaseUrl + ", metadataServerUrl="
					+ metadataServerUrl + ", connectTimeout=" + connectTimeout + ", readTimeout=" + readTimeout + "]";
		}
	}

	/**
	 * @param maxEntries maximum cached data keys; 0 disables the cache
	 * @param ttl        lifetime of a cached key; 0 disables the cache
	 */
	public record DekCache(@DefaultValue("10000") int maxEntries, @DefaultValue("5m") Duration ttl) {
	}

	/**
	 * The KEK re-wrap job: wraps every data key again under the KMS key's current primary version, so old versions can
	 * be disabled (ADR 0005 amendment 2026-12-30). An admin can start a run whatever {@code enabled} says.
	 *
	 * @param enabled    run it on a schedule (env {@code ZEKEY_KMS_REWRAP_ENABLED}); {@code application.yaml} turns it on
	 * @param cron       when the scheduled run starts (Spring cron, six fields, UTC; env {@code ZEKEY_KMS_REWRAP_CRON})
	 * @param batchSize  rows read per batch (env {@code ZEKEY_KMS_REWRAP_BATCH_SIZE}); every row has its own transaction
	 * @param batchPause wait between two batches, to spare the KMS and the database (env
	 *                   {@code ZEKEY_KMS_REWRAP_BATCH_PAUSE})
	 */
	public record Rewrap(@DefaultValue("false") boolean enabled, @DefaultValue("0 30 3 * * *") String cron,
			@DefaultValue("100") int batchSize, @DefaultValue("100ms") Duration batchPause) {

		public Rewrap {
			if (batchSize < 1 || batchSize > 10_000) {
				throw new IllegalArgumentException("qal.crypto.rewrap.batch-size must be 1-10000");
			}
			if (batchPause == null || batchPause.isNegative() || batchPause.compareTo(Duration.ofMinutes(1)) > 0) {
				throw new IllegalArgumentException("qal.crypto.rewrap.batch-pause must be 0-1m");
			}
		}
	}
}
