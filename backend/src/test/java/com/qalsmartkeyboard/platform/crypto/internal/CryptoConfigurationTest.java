package com.qalsmartkeyboard.platform.crypto.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

import com.github.kagkarlsson.scheduler.task.helper.RecurringTask;
import com.qalsmartkeyboard.platform.crypto.DataKeyRewrap;
import com.qalsmartkeyboard.platform.crypto.UserDataEncryption;
import com.qalsmartkeyboard.platform.crypto.kms.CloudKeyManagementService;
import com.qalsmartkeyboard.platform.crypto.kms.CloudKmsClient;
import com.qalsmartkeyboard.platform.crypto.kms.GoogleCloudKmsClient;
import com.qalsmartkeyboard.platform.crypto.kms.KeyManagementService;
import com.qalsmartkeyboard.platform.google.GoogleTestKeys;
import com.qalsmartkeyboard.testsupport.logging.CapturedLogs;

/** Startup fails closed on every unsafe or incomplete KMS configuration. */
class CryptoConfigurationTest {

	private static final String KEK = Base64.getEncoder().encodeToString(randomBytes(32));

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withUserConfiguration(CryptoConfiguration.class)
			.withBean(JdbcClient.class, () -> mock(JdbcClient.class))
			.withBean(DataSource.class, () -> mock(DataSource.class))
			.withBean(PlatformTransactionManager.class, NoOpTransactionManager::new);

	private static byte[] randomBytes(int n) {
		byte[] bytes = new byte[n];
		new SecureRandom().nextBytes(bytes);
		return bytes;
	}

	private static void assertStartupFails(AssertableApplicationContext context, String messagePart) {
		assertThat(context).hasFailed();
		assertThat(context.getStartupFailure()).rootCause().hasMessageContaining(messagePart);
		assertThat(context.getStartupFailure()).rootCause().message().doesNotContain(KEK);
	}

	@Test
	void noProviderFailsStartup() {
		runner.run(context -> assertStartupFails(context, "qal.crypto.kms.provider is not set"));
	}

	/** ADR 0005 amendment 2026-12-30: the re-wrap job always exists (admin start), its schedule only when enabled. */
	@Test
	void theRewrapJobIsScheduledOnlyWhenEnabled() {
		ApplicationContextRunner local = runner.withPropertyValues("qal.crypto.kms.provider=local",
				"qal.crypto.local-kms.kek=" + KEK);
		local.run(context -> assertThat(context).hasNotFailed().hasSingleBean(DataKeyRewrap.class)
				.doesNotHaveBean(RecurringTask.class));
		local.withPropertyValues("qal.crypto.rewrap.enabled=true").run(context -> {
			assertThat(context).hasNotFailed().hasSingleBean(RecurringTask.class);
			assertThat(context.getBean(RecurringTask.class).getName()).isEqualTo(CryptoConfiguration.REWRAP_TASK);
		});
		local.withPropertyValues("qal.crypto.rewrap.batch-size=0")
				.run(context -> assertStartupFails(context, "qal.crypto.rewrap.batch-size must be 1-10000"));
		local.withPropertyValues("qal.crypto.rewrap.batch-pause=-1s")
				.run(context -> assertStartupFails(context, "qal.crypto.rewrap.batch-pause must be 0-1m"));
	}

	@Test
	void unknownProviderFailsStartup() {
		runner.withPropertyValues("qal.crypto.kms.provider=vault")
				.run(context -> assertStartupFails(context, "Unknown qal.crypto.kms.provider"));
	}

	@Test
	void localKmsWithAConfiguredKek() {
		runner.withPropertyValues("qal.crypto.kms.provider=local", "qal.crypto.local-kms.kek=" + KEK)
				.run(context -> {
					assertThat(context).hasNotFailed().hasSingleBean(UserDataEncryption.class);
					assertThat(context.getBean(KeyManagementService.class).activeKeyId()).isEqualTo("local:dev-1");
				});
	}

