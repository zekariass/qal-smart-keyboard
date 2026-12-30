package com.qalsmartkeyboard.identity.guest;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.Arrays;
import java.util.Base64;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.qalsmartkeyboard.identity.AttestationChecker;
import com.qalsmartkeyboard.identity.DeviceRegistrar;
import com.qalsmartkeyboard.identity.GuestTrialLimits;
import com.qalsmartkeyboard.identity.account.UserAccountStore;
import com.qalsmartkeyboard.identity.attestation.AttestationProperties;
import com.qalsmartkeyboard.identity.session.SessionIssuer;
import com.qalsmartkeyboard.platform.ratelimit.RateLimitPolicy;
import com.qalsmartkeyboard.platform.ratelimit.RateLimiter;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * Wires guest creation. Its rate limits are {@code qal.identity.attestation.limits.guest-per-ip|guest-per-installation};
 * the per-connection limit on BASIC guests is the owner's setting ({@link GuestTrialLimits}). The key of the
 * per-connection count is derived from the OTP secret ({@code qal.identity.otp.secret-key}, required in production);
 * without it (development and tests with an ephemeral OTP secret) a random per-JVM key is used.
 */
@Configuration(proxyBeanMethods = false)
class GuestConfiguration {

	private static final Logger log = LoggerFactory.getLogger(GuestConfiguration.class);

	@Bean
	GuestService guestService(AttestationChecker attestation, ObjectProvider<DeviceRegistrar> devices,
			UserAccountStore accounts, SessionIssuer sessions, RateLimiter limiter, AttestationProperties properties,
			JdbcClient jdbc, ObjectProvider<GuestTrialLimits> limits, Environment environment,
			PlatformTransactionManager transactionManager, ObjectProvider<Clock> clock,
			ObjectProvider<MeterRegistry> meters) {
		RateLimitPolicy perIp = properties.limits().guestPerIp().policy("guest.ip");
		RateLimitPolicy perInstallation = properties.limits().guestPerInstallation().policy("guest.installation");
		return new GuestService(attestation, devices, accounts, sessions, limiter, perIp, perInstallation,
				connections(jdbc, environment), limits, new TransactionTemplate(transactionManager),
				clock.getIfAvailable(Clock::systemUTC), meters.getIfAvailable());
	}

	static GuestConnections connections(JdbcClient jdbc, Environment environment) {
		String encoded = environment.getProperty("qal.identity.otp.secret-key");
		byte[] secret = null;
		if (encoded != null && !encoded.isBlank()) {
			try {
				secret = Base64.getDecoder().decode(encoded.trim());
			}
			catch (IllegalArgumentException e) {
				throw new IllegalStateException("qal.identity.otp.secret-key is not valid base64");
			}
		}
		if (secret == null || secret.length < 32) {
			secret = new byte[32];
			new SecureRandom().nextBytes(secret);
			log.info("Guest per-connection counts use a random per-JVM key (no OTP secret): the counts start again "
					+ "after a restart. Production always has the OTP secret.");
		}
		try {
			return new GuestConnections(jdbc, secret);
		}
		finally {
			Arrays.fill(secret, (byte) 0);
		}
	}
}
