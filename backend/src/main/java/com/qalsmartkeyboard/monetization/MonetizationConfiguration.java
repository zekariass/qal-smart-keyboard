package com.qalsmartkeyboard.monetization;

import java.time.Clock;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.qalsmartkeyboard.entitlements.EntitlementResolver;
import com.qalsmartkeyboard.platform.geo.CountryResolver;
import com.qalsmartkeyboard.usage.Credits;

import tools.jackson.databind.json.JsonMapper;

/** Beans of the monetisation module. */
@Configuration(proxyBeanMethods = false)
class MonetizationConfiguration {

	@Bean
	MonetizationService monetizationService(JdbcTemplate jdbc, PlatformTransactionManager transactions,
			Credits credits, EntitlementResolver entitlements, JsonMapper json, ObjectProvider<Clock> clock,
			ObjectProvider<CountryResolver> countries) {
		MonetizationService service = new MonetizationService(jdbc, new TransactionTemplate(transactions), credits,
				entitlements, json, clock.getIfAvailable(Clock::systemUTC));
		CountryResolver resolver = countries.getIfAvailable();
		if (resolver != null) {
			service.setCountryResolver(resolver);
		}
		return service;
	}
}
