package com.qalsmartkeyboard.identity.attestation;

import static com.qalsmartkeyboard.identity.attestation.PlayIntegrityTestSupport.CERTIFICATE;
import static com.qalsmartkeyboard.identity.attestation.PlayIntegrityTestSupport.CLIENT_EMAIL;
import static com.qalsmartkeyboard.identity.attestation.PlayIntegrityTestSupport.digestBase64Url;
import static com.qalsmartkeyboard.identity.attestation.PlayIntegrityTestSupport.digestHexWithColons;
import static com.qalsmartkeyboard.identity.attestation.PlayIntegrityTestSupport.sha256;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.time.Duration;
import java.util.HexFormat;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.qalsmartkeyboard.identity.AttestationChecker.Evidence;
import com.qalsmartkeyboard.identity.attestation.AttestationVerdict.Outcome;
import com.qalsmartkeyboard.testsupport.logging.CapturedLogs;

/**
 * ADR 0008 amendment 2026-12-24: the real Play Integrity verifier is off by default, needs complete settings when on
 * (startup fails otherwise), requires https under production-like profiles, and never runs next to the mock.
 */
class GooglePlayIntegrityConfigurationTest {

	@TempDir
	static Path dir;
	static String keyFile;
	static final String P = "qal.identity.attestation.play-integrity.";

	final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withUserConfiguration(AttestationVerifierConfiguration.class);

	@BeforeAll
	static void keyFile() {
		keyFile = PlayIntegrityTestSupport.writeKeyFile(dir, "https://oauth2.googleapis.com/token").toString();
	}

	static String[] complete(String... extra) {
		String[] base = { P + "enabled=true", P + "credentials-file=" + keyFile,
				P + "allowed-certificate-digests=" + digestHexWithColons(CERTIFICATE) };
		String[] all = new String[base.length + extra.length];
		System.arraycopy(base, 0, all, 0, base.length);
		System.arraycopy(extra, 0, all, base.length, extra.length);
		return all;
	}

	static void failsWith(org.springframework.boot.test.context.assertj.AssertableApplicationContext context,
			String message) {
		assertThat(context).hasFailed();
		assertThat(context.getStartupFailure()).rootCause().isInstanceOf(IllegalStateException.class)
				.hasMessageContaining(message);
	}

	@Test
	void completeSettingsRegisterTheRealVerifierWithSecureDefaults() {
		for (String profile : new String[] { "default", "prod", "production", "staging" }) {
			try (CapturedLogs logs = new CapturedLogs()) {
				runner.withPropertyValues(complete()).withInitializer(c -> c.getEnvironment().setActiveProfiles(profile))
						.run(context -> {
							assertThat(context).as(profile).hasNotFailed().hasSingleBean(PlayIntegrityVerifier.class);
							PlayIntegrityVerifier verifier = context.getBean(PlayIntegrityVerifier.class);
							assertThat(verifier).isInstanceOf(GooglePlayIntegrityVerifier.class);
							GooglePlayIntegrityVerifier.Config config = ((GooglePlayIntegrityVerifier) verifier).config();
							assertThat(config.packageName()).isEqualTo("com.zekeysmartkeyboard.app");
							assertThat(config.apiBaseUrl()).hasToString("https://playintegrity.googleapis.com");
							assertThat(config.tokenUri()).hasToString("https://oauth2.googleapis.com/token");
							assertThat(config.requireLicensed()).isTrue();
							assertThat(config.nonceTtl()).isEqualTo(Duration.ofMinutes(5));
							assertThat(config.clockSkew()).isEqualTo(Duration.ofSeconds(30));
							assertThat(config.connectTimeout()).isEqualTo(Duration.ofSeconds(2));
							assertThat(config.readTimeout()).isEqualTo(Duration.ofSeconds(5));
							assertThat(config.allowedCertificateDigests()).hasSize(1);
							assertThat(config.allowedCertificateDigests().getFirst()).isEqualTo(sha256(CERTIFICATE));
							assertThat(verifier.toString()).doesNotContain(CLIENT_EMAIL).doesNotContain("PRIVATE");
							assertThat(context.getBean(AttestationProperties.class).toString()).doesNotContain(keyFile);
						});
				assertThat(logs.texts()).noneMatch(t -> t.contains(CLIENT_EMAIL) || t.contains(keyFile));
			}
		}
	}

	@Test
	void theStrategyUsesTheRealVerifierForAndroidOnly() {
		runner.withPropertyValues(complete()).run(context -> {
			AttestationVerifier verifier = context.getBean(AttestationVerifier.class);
			String nonce = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCdE";
			// a bad evidence never reaches Google
			assertThat(verifier.verify("ANDROID", new Evidence("APP_ATTEST", "t", "k", nonce), nonce).outcome())
					.isEqualTo(Outcome.REJECTED);
			assertThat(verifier.verify("IOS", new Evidence("APP_ATTEST", "t", "k", nonce), nonce).outcome())
					.isEqualTo(Outcome.UNAVAILABLE);
		});
	}

