package com.qalsmartkeyboard.notifications.email;

import java.net.URI;
import java.util.Locale;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

import com.qalsmartkeyboard.notifications.EmailCodeSender;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * Selects the e-mail provider (ADR 0033): {@code none} (default), {@code zeptomail} (the real vendor), {@code log} or
 * {@code capture}. The two mocks are refused under a production-like profile; {@code zeptomail} stops the application
 * without a token or a sender address, and refuses plain http under a production-like profile; an unknown value stops
 * the application. Whether identity may run without
 * a provider is identity's decision (required e-mail verification needs one, see {@code EmailAuthConfiguration}).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(EmailProperties.class)
class EmailConfiguration {

	static final String PRODUCTION_LIKE_PROFILES = "prod | production | staging";
	static final String ENDPOINT_PROPERTY = "qal.notifications.email.capture.endpoint-enabled";

	@Bean
	EmailCodeSender emailCodeSender(EmailProperties properties, Environment environment,
			ObjectProvider<MeterRegistry> meters) {
		MeterRegistry registry = meters.getIfAvailable();
		return new TemplatedEmailCodeSender(provider(properties, environment, registry), registry);
	}

	/** @return the provider, {@code null} for {@code none} */
	static EmailSender provider(EmailProperties properties, Environment environment, MeterRegistry meters) {
		String provider = properties.provider() == null ? "" : properties.provider().trim().toLowerCase(Locale.ROOT);
		boolean productionLike = environment.acceptsProfiles(Profiles.of(PRODUCTION_LIKE_PROFILES));
		return switch (provider) {
			case "none", "" -> null;
			case ZeptoMailEmailSender.ID -> zeptoMail(properties.zeptomail(), productionLike, meters);
			case "log" -> {
				if (productionLike) {
					throw new IllegalStateException(
							"The 'log' e-mail provider is refused under the prod/production/staging profiles");
				}
				yield new LoggingEmailSender(properties.log().includeMessage());
			}
			case "capture" -> {
				if (productionLike) {
					throw new IllegalStateException(
							"The 'capture' e-mail provider is refused under the prod/production/staging profiles");
				}
				yield new CapturingEmailSender();
			}
			default -> throw new IllegalStateException("Unknown qal.notifications.email.provider; use 'none', "
					+ "'zeptomail' (the real vendor, ADR 0033), 'log' or 'capture'");
		};
	}

	/** Fails closed: a blank token or sender address, a non-http(s) base URL, or plain http under a production-like profile. */
	private static EmailSender zeptoMail(EmailProperties.ZeptoMail settings, boolean productionLike,
			MeterRegistry meters) {
		if (settings == null) {
			settings = new EmailProperties.ZeptoMail(null, null, null, URI.create("https://api.zeptomail.com"), null,
					null);
		}
		URI baseUrl = settings.baseUrl();
		String scheme = baseUrl == null || baseUrl.getScheme() == null ? ""
				: baseUrl.getScheme().toLowerCase(Locale.ROOT);
		if (baseUrl == null || baseUrl.getHost() == null || !(scheme.equals("https") || scheme.equals("http"))) {
			throw new IllegalStateException("qal.notifications.email.zeptomail.base-url must be an absolute http(s) "
					+ "URL (env ZEKEY_ZEPTOMAIL_BASE_URL)");
		}
		if (!scheme.equals("https") && productionLike) {
			throw new IllegalStateException("qal.notifications.email.zeptomail.base-url must use https under the "
					+ "prod/production/staging profiles");
		}
		return new ZeptoMailEmailSender(new ZeptoMailEmailSender.Config(baseUrl, settings.token(),
				settings.fromAddress(), settings.fromName(), settings.connectTimeout(), settings.readTimeout()),
				meters);
	}

	/** Anonymous access to {@code /dev/email/**} only; evaluated before the API chain. */
	@Bean
	@Order(Ordered.HIGHEST_PRECEDENCE + 1)
	@ConditionalOnProperty(name = ENDPOINT_PROPERTY, havingValue = "true")
	SecurityFilterChain devEmailCaptureSecurity(HttpSecurity http) throws Exception {
		return http.securityMatcher("/dev/email/**").csrf(csrf -> csrf.disable())
				.sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.authorizeHttpRequests(a -> a.anyRequest().permitAll()).build();
	}
}
