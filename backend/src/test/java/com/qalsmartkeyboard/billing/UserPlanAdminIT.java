package com.qalsmartkeyboard.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import com.qalsmartkeyboard.entitlements.EntitlementResolver;
import com.qalsmartkeyboard.identity.token.AccessTokenService;
import com.qalsmartkeyboard.testsupport.contract.ContractValidated;

/** The admin console's Users page: lookup by email, phone or id, and Premium given and removed by hand. */
@SpringBootTest(properties = { "qal.outbox.dispatcher-enabled=false", "qal.admin.enabled=true" })
@AutoConfigureMockMvc
@ContractValidated
@Testcontainers
class UserPlanAdminIT {

	static final String USERS = "/admin/v1/users";

	@Container
	@ServiceConnection
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
			DockerImageName.parse(System.getProperty("qal.test.postgres-image", "postgres:18")));

	@Autowired MockMvc mvc;
	@Autowired JdbcTemplate jdbc;
	@Autowired AccessTokenService tokens;
	@Autowired EntitlementResolver entitlements;

	UUID account(String email, String phone, String status) {
		return jdbc.queryForObject("""
				INSERT INTO users (account_type, account_status, time_zone, email, email_normalized, phone_e164)
				VALUES ('REGISTERED', ?, 'Africa/Addis_Ababa', ?, LOWER(?), ?) RETURNING id""", UUID.class, status, email, email,
				phone);
	}

	UUID admin(String role) {
		UUID id = account(null, null, "ACTIVE");
		jdbc.update("INSERT INTO user_admin_roles (user_id, admin_role_id) SELECT ?, id FROM admin_roles WHERE role_code = ?",
				id, role);
		return id;
	}

	ResultActions send(UUID as, MockHttpServletRequestBuilder request) throws Exception {
		return mvc.perform(request.header("Authorization",
				"Bearer " + tokens.issue(as, UUID.randomUUID(), null, "REGISTERED").value()));
	}

	ResultActions send(UUID as, MockHttpServletRequestBuilder request, String body) throws Exception {
		return send(as, request.contentType(MediaType.APPLICATION_JSON).content(body));
	}

	ResultActions search(UUID as, String query) throws Exception {
		return send(as, post(USERS + "/search"), "{\"query\":\"" + query + "\"}");
	}

	ResultActions grant(UUID as, UUID user, Instant until, String reason) throws Exception {
		return send(as, put(USERS + "/" + user + "/premium"), "{\"until\":\"" + until + "\",\"reason\":\"" + reason + "\"}");
	}

	String plan(UUID user) {
		return entitlements.resolve(user).plan().orElseThrow().planCode();
	}

	@Test
	void supportFindsAccountsByTheStartOfAnEmailOrPhoneOrByIdButCannotGivePremium() throws Exception {
		UUID support = admin("SUPPORT");
		UUID selam = account("Selam_T@example.com", "+251911223344", "ACTIVE");
		account("selamXt@example.com", null, "ACTIVE");
		UUID google = account(null, null, "ACTIVE");
		jdbc.update("INSERT INTO user_auth_identities (user_id, identity_provider, provider_subject, provider_email) "
				+ "VALUES (?, 'GOOGLE', 'sub-1', 'Google.User@example.com')", google);

		// the underscore is not a wildcard, and the case does not matter
		search(support, "SELAM_").andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
			.andExpect(jsonPath("$.items[0].userId").value(selam.toString()))
			.andExpect(jsonPath("$.items[0].email").value("Selam_T@example.com"))
			.andExpect(jsonPath("$.items[0].planCode").value("FREE"));
		for (String phone : new String[] { "+251911223344", "0911 22 33 44", "251911", "00251911-223" }) {
			search(support, phone).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].userId").value(selam.toString()));
		}
		search(support, "google.u").andExpect(jsonPath("$.items[0].userId").value(google.toString()));
		search(support, selam.toString()).andExpect(jsonPath("$.items[0].phone").value("+251911223344"));
		search(support, UUID.randomUUID().toString()).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(0));
		search(support, "nobody@").andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(0));

		grant(support, selam, Instant.now().plus(Duration.ofDays(30)), "SUPPORT").andExpect(status().isForbidden());
		send(support, delete(USERS + "/" + selam + "/premium")).andExpect(status().isForbidden());
		assertThat(plan(selam)).isEqualTo("FREE");
		UUID nobody = account(null, null, "ACTIVE");
		search(nobody, "selam").andExpect(status().isForbidden());
		send(nobody, get(USERS + "/" + selam)).andExpect(status().isForbidden());
	}

	@Test
	void premiumIsGivenMovedAndRemovedAtOnceWithAuditRows() throws Exception {
		UUID owner = admin("SUPER_ADMIN");
		UUID user = account("reviewer@example.com", null, "ACTIVE");
		assertThat(plan(user)).isEqualTo("FREE"); // now cached: the grant must drop it
		Instant year = Instant.now().plus(Duration.ofDays(365)).truncatedTo(ChronoUnit.SECONDS);
		grant(owner, user, year, "STORE_REVIEW").andExpect(status().isOk())
			.andExpect(jsonPath("$.user.planCode").value("PREMIUM"))
			.andExpect(jsonPath("$.grantedPremiumUntil").value(year.toString()))
			.andExpect(jsonPath("$.subscriptions.length()").value(1))
			.andExpect(jsonPath("$.subscriptions[0].source").value("ADMIN_GRANT"));
		assertThat(plan(user)).isEqualTo("PREMIUM");

		// again: the same row, a new end
		Instant month = Instant.now().plus(Duration.ofDays(30)).truncatedTo(ChronoUnit.SECONDS);
		grant(owner, user, month, "SUPPORT").andExpect(status().isOk())
			.andExpect(jsonPath("$.grantedPremiumUntil").value(month.toString()))
			.andExpect(jsonPath("$.subscriptions.length()").value(1));

		send(owner, delete(USERS + "/" + user + "/premium")).andExpect(status().isOk())
			.andExpect(jsonPath("$.user.planCode").value("FREE")).andExpect(jsonPath("$.grantedPremiumUntil").doesNotExist())
			.andExpect(jsonPath("$.subscriptions[0].status").value("REVOKED"));
		assertThat(plan(user)).isEqualTo("FREE");
		// nothing left to remove
		send(owner, delete(USERS + "/" + user + "/premium")).andExpect(status().isOk());

		assertThat(jdbc.queryForList("SELECT action_code FROM audit_events WHERE entity_id = ? AND outcome = 'SUCCESS' "
				+ "AND actor_user_id = ? ORDER BY created_at, id", String.class, user.toString(), owner))
			.containsExactly("USER_PREMIUM_GRANT", "USER_PREMIUM_GRANT", "USER_PREMIUM_REVOKE");
		assertThat(jdbc.queryForObject("SELECT string_agg(metadata::text, ' ') FROM audit_events WHERE entity_id = ?",
				String.class, user.toString())).contains("STORE_REVIEW", "previousUntil").doesNotContain("example.com");
		assertThat(jdbc.queryForList("SELECT e.event_type FROM subscription_events e JOIN user_subscriptions s "
				+ "ON s.id = e.subscription_id WHERE s.user_id = ? ORDER BY e.created_at", String.class, user))
			.containsExactly("ACTIVATED", "ADMIN_ADJUSTMENT", "REVOKED");
	}

	@Test
	void aPaidSubscriptionIsLeftAloneAndBadGrantsAreRefused() throws Exception {
		UUID owner = admin("SUPER_ADMIN");
		UUID user = account("payer@example.com", null, "ACTIVE");
		jdbc.update("""
				INSERT INTO user_subscriptions (user_id, plan_id, source_type, billing_mode, subscription_status,
				    current_period_start, current_period_end, started_at)
				SELECT ?, id, 'PAYMENT', 'MANUAL_RENEW', 'ACTIVE', now(), now() + INTERVAL '10 days', now()
				FROM subscription_plans WHERE plan_code = 'PREMIUM'""", user);
		Instant until = Instant.now().plus(Duration.ofDays(60));
		grant(owner, user, until, "GIFT").andExpect(status().isOk()).andExpect(jsonPath("$.subscriptions.length()").value(2));
		send(owner, delete(USERS + "/" + user + "/premium")).andExpect(status().isOk())
			.andExpect(jsonPath("$.user.planCode").value("PREMIUM"));
		assertThat(jdbc.queryForObject("SELECT subscription_status FROM user_subscriptions WHERE user_id = ? AND source_type = 'PAYMENT'",
				String.class, user)).isEqualTo("ACTIVE");

		grant(owner, user, Instant.now().minusSeconds(60), "GIFT").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[0].field").value("until"));
		grant(owner, user, Instant.now().plus(Duration.ofDays(4000)), "GIFT").andExpect(status().isBadRequest());
		grant(owner, user, until, "BECAUSE").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[0].field").value("reason"));
		grant(owner, account(null, null, "SUSPENDED"), until, "GIFT").andExpect(status().isBadRequest());
		UUID guest = jdbc.queryForObject("INSERT INTO users (account_type, account_status) VALUES ('GUEST', 'ACTIVE') RETURNING id", UUID.class);
		grant(owner, guest, until, "GIFT").andExpect(status().isBadRequest());
		grant(owner, UUID.randomUUID(), until, "GIFT").andExpect(status().isNotFound());
		search(owner, "ab").andExpect(status().isBadRequest());
	}
}
