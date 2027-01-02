package com.qalsmartkeyboard.platform.crypto.internal;

import java.net.URI;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.client.RestClient;

import com.github.kagkarlsson.scheduler.task.helper.RecurringTask;
import com.github.kagkarlsson.scheduler.task.helper.Tasks;
import com.github.kagkarlsson.scheduler.task.schedule.Schedules;
import com.qalsmartkeyboard.platform.crypto.DataKeyRewrap;
import com.qalsmartkeyboard.platform.crypto.UserDataEncryption;
import com.qalsmartkeyboard.platform.crypto.kms.Aes256Gcm;
import com.qalsmartkeyboard.platform.crypto.kms.CloudKeyManagementService;
import com.qalsmartkeyboard.platform.crypto.kms.CloudKmsClient;
import com.qalsmartkeyboard.platform.crypto.kms.GoogleCloudKmsClient;
import com.qalsmartkeyboard.platform.crypto.kms.KeyManagementService;
import com.qalsmartkeyboard.platform.crypto.kms.LocalDevKeyManagementService;
import com.qalsmartkeyboard.platform.google.GoogleAccessTokens;
import com.qalsmartkeyboard.platform.google.GoogleMetadataServerTokens;
import com.qalsmartkeyboard.platform.google.GoogleServiceAccountTokens;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * Wires the KMS adapter and {@link UserDataEncryption}. Fails closed at startup: no provider, a local KMS in a
 * production-like profile, a local KMS without a KEK (unless the dev-only ephemeral switch is on), or incomplete
 * Google Cloud KMS settings all stop the application.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CryptoProperties.class)
class CryptoConfiguration {

	/** Profiles in which the local development KMS is refused, whatever else is configured. */
	static final String PRODUCTION_LIKE_PROFILES = "prod | production | staging";

	private static final Logger log = LoggerFactory.getLogger(CryptoConfiguration.class);

	/** Not a bean, so no other module picks it up by type. Thread-safe and non-blocking. */
	private final SecureRandom random = new SecureRandom();

	@Bean
	KeyManagementService keyManagementService(CryptoProperties properties, Environment environment,
			ObjectProvider<CloudKmsClient> cloudClient) {
		String provider = properties.kms().provider();
		if (provider == null || provider.isBlank()) {
			throw new IllegalStateException(
					"qal.crypto.kms.provider is not set (env ZEKEY_KMS_PROVIDER): use 'cloud', or 'local' for development");
		}
		return switch (provider.trim().toLowerCase(Locale.ROOT)) {
			case "local" -> localKms(properties.localKms(), environment, random);
			case "cloud" -> cloudKms(properties.cloudKms(), cloudClient);
			default -> throw new IllegalStateException("Unknown qal.crypto.kms.provider; use 'cloud' or 'local'");
		};
	}

	/**
	 * The Google Cloud KMS client, only for {@code provider=cloud}. A {@link CloudKmsClient} bean registered before this
	 * configuration (tests) takes its place.
	 */
	@Bean
	@Conditional(CloudProviderSelected.class)
	@ConditionalOnMissingBean(CloudKmsClient.class)
	CloudKmsClient googleCloudKmsClient(CryptoProperties properties, Environment environment,
			ObjectProvider<Clock> clock) {
		return googleCloudKms(properties.cloudKms(),
				environment.acceptsProfiles(Profiles.of(PRODUCTION_LIKE_PROFILES)), clock.getIfAvailable(Clock::systemUTC));
	}

	/** {@code qal.crypto.kms.provider} is {@code cloud}, compared as {@link #keyManagementService} does. */
	static final class CloudProviderSelected implements Condition {