	@ParameterizedTest
	@ValueSource(strings = { "prod", "production", "staging", "worker,prod" })
	void localKmsIsRefusedInProductionLikeProfiles(String profiles) {
		runner.withPropertyValues("spring.profiles.active=" + profiles, "qal.crypto.kms.provider=local",
				"qal.crypto.local-kms.kek=" + KEK, "qal.crypto.local-kms.allow-ephemeral-kek=true")
				.run(context -> assertStartupFails(context, "refused under the prod/production/staging profiles"));
	}

	@Test
	void localKmsWithoutKekFailsUnlessEphemeralIsExplicitlyAllowed() {
		runner.withPropertyValues("qal.crypto.kms.provider=local")
				.run(context -> assertStartupFails(context, "needs qal.crypto.local-kms.kek"));

		runner.withPropertyValues("qal.crypto.kms.provider=local", "qal.crypto.local-kms.allow-ephemeral-kek=true")
				.run(context -> {
					assertThat(context).hasNotFailed();
					assertThat(context.getBean(KeyManagementService.class).activeKeyId())
							.matches("local:ephemeral-[0-9a-f]{8}");
				});
	}

	@Test
	void localKmsRejectsBadKeks() {
		String shortKek = Base64.getEncoder().encodeToString(randomBytes(16));
		runner.withPropertyValues("qal.crypto.kms.provider=local", "qal.crypto.local-kms.kek=" + shortKek)
				.run(context -> assertStartupFails(context, "exactly 32 bytes"));
		runner.withPropertyValues("qal.crypto.kms.provider=local", "qal.crypto.local-kms.kek=not*base64")
				.run(context -> assertStartupFails(context, "not valid base64"));
	}

	@Test
	void aCloudKmsClientBeanOfItsOwnStillNeedsAKeyName() {
		ApplicationContextRunner withClient = runner.withBean(CloudKmsClient.class, () -> new CloudKmsClient() {
			@Override
			public byte[] encrypt(String keyName, byte[] plaintext, Map<String, String> context) {
				return plaintext;
			}

			@Override
			public byte[] decrypt(String keyName, byte[] ciphertext, Map<String, String> context) {
				return ciphertext;
			}
		});
		withClient.withPropertyValues("qal.crypto.kms.provider=cloud")
				.run(context -> assertStartupFails(context, "needs qal.crypto.cloud-kms.key-name"));
		withClient.withPropertyValues("qal.crypto.kms.provider=cloud", "qal.crypto.cloud-kms.key-name=" + CLOUD_KEY)
				.run(context -> {
					assertThat(context).hasNotFailed().hasSingleBean(CloudKmsClient.class);
					assertThat(context.getBean(CloudKmsClient.class)).isNotInstanceOf(GoogleCloudKmsClient.class);
					assertThat(context.getBean(KeyManagementService.class).activeKeyId()).endsWith("cryptoKeys/user-dek");
				});
	}

	// ---------------------------------------------------------------- Google Cloud KMS (ADR 0005 amendment 2026-12-30)

	private static final String CLOUD_KEY = "projects/zekey-prod/locations/europe-west1/keyRings/zekey/cryptoKeys/user-dek";
	private static final String C = "qal.crypto.cloud-kms.";

	@TempDir
	static Path dir;

	private static String keyFile(String tokenUri) {
		return GoogleTestKeys.writeKeyFile(dir, "kms-" + Integer.toHexString(tokenUri.hashCode()) + ".json", tokenUri)
				.toString();
	}

	private static String[] cloud(String... extra) {
		String[] base = { "qal.crypto.kms.provider=cloud", C + "key-name=" + CLOUD_KEY,
				C + "credentials-file=" + keyFile("https://oauth2.googleapis.com/token") };
		String[] all = Arrays.copyOf(base, base.length + extra.length);
		System.arraycopy(extra, 0, all, base.length, extra.length);
		return all;
	}