	@Test
	void settingsAreConfigurable() {
		runner.withPropertyValues(complete(P + "package-name=org.example.keyboard", P + "require-licensed=false",
				P + "api-base-url=http://localhost:8089/", P + "token-uri=http://localhost:8089/token",
				P + "allowed-certificate-digests=" + digestBase64Url(CERTIFICATE) + ","
						+ HexFormat.of().formatHex(sha256("x".getBytes())),
				P + "connect-timeout=1s", P + "read-timeout=3s", P + "clock-skew=1m")).run(context -> {
					assertThat(context).hasNotFailed();
					GooglePlayIntegrityVerifier.Config config = ((GooglePlayIntegrityVerifier) context
							.getBean(PlayIntegrityVerifier.class)).config();
					assertThat(config.packageName()).isEqualTo("org.example.keyboard");
					assertThat(config.requireLicensed()).isFalse();
					assertThat(config.tokenUri()).hasToString("http://localhost:8089/token");
					assertThat(config.allowedCertificateDigests()).hasSize(2);
					assertThat(config.readTimeout()).isEqualTo(Duration.ofSeconds(3));
					assertThat(config.clockSkew()).isEqualTo(Duration.ofMinutes(1));
				});
	}

	@Test
	void withoutATokenUriSettingTheKeyFilesTokenUriIsUsed() {
		String own = PlayIntegrityTestSupport.writeKeyFile(dir, "own-token-uri.json",
				"https://oauth2.example.invalid/token").toString();
		runner.withPropertyValues(complete(P + "credentials-file=" + own)).run(context -> assertThat(
				((GooglePlayIntegrityVerifier) context.getBean(PlayIntegrityVerifier.class)).config().tokenUri())
				.hasToString("https://oauth2.example.invalid/token"));
	}

	@Test
	void disabledByDefaultEvenWithSettings() {
		runner.withPropertyValues(P + "credentials-file=" + keyFile).run(context -> assertThat(context).hasNotFailed()
				.doesNotHaveBean(PlayIntegrityVerifier.class));
	}

	@Test
	void aMissingOrUnreadableKeyFileStopsStartup() {
		runner.withPropertyValues(P + "enabled=true", P + "allowed-certificate-digests=" + digestBase64Url(CERTIFICATE))
				.run(c -> failsWith(c, "ZEKEY_PLAY_INTEGRITY_CREDENTIALS_FILE"));
		runner.withPropertyValues(complete(P + "credentials-file=" + dir.resolve("missing.json")))
				.run(c -> failsWith(c, "does not exist"));
		runner.withPropertyValues(complete(P + "credentials-file=" + dir))
				.run(c -> failsWith(c, "does not exist"));
	}

	@Test
	void aMalformedKeyFileStopsStartupWithoutQuotingIt() {
		String secretish = "PRIVATE-MATERIAL-DO-NOT-ECHO";
		String[][] files = { { "garbage.json", "{\"private_key\": \"" + secretish + "\" , oops" },
				{ "array.json", "[1,2]" },
				{ "no-email.json", "{\"type\":\"service_account\",\"private_key\":\""
						+ PlayIntegrityTestSupport.privateKeyPem().replace("\n", "\\n") + "\"}" },
				{ "no-key.json", "{\"type\":\"service_account\",\"client_email\":\"" + CLIENT_EMAIL + "\"}" },
				{ "bad-key.json", "{\"type\":\"service_account\",\"client_email\":\"" + CLIENT_EMAIL
						+ "\",\"private_key\":\"-----BEGIN PRIVATE KEY-----\\n" + secretish
						+ "\\n-----END PRIVATE KEY-----\\n\"}" },
				{ "user-cred.json", "{\"type\":\"authorized_user\",\"client_email\":\"" + CLIENT_EMAIL + "\"}" } };
		for (String[] file : files) {
			Path path = PlayIntegrityTestSupport.write(dir, file[0], file[1]);
			runner.withPropertyValues(complete(P + "credentials-file=" + path)).run(c -> {
				assertThat(c).as(file[0]).hasFailed();
				assertThat(c.getStartupFailure()).as(file[0]).rootCause().isInstanceOf(IllegalStateException.class)
						.hasMessageContaining("ZEKEY_PLAY_INTEGRITY_CREDENTIALS_FILE").message().doesNotContain(secretish)
						.doesNotContain(CLIENT_EMAIL);
			});
		}
	}

