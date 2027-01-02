package com.qalsmartkeyboard.identity.email;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import com.qalsmartkeyboard.identity.email.EmailAddresses.Address;
import com.qalsmartkeyboard.platform.ratelimit.RateLimitPolicy;

/**
 * {@code qal.identity.admin-sign-in.*}: the admin console sign-in (ADR 0019 amendment 2026-12-30). See backend/README.md
 * "Admin console sign-in".
 *
 * @param codeEmails     which address gets each admin's 6-digit code: {@code google-address=code-address} pairs, comma
 *                       separated (env {@code ZEKEY_ADMIN_CODE_EMAILS}), e.g.
 *                       {@code owner@example.com=owner.codes@example.com}. The left side is the verified e-mail of the
 *                       admin's Google account (case does not matter). An admin without an entry cannot sign in to the
 *                       console (a clear 503 says so)
 * @param codeTtl        how long a code is valid
 * @param resendCooldown at least this long between two codes for one admin; a sign-in within it gets the code already
 *                       sent
 * @param maxAttempts    wrong codes before the challenge is used up
 * @param limits         fixed-window rate limits
 */
@ConfigurationProperties("qal.identity.admin-sign-in")
record AdminSignInProperties(String codeEmails, @DefaultValue("10m") Duration codeTtl,
		@DefaultValue("60s") Duration resendCooldown, @DefaultValue("5") int maxAttempts, @DefaultValue Limits limits) {

	AdminSignInProperties {
		if (codeTtl.isNegative() || codeTtl.isZero() || codeTtl.compareTo(Duration.ofHours(1)) > 0) {
			throw new IllegalArgumentException("qal.identity.admin-sign-in.code-ttl must be positive and at most 1h");
		}
		if (resendCooldown.isNegative()) {
			throw new IllegalArgumentException("qal.identity.admin-sign-in.resend-cooldown must not be negative");
		}
		if (maxAttempts < 1 || maxAttempts > 10) {
			throw new IllegalArgumentException("qal.identity.admin-sign-in.max-attempts must be between 1 and 10");
		}
		codeAddresses(codeEmails); // fail at startup, not at the first sign-in
	}

	/** Google address (lower case) to code address. */
	Map<String, Address> codeAddresses() {
		return codeAddresses(codeEmails);
	}

	/**
	 * Parses {@code a@x=b@y, c@x=d@y}. The messages name the entry's position only, never an address (startup logs
	 * are kept).
	 */
	static Map<String, Address> codeAddresses(String raw) {
		Map<String, Address> result = new LinkedHashMap<>();
		if (raw == null || raw.isBlank()) {
			return Map.of();
		}
		String[] entries = raw.split(",");
		for (int i = 0; i < entries.length; i++) {
			String entry = entries[i].strip();
			if (entry.isEmpty()) {
				continue;
			}
			int equals = entry.indexOf('=');
			if (equals < 0 || entry.indexOf('=', equals + 1) >= 0) {
				throw new IllegalArgumentException("qal.identity.admin-sign-in.code-emails (ZEKEY_ADMIN_CODE_EMAILS) entry "
						+ (i + 1) + " must look like google-address=code-address");
			}
			Address google;
			Address code;
			try {
				google = EmailAddresses.parse(entry.substring(0, equals));
				code = EmailAddresses.parse(entry.substring(equals + 1));
			}
			catch (IllegalArgumentException e) {
				throw new IllegalArgumentException("qal.identity.admin-sign-in.code-emails (ZEKEY_ADMIN_CODE_EMAILS) entry "
						+ (i + 1) + " holds an address that is not valid");
			}
			if (result.put(google.normalized().toLowerCase(Locale.ROOT), code) != null) {
				throw new IllegalArgumentException("qal.identity.admin-sign-in.code-emails (ZEKEY_ADMIN_CODE_EMAILS) entry "
						+ (i + 1) + " repeats a Google address");
			}
		}
		return Map.copyOf(result);
	}

	/**
	 * Per client IP for both steps, and per code address for the e-mails sent (keyed hash). Generous on purpose: they
	 * stop floods, not an admin who mistypes.
	 */
	record Limits(Limit startPerIp, Limit verifyPerIp, Limit sendPerAddress) {

		Limits {
			startPerIp = startPerIp != null ? startPerIp : new Limit(30, Duration.ofHours(1));
			verifyPerIp = verifyPerIp != null ? verifyPerIp : new Limit(30, Duration.ofHours(1));
			sendPerAddress = sendPerAddress != null ? sendPerAddress : new Limit(10, Duration.ofHours(1));
		}
	}

	/** Both members must be set when a limit is overridden. */
	record Limit(long capacity, Duration period) {

		Limit {
			if (capacity < 1 || period == null) {
				throw new IllegalArgumentException("An admin sign-in rate limit needs a capacity >= 1 and a period");
			}
		}

		RateLimitPolicy policy(String name) {
			return new RateLimitPolicy(name, capacity, period);
		}
	}
}