	@ParameterizedTest
	@ValueSource(strings = { "default", "prod", "production", "staging" })
	void cloudWithAKeyFileRegistersTheGoogleClient(String profile) {
		String file = keyFile("https://oauth2.googleapis.com/token");
		try (CapturedLogs logs = new CapturedLogs()) {
			runner.withPropertyValues(cloud(C + "credentials-file=" + file))
					.withInitializer(c -> c.getEnvironment().setActiveProfiles(profile)).run(context -> {
						assertThat(context).hasNotFailed().hasSingleBean(CloudKmsClient.class);
						assertThat(context.getBean(CloudKmsClient.class)).isInstanceOf(GoogleCloudKmsClient.class)
								.asString().contains("https://cloudkms.googleapis.com")
								.doesNotContain(GoogleTestKeys.CLIENT_EMAIL);
						assertThat(context.getBean(KeyManagementService.class)).isInstanceOf(CloudKeyManagementService.class);
						assertThat(context.getBean(KeyManagementService.class).activeKeyId()).isEqualTo(CLOUD_KEY);
						assertThat(context.getBean(CryptoProperties.class).toString()).doesNotContain(file);
					});
			assertThat(logs.texts()).anyMatch(t -> t.contains("Google Cloud KMS client enabled"));
			assertThat(logs.texts()).noneMatch(t -> t.contains(file) || t.contains(GoogleTestKeys.CLIENT_EMAIL));
		}
	}

	@Test
	void cloudWithTheMetadataServerRegistersTheGoogleClient() {
		runner.withPropertyValues("qal.crypto.kms.provider=Cloud ", C + "key-name=" + CLOUD_KEY,
				C + "use-metadata-server=true").withInitializer(c -> c.getEnvironment().setActiveProfiles("prod"))
				.run(context -> {
					assertThat(context).hasNotFailed();
					assertThat(context.getBean(CloudKmsClient.class)).isInstanceOf(GoogleCloudKmsClient.class)
							.asString().contains("metadata.google.internal");
				});
	}

