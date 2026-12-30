package com.qalsmartkeyboard.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import com.jayway.jsonpath.JsonPath;
import com.qalsmartkeyboard.identity.GuestTrialLimits;
import com.qalsmartkeyboard.identity.account.UserAccountStore;
import com.qalsmartkeyboard.identity.account.UserAccountStore.PhoneSignIn;
import com.qalsmartkeyboard.identity.token.AccessTokenService;

/**
 * ADR 0008 amendment 2026-12-30: the owner edits the guest trial numbers in the admin console. Read with
 * {@code billing:read}, change with {@code prices:edit} (FINANCE, SUPER_ADMIN); every change is audited with the numbers
 * before and after, a stale revision is 409, bad numbers are 400, and the change reaches guest creation at once.
 */
@SpringBootTest(properties = "qal.outbox.dispatcher-enabled=false")
@AutoConfigureMockMvc
@Testcontainers
class GuestTrialAdminIT {

	static final String PATH = "/admin/v1/guest-trial/settings";

	@Container
	@ServiceConnection
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
			DockerImageName.parse(System.getProperty("qal.test.postgres-image", "postgres:18")));

	@Autowired
	MockMvc mvc;
	@Autowired
	JdbcTemplate jdbc;
	@Autowired
	AccessTokenService accessTokens;
	@Autowired
	UserAccountStore accounts;
	@Autowired
	TransactionTemplate transactions;
	@Autowired
	GuestTrialLimits limits;

	record User(UUID id, String bearer) {
	}

	User registered(String role) {
		UUID id = transactions.execute(s -> {
			String phone = "+2519" + String.format("%08d", ThreadLocalRandom.current().nextInt(100_000_000));
			return ((PhoneSignIn.SignedIn) accounts.signInWithPhone(phone, true, Instant.now())).user().id();
		});
		if (role != null) {
			jdbc.update("INSERT INTO user_admin_roles (user_id, admin_role_id) SELECT ?, id FROM admin_roles "
					+ "WHERE role_code = ?", id, role);
		}
		return new User(id, "Bearer " + accessTokens.issue(id, UUID.randomUUID(), null, "REGISTERED").value());
	}

	ResultActions replace(User u, String body) throws Exception {
		return mvc.perform(put(PATH).header("Authorization", u.bearer()).contentType(MediaType.APPLICATION_JSON)
				.content(body));
	}

	static String body(int revision, String verified, String basic, int perConnection, String pool) {
		return "{\"expectedRevision\":" + revision + ",\"verifiedDailyCredits\":" + verified + ",\"basicDailyCredits\":"
				+ basic + ",\"basicGuestsPerConnectionPerDay\":" + perConnection + ",\"dailyPoolCredits\":" + pool + "}";
	}

	@Test
	void financeReadsTheDefaultsChangesThemWithAnAuditRowAndGuestCreationSeesTheChange() throws Exception {
		User finance = registered("FINANCE");
		String read = mvc.perform(get(PATH).header("Authorization", finance.bearer())).andExpect(status().isOk())
				.andExpect(jsonPath("$.verifiedDailyCredits").value(5)).andExpect(jsonPath("$.basicDailyCredits").value(2))
				.andExpect(jsonPath("$.basicGuestsPerConnectionPerDay").value(10))
				.andExpect(jsonPath("$.dailyPoolCredits").value(2000)).andExpect(jsonPath("$.poolGrantedCredits").value(0))
				.andExpect(jsonPath("$.marketTimeZone").value("Africa/Addis_Ababa")).andReturn().getResponse()
				.getContentAsString();
		int revision = JsonPath.read(read, "$.revision");

		replace(finance, body(revision, "6", "1.5", 25, "5000")).andExpect(status().isOk())
				.andExpect(jsonPath("$.verifiedDailyCredits").value(6)).andExpect(jsonPath("$.basicDailyCredits").value(1.5))
				.andExpect(jsonPath("$.basicGuestsPerConnectionPerDay").value(25))
				.andExpect(jsonPath("$.dailyPoolCredits").value(5000)).andExpect(jsonPath("$.revision").value(revision + 1));
		assertThat(limits.basicGuestsPerConnectionPerDay()).isEqualTo(25);

		Map<String, Object> audit = jdbc.queryForMap("""
				SELECT actor_type, actor_user_id, entity_id, outcome, metadata::text AS metadata FROM audit_events
				WHERE action_code = 'GUEST_TRIAL_SETTINGS_UPDATE' AND entity_type = 'guest_trial_settings'
				ORDER BY created_at DESC LIMIT 1""");
		assertThat(audit).containsEntry("actor_type", "ADMIN").containsEntry("actor_user_id", finance.id())
				.containsEntry("entity_id", "global").containsEntry("outcome", "SUCCESS");
		String metadata = (String) audit.get("metadata");
		assertThat(metadata).contains("\"previousRevision\": " + revision).contains("\"basicDailyCredits\": \"2\"")
				.contains("\"basicDailyCredits\": \"1.5\"").contains("\"dailyPoolCredits\": \"5000\"");

		// the revision just used is stale now
		replace(finance, body(revision, "6", "1.5", 25, "5000")).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("REVISION_CONFLICT"))
				.andExpect(jsonPath("$.currentRevision").value(revision + 1));
		// put the defaults back for the other tests
		replace(finance, body(revision + 1, "5", "2", 10, "2000")).andExpect(status().isOk());
	}

	@Test
	void outOfRangeNumbersAre400AndChangeNothing() throws Exception {
		User finance = registered("FINANCE");
		int revision = JsonPath.read(mvc.perform(get(PATH).header("Authorization", finance.bearer()))
				.andReturn().getResponse().getContentAsString(), "$.revision");
		for (String[] bad : new String[][] { { "-1", "2", "10", "2000", "verifiedDailyCredits" },
				{ "5", "1001", "10", "2000", "basicDailyCredits" }, { "5", "2", "0", "2000", "basicGuestsPerConnectionPerDay" },
				{ "5", "2", "10", "-5", "dailyPoolCredits" }, { "5", "0.0000001", "10", "2000", "basicDailyCredits" } }) {
			replace(finance, body(revision, bad[0], bad[1], Integer.parseInt(bad[2]), bad[3]))
					.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
					.andExpect(jsonPath("$.errors[0].field").value(bad[4]));
		}
		replace(finance, "{\"expectedRevision\":" + revision + "}").andExpect(status().isBadRequest());
		assertThat(jdbc.queryForObject("SELECT revision FROM guest_trial_settings", Integer.class)).isEqualTo(revision);
	}

	@Test
	void withoutThePermissionsTheSettingsAreForbiddenAndTheRefusalIsAudited() throws Exception {
		User nobody = registered(null);
		mvc.perform(get(PATH).header("Authorization", nobody.bearer())).andExpect(status().isForbidden());
		replace(nobody, body(1, "50", "50", 10, "100000")).andExpect(status().isForbidden());
		assertThat(jdbc.queryForObject("""
				SELECT count(*) FROM audit_events WHERE actor_user_id = ? AND outcome = 'DENIED'
				  AND action_code = 'GUEST_TRIAL_SETTINGS_UPDATE'""", Integer.class, nobody.id())).isEqualTo(1);
		// a language editor is an admin, but holds neither billing:read nor prices:edit
		User editor = registered("LANGUAGE_EDITOR");
		mvc.perform(get(PATH).header("Authorization", editor.bearer())).andExpect(status().isForbidden());
		mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
		assertThat(jdbc.queryForObject("SELECT verified_daily_credits FROM guest_trial_settings", Integer.class))
				.isNotEqualTo(50);
	}
}
