package com.qalsmartkeyboard.identity.attestation;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import com.qalsmartkeyboard.platform.ratelimit.RateLimitPolicy;

/**
 * {@code qal.identity.attestation.*} (SD 9.4, ADR 0008). Limit values are PROVISIONAL and config-driven.
 *
 * @param nonceTtl      how long a nonce is valid; the contract says 5 minutes, which is also the maximum
 * @param mock          the development/test verifiers
 * @param playIntegrity the real Google Play Integrity verifier
 * @param limits        rate limits
 */
@ConfigurationProperties("qal.identity.attestation")
public record AttestationProperties(@DefaultValue("5m") Duration nonceTtl, @DefaultValue Mock mock,
		@DefaultValue PlayIntegrity playIntegrity, @DefaultValue Limits limits) {

	static final Duration MAX_NONCE_TTL = Duration.ofMinutes(5);

	public AttestationProperties {
		if (nonceTtl.isNegative() || nonceTtl.isZero() || nonceTtl.compareTo(MAX_NONCE_TTL) > 0) {
			throw new IllegalArgumentException("qal.identity.attestation.nonce-ttl must be positive and at most 5m");
		}
	}

	/**
	 * @param enabled DEV/TEST ONLY: register the mock Play Integrity and App Attest verifiers, which accept a published
	 *                test token format. Off by default; refused under prod/production/staging
	 */
	public record Mock(@DefaultValue("false") boolean enabled) {
	}

	/**
	 * {@code qal.identity.attestation.play-integrity.*}: the real verifier ({@link GooglePlayIntegrityVerifier}, ADR 0008
	 * amendment 2026-12-24). Validated at startup when enabled (see {@link GooglePlayIntegrityVerifier.Config}).
	 *
	 * @param enabled                   register the real verifier (env {@code ZEKEY_PLAY_INTEGRITY_ENABLED}); off by
	 *                                  default, and refused together with the mock switch
	 * @param packageName               the Android application id the verdict must name
	 * @param credentialsFile           path of the Google service-account JSON key (env
	 *                                  {@code ZEKEY_PLAY_INTEGRITY_CREDENTIALS_FILE}); never in the repository
	 * @param allowedCertificateDigests SHA-256 digests of the app-signing certificate(s), hex (colons allowed, as the Play
	 *                                  Console shows them) or base64url (env {@code ZEKEY_PLAY_INTEGRITY_CERT_DIGESTS},
	 *                                  comma separated); at least one
	 * @param requireLicensed           require {@code accountDetails.appLicensingVerdict == LICENSED}
	 * @param apiBaseUrl                origin of the Play Integrity API (a test stub may replace it)
	 * @param tokenUri                  OAuth token endpoint; blank means the key file's {@code token_uri}, else Google's
	 * @param connectTimeout            connect timeout of both calls
	 * @param readTimeout               response timeout of both calls
	 * @param clockSkew                 tolerance on {@code requestDetails.timestampMillis}, both ways (at most 5m)
	 */
	public record PlayIntegrity(@DefaultValue("false") boolean enabled,
			@DefaultValue("com.zekeysmartkeyboard.app") String packageName, String credentialsFile,
			List<String> allowedCertificateDigests, @DefaultValue("true") boolean requireLicensed,
			@DefaultValue("https://playintegrity.googleapis.com") String apiBaseUrl, String tokenUri,
			@DefaultValue("2s") Duration connectTimeout, @DefaultValue("5s") Duration readTimeout,
			@DefaultValue("30s") Duration clockSkew) {

		public PlayIntegrity {
			allowedCertificateDigests = allowedCertificateDigests == null ? List.of()
					: allowedCertificateDigests.stream().filter(d -> d != null && !d.isBlank()).map(String::strip)
							.toList();
		}

		@Override
		public String toString() {
			return "PlayIntegrity[enabled=" + enabled + ", packageName=" + packageName + ", credentialsFile="
					+ (credentialsFile == null || credentialsFile.isBlank() ? "<unset>" : "<set>")
					+ ", allowedCertificateDigests=" + allowedCertificateDigests.size() + ", requireLicensed="
					+ requireLicensed + ", apiBaseUrl=" + apiBaseUrl + ", tokenUri=" + tokenUri + "]";
		}
	}

	/**
	 * Nonces per client IP; guest creation per client IP and per installation id. These stop floods only: guest
	 * credits are bounded by the guest trial settings (per-connection limit, daily pool), so the per-IP default is
	 * generous (mobile carriers put many users behind one address).
	 */
	public record Limits(Limit noncePerIp, Limit guestPerIp, Limit guestPerInstallation) {

		public Limits {
			noncePerIp = noncePerIp != null ? noncePerIp : new Limit(120, Duration.ofHours(1));
			guestPerIp = guestPerIp != null ? guestPerIp : new Limit(30, Duration.ofHours(1));
			guestPerInstallation = guestPerInstallation != null ? guestPerInstallation
					: new Limit(5, Duration.ofHours(1));
		}
	}

	/** Both members must be set when a limit is overridden. */
	public record Limit(long capacity, Duration period) {

		public Limit {
			if (capacity < 1 || period == null) {
				throw new IllegalArgumentException("An attestation rate limit needs a capacity >= 1 and a period");
			}
		}

		public RateLimitPolicy policy(String name) {
			return new RateLimitPolicy(name, capacity, period);
		}
	}
}
