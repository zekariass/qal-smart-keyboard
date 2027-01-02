package com.qalsmartkeyboard.identity.attestation;

import java.time.Clock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import com.qalsmartkeyboard.platform.google.GoogleServiceAccountTokens;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * Wires the verifier adapters and fails closed (ADR 0008).
 *
 * <ul>
 * <li>An adapter is any bean of type {@link PlayIntegrityVerifier} or {@link AppAttestVerifier}; the strategy uses
 * whatever is present.</li>
 * <li>The real Play Integrity adapter ({@link GooglePlayIntegrityVerifier}) is registered only with
 * {@code qal.identity.attestation.play-integrity.enabled=true}; startup then fails on incomplete settings (key file,
 * certificate digest, URLs, https under production-like profiles). No real App Attest adapter exists yet.</li>
 * <li>The mock adapters are registered only with {@code qal.identity.attestation.mock.enabled=true}, and that switch is
 * refused at startup under the {@code prod}, {@code production} and {@code staging} profiles. The mock and the real
 * Play Integrity adapter are never active together: startup refuses both switches at once.</li>
 * <li>With no adapter for a platform every verdict for it is {@code UNAVAILABLE}: nonces can still be issued, no device
 * becomes attested, and every guest of that platform gets the BASIC trial tier (ADR 0008 amendment 2026-12-30; one
 * startup INFO line says so). Guests are never refused for it.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AttestationProperties.class)
class AttestationVerifierConfiguration {

	static final String PRODUCTION_LIKE_PROFILES = "prod | production | staging";
	private static final Logger log = LoggerFactory.getLogger(AttestationVerifierConfiguration.class);

	@Bean
	@ConditionalOnProperty(name = "qal.identity.attestation.mock.enabled", havingValue = "true")
	PlayIntegrityVerifier mockPlayIntegrityVerifier(ObjectProvider<Clock> clock) {
		return new MockPlayIntegrityVerifier(clock.getIfAvailable(Clock::systemUTC));
	}

	@Bean
	@ConditionalOnProperty(name = "qal.identity.attestation.mock.enabled", havingValue = "true")
	AppAttestVerifier mockAppAttestVerifier(ObjectProvider<Clock> clock) {
		return new MockAppAttestVerifier(clock.getIfAvailable(Clock::systemUTC));
	}

	/** The real verifier; reads and checks the service-account key at startup. */
	@Bean
	@ConditionalOnProperty(name = "qal.identity.attestation.play-integrity.enabled", havingValue = "true")
	PlayIntegrityVerifier googlePlayIntegrityVerifier(AttestationProperties properties, Environment environment,
			ObjectProvider<Clock> clock, ObjectProvider<MeterRegistry> meters) {
		refuseMockWithRealVerifier(properties);
		GoogleServiceAccountTokens.Key key = GoogleServiceAccountTokens.readKey(properties.playIntegrity()
				.credentialsFile(), GooglePlayIntegrityVerifier.KEY_FILE);
		GooglePlayIntegrityVerifier.Config config = GooglePlayIntegrityVerifier.Config.from(properties.playIntegrity(),
				properties.nonceTtl(), key.tokenUri(), environment.acceptsProfiles(Profiles.of(PRODUCTION_LIKE_PROFILES)));
		log.info("Google Play Integrity verifier enabled for package {} ({} allowed certificate digest(s), licence {})",
				config.packageName(), config.allowedCertificateDigests().size(),
				config.requireLicensed() ? "required" : "not required");
		return new GooglePlayIntegrityVerifier(config, key, clock.getIfAvailable(Clock::systemUTC),
				meters.getIfAvailable());
	}

	private static void refuseMockWithRealVerifier(AttestationProperties properties) {
		if (properties.mock().enabled() && properties.playIntegrity().enabled()) {
			throw new IllegalStateException("qal.identity.attestation.mock.enabled and "
					+ "qal.identity.attestation.play-integrity.enabled are both true: the mock and the real Play "
					+ "Integrity verifier are never active together (set ZEKEY_ATTESTATION_MOCK=false or "
					+ "ZEKEY_PLAY_INTEGRITY_ENABLED=false)");
		}
	}

	@Bean
	AttestationVerifier attestationVerifier(ObjectProvider<PlayIntegrityVerifier> playIntegrity,
			ObjectProvider<AppAttestVerifier> appAttest, AttestationProperties properties, Environment environment) {
		refuseMockWithRealVerifier(properties);
		if (properties.mock().enabled()) {
			if (environment.acceptsProfiles(Profiles.of(PRODUCTION_LIKE_PROFILES))) {
				throw new IllegalStateException("qal.identity.attestation.mock.enabled is refused under the "
						+ "prod/production/staging profiles: the mock verifiers accept a published test token");
			}
			log.warn("MOCK attestation verifiers are enabled: guests and attested devices are accepted on a test token "
					+ "format. Never use this outside development and tests.");
		}
		PlayIntegrityVerifier pi = playIntegrity.getIfAvailable();
		AppAttestVerifier aa = appAttest.getIfAvailable();
		if (pi == null || aa == null) {
			log.info("No {} attestation verifier is configured: all guests on {} get the BASIC trial tier (the smaller "
					+ "daily free credits) and devices stay unattested there{}", pi == null && aa == null
							? "Play Integrity or App Attest" : pi == null ? "Play Integrity" : "App Attest",
					pi == null && aa == null ? "Android and iOS" : pi == null ? "Android" : "iOS",
					pi == null ? "; set ZEKEY_PLAY_INTEGRITY_ENABLED=true with its key file and certificate digest to give "
							+ "genuine Play installs the VERIFIED tier" : "");
		}
		return new PlatformAttestationVerifier(pi, aa);
	}
}
