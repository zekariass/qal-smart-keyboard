package com.qalsmartkeyboard.administration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import com.jayway.jsonpath.JsonPath;
import com.qalsmartkeyboard.identity.account.UserAccountStore;
import com.qalsmartkeyboard.identity.account.UserAccountStore.PhoneSignIn;
import com.qalsmartkeyboard.identity.token.AccessTokenService;
import com.qalsmartkeyboard.platform.crypto.EncryptionContext;
import com.qalsmartkeyboard.platform.crypto.UserDataEncryption;
import com.qalsmartkeyboard.testsupport.contract.ContractValidated;

/**
 * ADR 0005 amendment 2026-12-30: the owner sees the data keys per KEK version and starts the re-wrap job from the admin
 * API; every response is checked against the contract. With the application's own wiring (the local development KMS
 * of the test configuration, whose single version is its key id), a row whose version was never recorded is the
 * work to do.
 */
@SpringBootTest(properties = "qal.outbox.dispatcher-enabled=false")
@AutoConfigureMockMvc
@ContractValidated
@Testcontainers
class DataKeyAdminIT {

	@Container
	@ServiceConnection
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
			DockerImageName.parse(System.getProperty("qal.test.postgres-image", "postgres:18")));

	@Autowired
	MockMvc mvc;
	@Autowired
	JdbcTemplate jdbc;
	@Autowired
	DataSource dataSource;
	@Autowired
	AccessTokenService accessTokens;
	@Autowired
	UserAccountStore accounts;
	@Autowired
	TransactionTemplate transactions;
	@Autowired
	UserDataEncryption encryption;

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

	String wrapping(User u) throws Exception {
		return mvc.perform(get(DataKeyAdminController.WRAPPING).header("Authorization", u.bearer()))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
	}

	@Test
	void theOwnerSeesTheWorkStartsARunAndSeesItFinish() throws Exception {
		User owner = registered("SUPER_ADMIN");
		UUID user = registered(null).id();
		encryption.encryptString(user, EncryptionContext.of("user_destination_profiles", "label_ciphertext",
				UUID.randomUUID()), "x");
		jdbc.update("UPDATE user_data_keys SET kms_key_version = NULL WHERE user_id = ?", user); // wrapped before V44

		String before = wrapping(owner);
		String primary = JsonPath.read(before, "$.primaryKeyVersion");
		assertThat(primary).startsWith("local:");
		assertThat(((Number) JsonPath.read(before, "$.rowsOnOtherVersions")).longValue()).isGreaterThanOrEqualTo(1);
		List<Map<String, Object>> versions = JsonPath.read(before, "$.versions");
		assertThat(versions).filteredOn(v -> !v.containsKey("keyVersion")).singleElement()
				.satisfies(v -> assertThat(v).containsEntry("primary", false));

		mvc.perform(post(DataKeyAdminController.REWRAP).header("Authorization", owner.bearer()))
				.andExpect(status().isAccepted());

		String after = before;
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
		while (System.nanoTime() < deadline) {
			after = wrapping(owner);
			if (!(Boolean) JsonPath.read(after, "$.running")
					&& ((Number) JsonPath.read(after, "$.rowsOnOtherVersions")).longValue() == 0) {
				break;
			}
			Thread.sleep(100);
		}
		assertThat(((Number) JsonPath.read(after, "$.rowsOnOtherVersions")).longValue()).isZero();
		assertThat((Boolean) JsonPath.read(after, "$.running")).isFalse();
		assertThat((String) JsonPath.read(after, "$.versions[0].keyVersion")).isEqualTo(primary);
		assertThat((Boolean) JsonPath.read(after, "$.versions[0].primary")).isTrue();
		assertThat(jdbc.queryForObject("SELECT kms_key_version FROM user_data_keys WHERE user_id = ?", String.class,
				user)).isEqualTo(primary);

		Map<String, Object> audit = jdbc.queryForMap("""
				SELECT actor_type, actor_user_id, outcome FROM audit_events
				WHERE action_code = 'DATA_KEY_REWRAP_START' AND entity_type = 'user_data_keys'
				ORDER BY created_at DESC LIMIT 1""");
		assertThat(audit).containsEntry("actor_type", "ADMIN").containsEntry("actor_user_id", owner.id())
				.containsEntry("outcome", "SUCCESS");
	}

	@Test
	void aRunGoingOnElsewhereIs409AndShowsAsRunning() throws Exception {
		User owner = registered("SUPER_ADMIN");
		try (Connection other = dataSource.getConnection()) {
			assertThat(advisory(other, "pg_try_advisory_lock")).isTrue();
			try {
				mvc.perform(post(DataKeyAdminController.REWRAP).header("Authorization", owner.bearer()))
						.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REQUEST_IN_PROGRESS"));
				assertThat((Boolean) JsonPath.read(wrapping(owner), "$.running")).isTrue();
			}
			finally {
				advisory(other, "pg_advisory_unlock");
			}
		}
	}

	@Test
	void otherAdminsAndUsersAreRefused() throws Exception {
		for (User u : new User[] { registered("FINANCE"), registered(null) }) {
			mvc.perform(get(DataKeyAdminController.WRAPPING).header("Authorization", u.bearer()))
					.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
			mvc.perform(post(DataKeyAdminController.REWRAP).header("Authorization", u.bearer()))
					.andExpect(status().isForbidden());
		}
		mvc.perform(get(DataKeyAdminController.WRAPPING)).andExpect(status().isUnauthorized());
	}

	private static boolean advisory(Connection connection, String function) throws Exception {
		try (PreparedStatement statement = connection
				.prepareStatement("SELECT " + function + "(hashtextextended('qal.crypto.kek-rewrap', 0))")) {
			try (ResultSet rs = statement.executeQuery()) {
				rs.next();
				return rs.getBoolean(1);
			}
		}
	}
}