	@Test
	void noOrABadCertificateDigestStopsStartup() {
		runner.withPropertyValues(P + "enabled=true", P + "credentials-file=" + keyFile)
				.run(c -> failsWith(c, "ZEKEY_PLAY_INTEGRITY_CERT_DIGESTS"));
		runner.withPropertyValues(complete(P + "allowed-certificate-digests= , "))
				.run(c -> failsWith(c, "ZEKEY_PLAY_INTEGRITY_CERT_DIGESTS"));
		for (String bad : new String[] { "AB:CD", "not-a-digest", digestBase64Url("x".getBytes()).substring(4) }) {
			runner.withPropertyValues(complete(P + "allowed-certificate-digests=" + bad))
					.run(c -> failsWith(c, "ZEKEY_PLAY_INTEGRITY_CERT_DIGESTS"));
		}
	}

	@Test
	void certificateDigestsAreReadAsHexOrBase64() {
		byte[] expected = sha256(CERTIFICATE);
		assertThat(GooglePlayIntegrityVerifier.certificateDigest(digestHexWithColons(CERTIFICATE))).isEqualTo(expected);
		assertThat(GooglePlayIntegrityVerifier.certificateDigest(digestHexWithColons(CERTIFICATE).toLowerCase()))
				.isEqualTo(expected);
		assertThat(GooglePlayIntegrityVerifier.certificateDigest(HexFormat.of().formatHex(expected))).isEqualTo(expected);
		assertThat(GooglePlayIntegrityVerifier.certificateDigest(digestBase64Url(CERTIFICATE))).isEqualTo(expected);
		assertThat(GooglePlayIntegrityVerifier.certificateDigest(java.util.Base64.getEncoder().encodeToString(expected)))
				.isEqualTo(expected);
		assertThatThrownBy(() -> GooglePlayIntegrityVerifier.certificateDigest(" "))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void badUrlsStopStartupAndHttpsIsRequiredUnderProductionProfiles() {
		for (String bad : new String[] { "ftp://playintegrity.googleapis.com", "not a url", "https://host/?q=1",
				"/relative" }) {
			runner.withPropertyValues(complete(P + "api-base-url=" + bad))
					.run(c -> failsWith(c, "ZEKEY_PLAY_INTEGRITY_API_BASE_URL"));
			runner.withPropertyValues(complete(P + "token-uri=" + bad))
					.run(c -> failsWith(c, "ZEKEY_PLAY_INTEGRITY_TOKEN_URI"));
		}
		for (String profile : new String[] { "prod", "production", "staging" }) {
			runner.withPropertyValues(complete(P + "api-base-url=http://localhost:8089"))
					.withInitializer(c -> c.getEnvironment().setActiveProfiles(profile))
					.run(c -> failsWith(c, "https"));
			runner.withPropertyValues(complete(P + "token-uri=http://localhost:8089/token"))
					.withInitializer(c -> c.getEnvironment().setActiveProfiles(profile))
					.run(c -> failsWith(c, "https"));
		}
		runner.withPropertyValues(complete(P + "api-base-url=http://localhost:8089",
				P + "token-uri=http://localhost:8089/token")).run(c -> assertThat(c).hasNotFailed());
	}

	@Test
	void aBadPackageNameOrClockSkewStopsStartup() {
		runner.withPropertyValues(complete(P + "package-name=not a package"))
				.run(c -> failsWith(c, "ZEKEY_PLAY_INTEGRITY_PACKAGE_NAME"));
		runner.withPropertyValues(complete(P + "package-name=com.example/../x"))
				.run(c -> failsWith(c, "ZEKEY_PLAY_INTEGRITY_PACKAGE_NAME"));
		runner.withPropertyValues(complete(P + "clock-skew=10m")).run(c -> failsWith(c, "clock-skew"));
	}

	@Test
	void theMockAndTheRealVerifierAreNeverActiveTogether() {
		runner.withPropertyValues(complete("qal.identity.attestation.mock.enabled=true"))
				.run(c -> failsWith(c, "never active together"));
	}

	@Test
	void underProductionProfilesWithoutTheRealVerifierStartupSucceedsAndOneLineSaysGuestsAreBasic() {
		for (String profile : new String[] { "prod", "production", "staging" }) {
			try (CapturedLogs logs = new CapturedLogs()) {
				runner.withInitializer(c -> c.getEnvironment().setActiveProfiles(profile)).run(context -> {
					assertThat(context).hasNotFailed().doesNotHaveBean(PlayIntegrityVerifier.class);
					String nonce = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCdE";
					assertThat(context.getBean(AttestationVerifier.class)
							.verify("ANDROID", new Evidence("PLAY_INTEGRITY", "t", null, nonce), nonce).outcome())
							.isEqualTo(Outcome.UNAVAILABLE);
				});
				assertThat(logs.texts().stream()
						.filter(t -> t.contains("all guests on Android and iOS get the BASIC trial tier")
								&& t.contains("ZEKEY_PLAY_INTEGRITY_ENABLED")))
						.as(profile).hasSize(1);
				assertThat(logs.texts()).as(profile).noneMatch(t -> t.contains("refused"));
			}
		}
	}
}