	@Test
	void noGoogleClientForTheLocalKms() {
		runner.withPropertyValues("qal.crypto.kms.provider=local", "qal.crypto.local-kms.kek=" + KEK,
				C + "key-name=" + CLOUD_KEY, C + "use-metadata-server=true")
				.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(CloudKmsClient.class));
	}

	@Test
	void aMissingOrMalformedKeyNameStopsStartup() {
		runner.withPropertyValues("qal.crypto.kms.provider=cloud", C + "use-metadata-server=true")
				.run(context -> assertStartupFails(context, "needs qal.crypto.cloud-kms.key-name"));
		for (String bad : new String[] { "k", "arn:aws:kms:eu-west-1:111122223333:key/abc",
				CLOUD_KEY + "/cryptoKeyVersions/1", "projects/p/locations/l/keyRings/r/cryptoKeys/", "/" + CLOUD_KEY,
				"projects/p/locations/l/keyRings/r/cryptoKeys/k k" }) {
			runner.withPropertyValues(cloud(C + "key-name=" + bad))
					.run(context -> assertStartupFails(context, "projects/*/locations/*/keyRings/*/cryptoKeys/*"));
		}
	}

	@Test
	void credentialsAreRequiredAndExactlyOneSource() {
		runner.withPropertyValues("qal.crypto.kms.provider=cloud", C + "key-name=" + CLOUD_KEY)
				.run(context -> assertStartupFails(context, "ZEKEY_CLOUD_KMS_USE_METADATA_SERVER=true"));
		runner.withPropertyValues(cloud(C + "use-metadata-server=true"))
				.run(context -> assertStartupFails(context, "choose one credential source"));
	}

	@Test
	void aMissingOrMalformedKeyFileStopsStartupWithoutQuotingIt() {
		runner.withPropertyValues(cloud(C + "credentials-file=" + dir.resolve("missing.json")))
				.run(context -> assertStartupFails(context, "ZEKEY_CLOUD_KMS_CREDENTIALS_FILE"));
		String secretish = "PRIVATE-MATERIAL-DO-NOT-ECHO";
		Path garbage = dir.resolve("garbage.json");
		try {
			java.nio.file.Files.writeString(garbage, "{\"private_key\": \"" + secretish + "\" , oops");
		}
		catch (java.io.IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
		runner.withPropertyValues(cloud(C + "credentials-file=" + garbage)).run(context -> {
			assertStartupFails(context, "The Cloud KMS service-account key file cannot be read as JSON");
			assertThat(context.getStartupFailure()).rootCause().message().doesNotContain(secretish);
		});
	}

	@Test
	void httpsIsRequiredUnderProductionLikeProfilesAndHttpOnlyToLoopback() {
		runner.withPropertyValues(cloud(C + "api-base-url=http://localhost:8089"))
				.run(context -> assertThat(context).hasNotFailed());
		runner.withPropertyValues(cloud(C + "api-base-url=http://localhost:8089"))
				.withInitializer(c -> c.getEnvironment().setActiveProfiles("prod"))
				.run(context -> assertStartupFails(context, "must use https"));
		runner.withPropertyValues(cloud(C + "api-base-url=http://kms.example.invalid"))
				.run(context -> assertStartupFails(context, "must use https"));
		runner.withPropertyValues(cloud(C + "api-base-url=ftp://kms.example.invalid"))
				.run(context -> assertStartupFails(context, "absolute https URL"));
		runner.withPropertyValues(cloud(C + "api-base-url=https://kms.example.invalid/?x=1"))
				.run(context -> assertStartupFails(context, "absolute https URL"));
		runner.withPropertyValues(cloud(C + "credentials-file=" + keyFile("http://oauth2.example.invalid/token")))
				.run(context -> assertStartupFails(context, "token_uri must use https"));
		runner.withPropertyValues(cloud(C + "credentials-file=" + keyFile("http://127.0.0.1:9/token")))
				.withInitializer(c -> c.getEnvironment().setActiveProfiles("staging"))
				.run(context -> assertStartupFails(context, "token_uri must use https"));
	}

	@Test
	void theMetadataServerUrlIsRestricted() {
		String[] base = { "qal.crypto.kms.provider=cloud", C + "key-name=" + CLOUD_KEY, C + "use-metadata-server=true" };
		runner.withPropertyValues(base).withPropertyValues(C + "metadata-server-url=http://localhost:8089")
				.run(context -> assertThat(context).hasNotFailed());
		runner.withPropertyValues(base).withPropertyValues(C + "metadata-server-url=http://169.254.169.254")
				.withInitializer(c -> c.getEnvironment().setActiveProfiles("prod"))
				.run(context -> assertThat(context).hasNotFailed());
		runner.withPropertyValues(base).withPropertyValues(C + "metadata-server-url=http://localhost:8089")
				.withInitializer(c -> c.getEnvironment().setActiveProfiles("prod"))
				.run(context -> assertStartupFails(context, "metadata-server-url"));
		runner.withPropertyValues(base).withPropertyValues(C + "metadata-server-url=http://metadata.example.invalid")
				.run(context -> assertStartupFails(context, "metadata-server-url"));
	}

	@Test
	void timeoutsAreBounded() {
		runner.withPropertyValues(cloud(C + "connect-timeout=1s", C + "read-timeout=10s"))
				.run(context -> assertThat(context).hasNotFailed());
		runner.withPropertyValues(cloud(C + "connect-timeout=0s"))
				.run(context -> assertStartupFails(context, "connect-timeout"));
		runner.withPropertyValues(cloud(C + "read-timeout=31s"))
				.run(context -> assertStartupFails(context, "read-timeout"));
		runner.withPropertyValues(cloud(C + "read-timeout=-1s"))
				.run(context -> assertStartupFails(context, "read-timeout"));
	}

	@Test
	void cloudPropertiesNeverPrintTheKeyFilePath() {
		assertThat(new CryptoProperties.CloudKms(CLOUD_KEY, "/secret/path/sa.json", false, null, null, null, null)
				.toString()).doesNotContain("/secret/path").contains("credentialsFile=<set>");
	}

	@Test
	void propertiesNeverPrintTheKek() {
		assertThat(new CryptoProperties.LocalKms(KEK, "dev-1", false).toString()).doesNotContain(KEK)
				.contains("<redacted>");
	}
}
