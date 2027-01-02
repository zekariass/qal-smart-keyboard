package com.qalsmartkeyboard.passwordmanager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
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

import com.qalsmartkeyboard.identity.token.AccessTokenService;
import com.qalsmartkeyboard.testsupport.contract.ContractValidated;

/**
 * The free limit on vault entries (V45): 3 by default, edited in the admin console, lifted by Premium. Only adding is
 * ever refused: entries over a lowered limit or after Premium ended stay readable, editable and deletable.
 */
@SpringBootTest(properties = { "qal.outbox.dispatcher-enabled=false", "qal.admin.enabled=true",
		"qal.entitlements.cache-ttl=0s" })
@AutoConfigureMockMvc
@ContractValidated
@Testcontainers
class PasswordVaultLimitIT {

	static final String SETTINGS = "/admin/v1/password-manager/settings";
	static final String BATCH = PasswordManagerIT.VAULT + "/entries/batch";

	@Container
	@ServiceConnection
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
			DockerImageName.parse(System.getProperty("qal.test.postgres-image", "postgres:18")));

	@Autowired MockMvc mvc;
	@Autowired JdbcTemplate jdbc;
	@Autowired AccessTokenService tokens;

	UUID user;
	UUID device;

	@BeforeEach
	void aFreeAccountWithAnEmptyVault() throws Exception {
		jdbc.update("UPDATE password_vault_settings SET free_entry_limit = 3");
		user = account(null);
		device = UUID.randomUUID();
		send(user, post(PasswordManagerIT.VAULT), PasswordManagerIT.vaultBody(UUID.randomUUID())).andExpect(status().isCreated())
			.andExpect(jsonPath("$.entryCount").value(0)).andExpect(jsonPath("$.entryLimit").value(3));
		send(user, post(PasswordManagerIT.VAULT + "/devices"), PasswordManagerIT.deviceBody(device)).andExpect(status().isCreated());
	}

	UUID account(String role) {
		UUID id = jdbc.queryForObject("INSERT INTO users (account_type, account_status, time_zone) "
				+ "VALUES ('REGISTERED', 'ACTIVE', 'Africa/Addis_Ababa') RETURNING id", UUID.class);
		if (role != null) {
			jdbc.update("INSERT INTO user_admin_roles (user_id, admin_role_id) SELECT ?, id FROM admin_roles WHERE role_code = ?",
					id, role);
		}
		return id;
	}

	ResultActions send(UUID as, MockHttpServletRequestBuilder request) throws Exception {
		return mvc.perform(request.header("Authorization",
				"Bearer " + tokens.issue(as, UUID.randomUUID(), null, "REGISTERED").value()));
	}

	ResultActions send(UUID as, MockHttpServletRequestBuilder request, String body) throws Exception {
		return send(as, request.contentType(MediaType.APPLICATION_JSON).content(body));
	}

	static String write(UUID entry, long base, int seed) {
		return "{\"entryId\":\"" + entry + "\",\"baseRevision\":" + base + ",\"nonce\":\"" + PasswordManagerIT.b64(12, seed)
			+ "\",\"ciphertext\":\"" + PasswordManagerIT.b64(48, seed) + "\",\"cryptoVersion\":1}";
	}

	static String remove(UUID entry, long base) {
		return "{\"entryId\":\"" + entry + "\",\"baseRevision\":" + base + ",\"deleted\":true}";
	}

	ResultActions batch(String... mutations) throws Exception {
		return send(user, post(BATCH), "{\"deviceId\":\"" + device + "\",\"mutations\":[" + String.join(",", mutations) + "]}");
	}

	List<UUID> save(int count) throws Exception {
		List<UUID> ids = java.util.stream.Stream.generate(UUID::randomUUID).limit(count).toList();
		batch(ids.stream().map(id -> write(id, 0, 1)).toArray(String[]::new)).andExpect(status().isOk());
		return ids;
	}

	void expectVault(int count, Integer limit) throws Exception {
		ResultActions vault = send(user, get(PasswordManagerIT.VAULT)).andExpect(status().isOk())
			.andExpect(jsonPath("$.entryCount").value(count));
		if (limit == null) vault.andExpect(jsonPath("$.entryLimit").doesNotExist());
		else vault.andExpect(jsonPath("$.entryLimit").value(limit));
	}

	void premium() {
		jdbc.update("""
				INSERT INTO user_subscriptions (user_id, plan_id, source_type, billing_mode, subscription_status,
				    current_period_start, current_period_end, started_at)
				SELECT ?, id, 'ADMIN_GRANT', 'GRANT', 'ACTIVE', now(), now() + INTERVAL '30 days', now()
				FROM subscription_plans WHERE plan_code = 'PREMIUM'""", user);
	}

	@Test
	void theFourthEntryIsRefusedWholeAndEditingDeletingAndReplacingStillWork() throws Exception {
		List<UUID> ids = save(3);
		// refused as a whole: the edit in the same batch is rolled back too
		batch(write(ids.get(0), 1, 5), write(UUID.randomUUID(), 0, 1)).andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("PASSWORD_LIMIT_REACHED"))
			.andExpect(jsonPath("$.entryLimit").value(3)).andExpect(jsonPath("$.entryCount").value(3));
		expectVault(3, 3);
		// the single-entry write has the same rule
		send(user, put(PasswordManagerIT.VAULT + "/entries/" + UUID.randomUUID()),
				PasswordManagerIT.entryBody(device, 0, PasswordManagerIT.b64(40, 7))).andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("PASSWORD_LIMIT_REACHED"));

		batch(write(ids.get(0), 1, 5)).andExpect(status().isOk());
		// one in, one out, whatever the order
		batch(write(UUID.randomUUID(), 0, 1), remove(ids.get(1), 2)).andExpect(status().isOk());
		expectVault(3, 3);
		// bringing a deleted entry back counts as adding
		long tombstone = jdbc.queryForObject("SELECT revision FROM password_vault_entries WHERE entry_id = ?", Long.class, ids.get(1));
		batch(write(ids.get(1), tombstone, 6)).andExpect(status().isForbidden());
		batch(remove(ids.get(2), 3)).andExpect(status().isOk());
		batch(write(ids.get(1), tombstone, 6)).andExpect(status().isOk());
		expectVault(3, 3);
	}

	@Test
	void premiumHasNoLimitAndItsEndKeepsEveryEntry() throws Exception {
		premium();
		List<UUID> ids = save(5);
		expectVault(5, null);

		jdbc.update("UPDATE user_subscriptions SET subscription_status = 'EXPIRED' WHERE user_id = ?", user);
		expectVault(5, 3);
		batch(write(UUID.randomUUID(), 0, 1)).andExpect(status().isForbidden()).andExpect(jsonPath("$.entryCount").value(5));
		send(user, get(PasswordManagerIT.VAULT + "/entries/" + ids.get(4) + "?deviceId=" + device)).andExpect(status().isOk());
		batch(write(ids.get(4), 5, 9)).andExpect(status().isOk());
		batch(remove(ids.get(0), 1)).andExpect(status().isOk());
		expectVault(4, 3);
	}

	@Test
	void theAdminChangesTheLimitWithAnAuditRowAndItAppliesAtOnce() throws Exception {
		UUID finance = account("FINANCE");
		int revision = jdbc.queryForObject("SELECT revision FROM password_vault_settings", Integer.class);
		send(finance, get(SETTINGS)).andExpect(status().isOk()).andExpect(jsonPath("$.freeEntryLimit").value(3))
			.andExpect(jsonPath("$.revision").value(revision));
		save(3);

		send(finance, put(SETTINGS), "{\"expectedRevision\":" + revision + ",\"freeEntryLimit\":4}").andExpect(status().isOk())
			.andExpect(jsonPath("$.freeEntryLimit").value(4)).andExpect(jsonPath("$.revision").value(revision + 1));
		save(1);
		expectVault(4, 4);
		assertThat(jdbc.queryForObject("SELECT metadata::text FROM audit_events WHERE action_code = 'PASSWORD_VAULT_SETTINGS_UPDATE' "
				+ "AND outcome = 'SUCCESS' AND actor_user_id = ?", String.class, finance))
			.contains("\"before\": {\"freeEntryLimit\": 3}", "\"after\": {\"freeEntryLimit\": 4}");

		// lowered to nothing: what is saved stays, nothing can be added
		send(finance, put(SETTINGS), "{\"expectedRevision\":" + (revision + 1) + ",\"freeEntryLimit\":0}").andExpect(status().isOk());
		expectVault(4, 0);
		batch(write(UUID.randomUUID(), 0, 1)).andExpect(status().isForbidden());

		send(finance, put(SETTINGS), "{\"expectedRevision\":" + revision + ",\"freeEntryLimit\":9}").andExpect(status().isConflict())
			.andExpect(jsonPath("$.currentRevision").value(revision + 2));
		for (String bad : List.of("-1", "100001", "null")) {
			send(finance, put(SETTINGS), "{\"expectedRevision\":" + (revision + 2) + ",\"freeEntryLimit\":" + bad + "}")
				.andExpect(status().isBadRequest());
		}
		for (UUID refused : List.of(user, account("SUPPORT"))) {
			send(refused, get(SETTINGS)).andExpect(status().isForbidden());
			send(refused, put(SETTINGS), "{\"expectedRevision\":1,\"freeEntryLimit\":9}").andExpect(status().isForbidden());
		}
		// an auditor may look, not change
		UUID auditor = account("AUDITOR");
		send(auditor, get(SETTINGS)).andExpect(status().isOk());
		send(auditor, put(SETTINGS), "{\"expectedRevision\":1,\"freeEntryLimit\":9}").andExpect(status().isForbidden());
	}
}