		@Override
		public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
			String provider = context.getEnvironment().getProperty("qal.crypto.kms.provider");
			return provider != null && provider.trim().equalsIgnoreCase("cloud");
		}
	}

	@Bean
	UserDataEncryption userDataEncryption(JdbcClient jdbcClient, KeyManagementService keyManagementService,
			PlatformTransactionManager transactionManager, CryptoProperties properties) {
		DataKeyCache cache = new DataKeyCache(properties.dekCache().maxEntries(), properties.dekCache().ttl(),
				InstantSource.system());
		return new EnvelopeEncryptionService(new JdbcUserDataKeyStore(jdbcClient), keyManagementService, cache,
				transactionManager, random);
	}

	/** The KEK re-wrap job (ADR 0005 amendment 2026-12-30); its background thread stops with the context. */
	@Bean
	DataKeyRewrap dataKeyRewrap(JdbcClient jdbcClient, DataSource dataSource, KeyManagementService keyManagementService,
			PlatformTransactionManager transactionManager, CryptoProperties properties,
			ObjectProvider<MeterRegistry> meters) {
		CryptoProperties.Rewrap rewrap = properties.rewrap();
		return new KekRewrapJob(new JdbcUserDataKeyStore(jdbcClient), keyManagementService, transactionManager,
				new AdvisoryRunLock(dataSource), rewrap.batchSize(), rewrap.batchPause(), meters.getIfAvailable());
	}

	/** db-scheduler task name of the scheduled re-wrap. */
	static final String REWRAP_TASK = "crypto-kek-rewrap";

	/**
	 * The scheduled re-wrap, only with {@code qal.crypto.rewrap.enabled=true}. The task only starts a run on the job's
	 * own thread, so a long run never holds up the shared db-scheduler thread (outbox and the other tasks).
	 */
	@Bean
	@ConditionalOnProperty(prefix = "qal.crypto.rewrap", name = "enabled", havingValue = "true")
	RecurringTask<Void> kekRewrapTask(DataKeyRewrap rewrap, CryptoProperties properties) {
		return Tasks.recurring(REWRAP_TASK, Schedules.cron(properties.rewrap().cron(), ZoneOffset.UTC))
				.execute((instance, context) -> {
					if (rewrap.start() == DataKeyRewrap.StartOutcome.ALREADY_RUNNING) {
						log.info("Scheduled KEK re-wrap not started: a run is going on already");
					}
				});
	}

	static LocalDevKeyManagementService localKms(CryptoProperties.LocalKms settings, Environment environment,
			SecureRandom random) {
		if (environment.acceptsProfiles(Profiles.of(PRODUCTION_LIKE_PROFILES))) {
			throw new IllegalStateException(
					"The local development KMS is refused under the prod/production/staging profiles; use qal.crypto.kms.provider=cloud");
		}
		String encoded = settings.kek();
		if (encoded != null && !encoded.isBlank()) {
			byte[] kek;
			try {
				kek = Base64.getDecoder().decode(encoded.trim());
			} catch (IllegalArgumentException e) {
				throw new IllegalStateException("qal.crypto.local-kms.kek is not valid base64");
			}
			try {
				if (kek.length != Aes256Gcm.KEY_BYTES) {
					throw new IllegalStateException("qal.crypto.local-kms.kek must decode to exactly 32 bytes");
				}
				return new LocalDevKeyManagementService(LocalDevKeyManagementService.KEY_ID_PREFIX + settings.kekId(),
						kek, random);
			} finally {
				Arrays.fill(kek, (byte) 0);
			}
		}
		if (settings.allowEphemeralKek()) {
			byte[] kek = new byte[Aes256Gcm.KEY_BYTES];
			random.nextBytes(kek);
			byte[] suffix = new byte[4];
			random.nextBytes(suffix);
			String keyId = LocalDevKeyManagementService.KEY_ID_PREFIX + "ephemeral-" + HexFormat.of().formatHex(suffix);
			log.warn("Local dev KMS uses an EPHEMERAL key-encryption key ({}); encrypted user data will be unreadable "
					+ "after a restart. Never use this outside development and tests.", keyId);
			try {
				return new LocalDevKeyManagementService(keyId, kek, random);
			} finally {
				Arrays.fill(kek, (byte) 0);
			}
		}
		throw new IllegalStateException("qal.crypto.kms.provider=local needs qal.crypto.local-kms.kek "
				+ "(env ZEKEY_LOCAL_KMS_KEK, base64 of 32 random bytes); "
				+ "qal.crypto.local-kms.allow-ephemeral-kek=true is for development and tests only");
	}

	private static CloudKeyManagementService cloudKms(CryptoProperties.CloudKms settings,
			ObjectProvider<CloudKmsClient> cloudClient) {
		CloudKmsClient client = cloudClient.getIfAvailable();
		if (client == null) {
			throw new IllegalStateException("qal.crypto.kms.provider=cloud needs a CloudKmsClient bean (see ADR 0005)");
		}
		if (settings.keyName() == null || settings.keyName().isBlank()) {
			throw new IllegalStateException("qal.crypto.kms.provider=cloud needs qal.crypto.cloud-kms.key-name");
		}
		return new CloudKeyManagementService(client, settings.keyName().trim());
	}

	// ------------------------------------------------------------------ Google Cloud KMS

	private static final String CLOUD = "qal.crypto.cloud-kms.";
	private static final Duration MAX_TIMEOUT = Duration.ofSeconds(30);
	private static final GoogleServiceAccountTokens.KeyFileSetting CLOUD_KMS_KEY_FILE =
			new GoogleServiceAccountTokens.KeyFileSetting("Cloud KMS", CLOUD + "credentials-file",
					"ZEKEY_CLOUD_KMS_CREDENTIALS_FILE");

	/**
	 * Validates the settings and builds the client. Every problem is an {@link IllegalStateException} that names the
	 * property and the env var, never a value from the key file.
	 *
	 * @param productionLike https is required for the API and the token endpoint
	 */
	static GoogleCloudKmsClient googleCloudKms(CryptoProperties.CloudKms settings, boolean productionLike,
			Clock clock) {
		String keyName = settings.keyName() == null ? "" : settings.keyName().strip();
		if (keyName.isEmpty()) {
			throw new IllegalStateException("qal.crypto.kms.provider=cloud needs qal.crypto.cloud-kms.key-name "
					+ "(env ZEKEY_CLOUD_KMS_KEY_NAME)");
		}
		if (!GoogleCloudKmsClient.KEY_NAME.matcher(keyName).matches()) {
			throw new IllegalStateException("qal.crypto.cloud-kms.key-name (env ZEKEY_CLOUD_KMS_KEY_NAME) must be a Cloud "
					+ "KMS CryptoKey name: projects/*/locations/*/keyRings/*/cryptoKeys/* (no /cryptoKeyVersions/ part)");
		}
		URI api = httpsUrl(blankOr(settings.apiBaseUrl(), GoogleCloudKmsClient.DEFAULT_API_BASE_URL),
				CLOUD + "api-base-url", "ZEKEY_CLOUD_KMS_API_BASE_URL", productionLike);
		Duration connectTimeout = timeout(settings.connectTimeout(), Duration.ofSeconds(2), "connect-timeout",
				"ZEKEY_CLOUD_KMS_CONNECT_TIMEOUT");
		Duration readTimeout = timeout(settings.readTimeout(), Duration.ofSeconds(5), "read-timeout",
				"ZEKEY_CLOUD_KMS_READ_TIMEOUT");
		boolean hasFile = settings.credentialsFile() != null && !settings.credentialsFile().isBlank();
		if (hasFile && settings.useMetadataServer()) {
			throw new IllegalStateException("qal.crypto.cloud-kms.credentials-file and "
					+ "qal.crypto.cloud-kms.use-metadata-server are both set: choose one credential source "
					+ "(env ZEKEY_CLOUD_KMS_CREDENTIALS_FILE or ZEKEY_CLOUD_KMS_USE_METADATA_SERVER=true)");
		}
		if (!hasFile && !settings.useMetadataServer()) {
			throw new IllegalStateException("qal.crypto.kms.provider=cloud needs credentials: set "
					+ "ZEKEY_CLOUD_KMS_CREDENTIALS_FILE (a service-account JSON key file) or "
					+ "ZEKEY_CLOUD_KMS_USE_METADATA_SERVER=true (on Cloud Run or Compute Engine)");
		}
		RestClient client = GoogleCloudKmsClient.restClient(connectTimeout, readTimeout);
		GoogleAccessTokens tokens;
		String source;
		if (hasFile) {
			GoogleServiceAccountTokens.Key key = GoogleServiceAccountTokens.readKey(settings.credentialsFile(),
					CLOUD_KMS_KEY_FILE);
			URI tokenUri = httpsUrl(key.tokenUri() != null ? key.tokenUri().toString()
					: GoogleServiceAccountTokens.DEFAULT_TOKEN_URI.toString(),
					"credentials-file token_uri", "ZEKEY_CLOUD_KMS_CREDENTIALS_FILE", productionLike);
			tokens = new GoogleServiceAccountTokens(key, tokenUri, GoogleCloudKmsClient.SCOPE, CLOUD_KMS_KEY_FILE,
					client, clock);
			source = "service-account key file";
		}
		else {
			URI metadata = metadataUrl(blankOr(settings.metadataServerUrl(),
					GoogleMetadataServerTokens.DEFAULT_BASE_URL.toString()), productionLike);
			tokens = new GoogleMetadataServerTokens(metadata, "Cloud KMS", "check that the service runs on Cloud Run or "
					+ "Compute Engine with a service account (and, on Compute Engine, the cloud-platform access scope)",
					client, clock);
			source = "metadata server";
		}
		log.info("Google Cloud KMS client enabled (credentials: {}, timeouts {}/{})", source, connectTimeout,
				readTimeout);
		return new GoogleCloudKmsClient(api, tokens, client);
	}

	private static String blankOr(String value, String fallback) {
		return value == null || value.isBlank() ? fallback : value.strip();
	}

	private static Duration timeout(Duration value, Duration fallback, String property, String env) {
		if (value == null) {
			return fallback;
		}
		if (value.isZero() || value.isNegative() || value.compareTo(MAX_TIMEOUT) > 0) {
			throw new IllegalStateException(CLOUD + property + " (env " + env + ") must be more than 0 and at most 30s");
		}
		return value;
	}

	/**
	 * An absolute http(s) URL without query, fragment or user info. https is required under the production-like
	 * profiles; elsewhere plain http only to a loopback host (tests), because an access token or a signed assertion
	 * goes there.
	 */
	static URI httpsUrl(String value, String property, String env, boolean productionLike) {
		URI uri = parse(value);
		String scheme = uri == null || uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
		if (uri == null || !(scheme.equals("https") || scheme.equals("http"))) {
			throw new IllegalStateException(CLOUD + property + " must be an absolute https URL without query (env " + env
					+ ")");
		}
		if (scheme.equals("http") && (productionLike || !loopback(uri.getHost()))) {
			throw new IllegalStateException(CLOUD + property + " must use https (env " + env + "); plain http is "
					+ "allowed only to a loopback host and never under the prod/production/staging profiles");
		}
		return uri;
	}

	/**
	 * The metadata server is plain http on a link-local address by design (nothing secret is sent there): only
	 * {@code metadata.google.internal} or {@code 169.254.169.254}, or a loopback host for tests outside the
	 * production-like profiles.
	 */
	static URI metadataUrl(String value, boolean productionLike) {
		URI uri = parse(value);
		String scheme = uri == null || uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
		String host = uri == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
		boolean google = host.equals("metadata.google.internal") || host.equals("169.254.169.254");
		if (uri == null || !(scheme.equals("http") || scheme.equals("https"))
				|| !(google || (!productionLike && loopback(host)))) {
			throw new IllegalStateException(CLOUD + "metadata-server-url must be http://metadata.google.internal "
					+ "(the default), http://169.254.169.254, or a loopback URL outside the prod/production/staging profiles");
		}
		return uri;
	}

	private static URI parse(String value) {
		try {
			URI uri = URI.create(value.strip());
			if (uri.getHost() == null || uri.getRawQuery() != null || uri.getRawFragment() != null
					|| uri.getRawUserInfo() != null) {
				return null;
			}
			return uri;
		}
		catch (IllegalArgumentException e) {
			return null;
		}
	}

	private static boolean loopback(String host) {
		String h = host == null ? "" : host.toLowerCase(Locale.ROOT);
		return h.equals("localhost") || h.startsWith("127.") || h.equals("[::1]") || h.equals("::1");
	}
}
