package com.qalsmartkeyboard.passwordmanager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import com.qalsmartkeyboard.identity.ExportWriter;
import com.qalsmartkeyboard.identity.token.AccessTokenService;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultEntryBatch;
import com.qalsmartkeyboard.passwordmanager.PasswordManagerDtos.PasswordVaultEntryMutation;
import com.qalsmartkeyboard.platform.ApiErrorCode;
import com.qalsmartkeyboard.platform.ApiException;
import com.qalsmartkeyboard.testsupport.contract.ContractValidated;

/**
 * End-to-end vault and catalogue tests on PostgreSQL: zero-knowledge shapes, user isolation, device revocation,
 * compare-and-set revisions (entries and key material), tombstones, incremental sync, soft deletion with reactivation and
 * purge, KDF and ciphertext bounds, the product switch, catalogue administration and dynamic version changes.
 */
@SpringBootTest(properties = { "qal.outbox.dispatcher-enabled=false", "qal.admin.enabled=true" })
@AutoConfigureMockMvc
@ContractValidated
@Testcontainers
class PasswordManagerIT {

	@Container
	@ServiceConnection
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
			DockerImageName.parse(System.getProperty("qal.test.postgres-image", "postgres:18")))
			.withStartupTimeout(java.time.Duration.ofMinutes(4));

	static final String VAULT = "/api/v1/me/password-vault";
	static final String CATALOG = "/api/v1/password-manager/websites";
	static final String ADMIN = "/admin/v1/password-manager/websites";

	@Autowired MockMvc mvc;
	@Autowired JdbcTemplate jdbc;
	@Autowired AccessTokenService tokens;
	@Autowired PasswordVaultService service;
	@Autowired PasswordManagerLifecycle lifecycle;
	@Autowired PasswordVaultRetention retention;
	@Autowired TransactionTemplate transactions;

	UUID user() {
		return jdbc.queryForObject("INSERT INTO users (account_type, account_status, time_zone) VALUES ('REGISTERED', 'ACTIVE', 'Africa/Addis_Ababa') RETURNING id", UUID.class);
	}

	String bearer(UUID user) {
		return "Bearer " + tokens.issue(user, UUID.randomUUID(), null, "REGISTERED").value();
	}

	void admin(UUID user) {
		jdbc.update("""
				INSERT INTO user_admin_roles (user_id, admin_role_id)
				SELECT ?, id FROM admin_roles WHERE role_code = 'PASSWORD_CATALOG_MANAGER'
				""", user);
	}

	static String b64(int bytes, int seed) {
		byte[] out = new byte[bytes];
		for (int i = 0; i < bytes; i++) out[i] = (byte)(i + seed);
		return Base64.getEncoder().encodeToString(out);
	}

	/** KDF metadata and both wrapped keys, as members of a JSON object; [seed] makes one set differ from another. */
	static String keyMaterial(int saltBytes, int memoryKiB, int seed) {
		return "\"kdfAlgorithm\":\"ARGON2ID\",\"kdfVersion\":1,\"kdfSalt\":\"" + b64(saltBytes, seed + 1) + "\","
			+ "\"kdfParameters\":{\"memoryKiB\":" + memoryKiB + ",\"iterations\":2,\"parallelism\":1},"
			+ "\"wrappedDekNonce\":\"" + b64(12, seed + 2) + "\",\"wrappedDekCiphertext\":\"" + b64(48, seed + 3) + "\","
			+ "\"recoveryWrappedDekNonce\":\"" + b64(12, seed + 4) + "\",\"recoveryWrappedDekCiphertext\":\"" + b64(48, seed + 5)
			+ "\",\"cryptoVersion\":1";
	}

	static String vaultBody(UUID vaultId, int saltBytes, int memoryKiB, int seed) {
		return "{\"vaultId\":\"" + vaultId + "\"," + keyMaterial(saltBytes, memoryKiB, seed) + "}";
	}

	static String vaultBody(UUID vaultId) {
		return vaultBody(vaultId, 16, 8192, 0);
	}

	/** A key-material replacement; [expectations] is empty or further members, for example the expected revisions. */
	static String cryptoBody(int saltBytes, int memoryKiB, int seed, String expectations) {
		return "{" + keyMaterial(saltBytes, memoryKiB, seed) + (expectations.isEmpty() ? "" : "," + expectations) + "}";
	}

	static String deviceBody(UUID device) {
		return "{\"deviceId\":\"" + device + "\",\"deviceName\":\"Pixel\",\"platform\":\"ANDROID\"}";
	}

	static String batchBody(UUID device, UUID entry, long base, String ciphertext) {
		return "{\"deviceId\":\"" + device + "\",\"mutations\":[{\"entryId\":\"" + entry + "\",\"baseRevision\":" + base
			+ ",\"nonce\":\"" + b64(12, 9) + "\",\"ciphertext\":\"" + ciphertext + "\",\"cryptoVersion\":1}]}";
	}

	ResultActions send(UUID user, MockHttpServletRequestBuilder request) throws Exception {
		return mvc.perform(request.header("Authorization", bearer(user)));
	}

	ResultActions send(UUID user, MockHttpServletRequestBuilder request, String body) throws Exception {
		return send(user, request.contentType(MediaType.APPLICATION_JSON).content(body));
	}

	void upload(UUID user, UUID device, UUID entry, long base, String ciphertext) throws Exception {
		send(user, post(VAULT + "/entries/batch"), batchBody(device, entry, base, ciphertext)).andExpect(status().isOk())
			.andExpect(jsonPath("$.results[0].status").value("APPLIED"));
	}

	int rows(String table, String column, UUID value) {
		return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE " + column + " = ?", Integer.class, value);
	}

	/** Every operation on an existing vault, as the owner of a registered device would call it. */
	List<ResultActions> everyVaultOperation(UUID user, UUID device, UUID entry) throws Exception {
		return List.of(
			send(user, get(VAULT)),
			send(user, get(VAULT + "/export")),
			send(user, put(VAULT + "/crypto"), cryptoBody(16, 8192, 100, "")),
			send(user, put(VAULT + "/crypto"), cryptoBody(16, 8192, 100, "\"expectedCryptoRevision\":0")),
			send(user, delete(VAULT)),
			send(user, get(VAULT + "/devices")),
			send(user, post(VAULT + "/devices"), deviceBody(device)),
			send(user, post(VAULT + "/devices"), deviceBody(UUID.randomUUID())),
			send(user, post(VAULT + "/devices/" + device + "/revoke")),
			send(user, get(VAULT + "/entries/" + entry + "?deviceId=" + device)),
			send(user, put(VAULT + "/entries/" + entry), entryBody(device, 1, b64(40, 7))),
			send(user, delete(VAULT + "/entries/" + entry + "?deviceId=" + device + "&baseRevision=1")),
			send(user, post(VAULT + "/entries/batch"), batchBody(device, UUID.randomUUID(), 0, b64(40, 8))),
			send(user, get(VAULT + "/changes?deviceId=" + device + "&sinceRevision=0")));
	}

	void createVault(UUID user, UUID vaultId) throws Exception {
		mvc.perform(post(VAULT).header("Authorization", bearer(user)).contentType(MediaType.APPLICATION_JSON)
			.content(vaultBody(vaultId))).andExpect(status().isCreated())
			.andExpect(jsonPath("$.vaultId").value(vaultId.toString()))
			.andExpect(jsonPath("$.revision").value(0));
	}

	UUID registerDevice(UUID user) throws Exception {
		UUID device = UUID.randomUUID();
		mvc.perform(post(VAULT + "/devices").header("Authorization", bearer(user)).contentType(MediaType.APPLICATION_JSON)
			.content("{\"deviceId\":\"" + device + "\",\"deviceName\":\"Pixel\",\"platform\":\"ANDROID\"}"))
			.andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("ACTIVE"));
		return device;
	}

	static String entryBody(UUID device, long base, String ciphertext) {
		return "{\"deviceId\":\"" + device + "\",\"baseRevision\":" + base + ",\"nonce\":\"" + b64(12, 9)
			+ "\",\"ciphertext\":\"" + ciphertext + "\",\"cryptoVersion\":1}";
	}

	@Test
	void vaultSyncDeviceIsolationTombstonesAndNoPlaintext() throws Exception {
		UUID user = user();
		UUID other = user();
		UUID vault = UUID.randomUUID();
		UUID entry = UUID.randomUUID();
		createVault(user, vault);
		UUID device = registerDevice(user);

		String ciphertext = b64(48, 20);
		mvc.perform(put(VAULT + "/entries/" + entry).header("Authorization", bearer(user))
			.contentType(MediaType.APPLICATION_JSON).content(entryBody(device, 0, ciphertext)))
			.andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1))
			.andExpect(jsonPath("$.ciphertext").value(ciphertext));

		// A second account cannot read metadata, entries, devices or changes.
		mvc.perform(get(VAULT).header("Authorization", bearer(other))).andExpect(status().isNotFound());
		mvc.perform(get(VAULT + "/entries/" + entry + "?deviceId=" + device).header("Authorization", bearer(other)))
			.andExpect(status().isNotFound());

		// A stale compare-and-set revision conflicts; the retry with identical bytes is idempotent.
		mvc.perform(put(VAULT + "/entries/" + entry).header("Authorization", bearer(user))
			.contentType(MediaType.APPLICATION_JSON).content(entryBody(device, 0, ciphertext)))
			.andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));
		mvc.perform(put(VAULT + "/entries/" + entry).header("Authorization", bearer(user))
			.contentType(MediaType.APPLICATION_JSON).content(entryBody(device, 0, b64(49, 60))))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REVISION_CONFLICT"));

		mvc.perform(delete(VAULT + "/entries/" + entry + "?deviceId=" + device + "&baseRevision=1")
			.header("Authorization", bearer(user))).andExpect(status().isNoContent());
		mvc.perform(get(VAULT + "/changes?deviceId=" + device + "&sinceRevision=0").header("Authorization", bearer(user)))
			// One row per entry at its latest revision: the tombstone (revision 2) replaces the earlier write.
			.andExpect(status().isOk()).andExpect(jsonPath("$.entries.length()").value(1))
			.andExpect(jsonPath("$.entries[0].revision").value(2))
			.andExpect(jsonPath("$.entries[0].deleted").value(true))
			.andExpect(jsonPath("$.entries[0].ciphertext").doesNotExist());

		mvc.perform(post(VAULT + "/devices/" + device + "/revoke").header("Authorization", bearer(user)))
			.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REVOKED"));
		mvc.perform(get(VAULT + "/changes?deviceId=" + device + "&sinceRevision=0").header("Authorization", bearer(user)))
			.andExpect(status().isForbidden());
		// Registering the revoked device id again does not re-activate it (the client syncs before every unlock).
		mvc.perform(post(VAULT + "/devices").header("Authorization", bearer(user)).contentType(MediaType.APPLICATION_JSON)
			.content("{\"deviceId\":\"" + device + "\",\"deviceName\":\"Pixel\",\"platform\":\"ANDROID\"}"))
			.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
		mvc.perform(get(VAULT + "/changes?deviceId=" + device + "&sinceRevision=0").header("Authorization", bearer(user)))
			.andExpect(status().isForbidden());
		mvc.perform(post(VAULT + "/entries/batch").header("Authorization", bearer(user)).contentType(MediaType.APPLICATION_JSON)
			.content("{\"deviceId\":\"" + device + "\",\"mutations\":[{\"entryId\":\"" + UUID.randomUUID()
				+ "\",\"baseRevision\":0,\"nonce\":\"" + b64(12, 9) + "\",\"ciphertext\":\"" + b64(48, 70) + "\",\"cryptoVersion\":1}]}"))
			.andExpect(status().isForbidden());
		// An active device re-registering (every sync does) stays active; a new device id enrols normally.
		UUID fresh = registerDevice(user);
		mvc.perform(post(VAULT + "/devices").header("Authorization", bearer(user)).contentType(MediaType.APPLICATION_JSON)
			.content("{\"deviceId\":\"" + fresh + "\",\"deviceName\":\"Pixel 9\",\"platform\":\"ANDROID\"}"))
			.andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.deviceName").value("Pixel 9"));

		String dbCipher = jdbc.queryForObject("SELECT encode(ciphertext, 'escape') FROM password_vault_entries WHERE vault_id=?", String.class, vault);
		assertThat(dbCipher).isNull(); // deletion tombstoned the ciphertext
		String audit = jdbc.queryForObject("SELECT string_agg(event_type, ',') FROM password_vault_audit_events WHERE vault_id=?", String.class, vault);
		assertThat(audit).contains("VAULT_CREATED", "DEVICE_REGISTERED", "DEVICE_REVOKED", "ENTRIES_MUTATED");
		assertThat(audit).doesNotContain("password", "username", ciphertext);
	}

	@Test
	void catalogueIsBackendManagedVersionedAndAdminControlled() throws Exception {
		UUID user = user();
		UUID admin = user();
		admin(admin);

		mvc.perform(get(CATALOG).header("Authorization", bearer(user))).andExpect(status().isOk())
			.andExpect(jsonPath("$.websites.length()").value(org.hamcrest.Matchers.greaterThan(10)))
			.andExpect(jsonPath("$.catalogVersion").value(1));
		mvc.perform(get(CATALOG + "?query=github&category=WORK_AND_DEVELOPMENT").header("Authorization", bearer(user)))
			.andExpect(status().isOk()).andExpect(jsonPath("$.websites[0].slug").value("github"));

		// A normal user is not a catalogue administrator.
		String create = "{\"slug\":\"example-bank\",\"name\":\"Example Bank\",\"canonicalUrl\":\"https://www.example-bank.com\","
			+ "\"domains\":[\"example-bank.com\",\"www.example-bank.com\"],\"category\":\"OTHER\",\"isActive\":true,\"sortOrder\":900}";
		mvc.perform(post(ADMIN).header("Authorization", bearer(user)).contentType(MediaType.APPLICATION_JSON).content(create))
			.andExpect(status().isForbidden());

		mvc.perform(post(ADMIN).header("Authorization", bearer(admin)).contentType(MediaType.APPLICATION_JSON).content(create))
			.andExpect(status().isCreated()).andExpect(jsonPath("$.slug").value("example-bank"))
			.andExpect(jsonPath("$.catalogVersion").value(2));
		// New administrator data is visible through the ordinary client catalogue without an app release.
		mvc.perform(get(CATALOG).queryParam("query", "Example Bank").header("Authorization", bearer(user)))
			.andExpect(status().isOk()).andExpect(jsonPath("$.websites[0].slug").value("example-bank"))
			.andExpect(jsonPath("$.catalogVersion").value(2));

		UUID id = jdbc.queryForObject("SELECT id FROM password_website_catalog WHERE slug='example-bank'", UUID.class);
		mvc.perform(patch(ADMIN + "/" + id + "/status").header("Authorization", bearer(admin))
			.contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
			.andExpect(status().isOk()).andExpect(jsonPath("$.isActive").value(false));
		mvc.perform(get(CATALOG).queryParam("query", "Example Bank").header("Authorization", bearer(user)))
			.andExpect(status().isOk()).andExpect(jsonPath("$.websites.length()").value(0));
		mvc.perform(get(CATALOG + "/changes?sinceVersion=1").header("Authorization", bearer(user)))
			.andExpect(status().isOk()).andExpect(jsonPath("$.changes.length()").value(1))
			// One row per website carrying its latest state: created and then deactivated is one inactive row.
			.andExpect(jsonPath("$.changes[0].website.slug").value("example-bank"))
			.andExpect(jsonPath("$.changes[0].website.isActive").value(false))
			.andExpect(jsonPath("$.changes[0].deleted").value(false));

		// Unsafe or unvalidated associations are rejected.
		String bad = create.replace("https://www.example-bank.com", "javascript:alert(1)");
		mvc.perform(post(ADMIN).header("Authorization", bearer(admin)).contentType(MediaType.APPLICATION_JSON).content(bad))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
	}

	@Test
	void deletedVaultIsKeptButNotFoundOnEveryReadAndWrite() throws Exception {
		UUID user = user();
		UUID vault = UUID.randomUUID();
		UUID entry = UUID.randomUUID();
		createVault(user, vault);
		UUID device = registerDevice(user);
		upload(user, device, entry, 0, b64(48, 20));

		send(user, delete(VAULT)).andExpect(status().isNoContent());

		for (ResultActions result : everyVaultOperation(user, device, entry)) {
			result.andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
		}
		// Soft delete: the rows are still there, untouched by the refused writes.
		assertThat(jdbc.queryForObject("SELECT vault_status FROM password_vaults WHERE id = ? AND deleted_at IS NOT NULL",
				String.class, vault)).isEqualTo("DELETED");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM password_vault_entries WHERE vault_id = ? AND ciphertext IS NOT NULL",
				Integer.class, vault)).isEqualTo(1);
		assertThat(rows("password_vault_devices", "vault_id", vault)).isEqualTo(1);
		assertThat(jdbc.queryForObject("SELECT status FROM password_vault_devices WHERE vault_id = ?", String.class, vault))
			.isEqualTo("ACTIVE");
		assertThat(jdbc.queryForObject("SELECT crypto_revision FROM password_vaults WHERE id = ?", Long.class, vault)).isZero();
	}

	@Test
	void creatingADeletedVaultIdAgainReactivatesItWithItsEntriesAndWithMonotonicRevisions() throws Exception {
		UUID user = user();
		UUID vault = UUID.randomUUID();
		UUID oldEntry = UUID.randomUUID();
		createVault(user, vault);
		UUID device = registerDevice(user);
		UUID revoked = registerDevice(user);
		send(user, post(VAULT + "/devices/" + revoked + "/revoke")).andExpect(status().isOk());
		upload(user, device, oldEntry, 0, b64(48, 20));
		upload(user, device, UUID.randomUUID(), 0, b64(48, 21));
		send(user, delete(VAULT)).andExpect(status().isNoContent());

		send(user, post(VAULT), vaultBody(vault, 16, 32768, 50)).andExpect(status().isCreated())
			.andExpect(jsonPath("$.vaultId").value(vault.toString()))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.revision").value(2))
			.andExpect(jsonPath("$.cryptoRevision").value(1))
			.andExpect(jsonPath("$.kdfSalt").value(b64(16, 51)))
			.andExpect(jsonPath("$.kdfParameters.memoryKiB").value(32768))
			.andExpect(jsonPath("$.wrappedDekCiphertext").value(b64(48, 53)))
			.andExpect(jsonPath("$.recoveryWrappedDekCiphertext").value(b64(48, 55)));

		assertThat(rows("password_vaults", "user_id", user)).isEqualTo(1);
		// The rows the vault held when it was deleted come back with it: a restoring device with an older copy can merge them.
		assertThat(rows("password_vault_entries", "vault_id", vault)).isEqualTo(2);
		send(user, get(VAULT + "/changes?deviceId=" + device + "&sinceRevision=0")).andExpect(status().isOk())
			.andExpect(jsonPath("$.entries.length()").value(2)).andExpect(jsonPath("$.vaultRevision").value(2));
		// A revocation made before the deletion stays final.
		send(user, post(VAULT + "/devices"), deviceBody(revoked)).andExpect(status().isForbidden());
		send(user, get(VAULT + "/changes?deviceId=" + revoked + "&sinceRevision=0")).andExpect(status().isForbidden());
		// An old entry keeps its revision: a write from nothing conflicts, a write on its revision lands after every old one.
		send(user, post(VAULT + "/entries/batch"), batchBody(device, oldEntry, 0, b64(48, 22)))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.currentRevision").value(1));
		upload(user, device, oldEntry, 1, b64(48, 22));
		send(user, get(VAULT + "/changes?deviceId=" + device + "&sinceRevision=2")).andExpect(status().isOk())
			.andExpect(jsonPath("$.entries.length()").value(1)).andExpect(jsonPath("$.entries[0].revision").value(3));
		// Key material read before the deletion cannot be written back.
		send(user, put(VAULT + "/crypto"), cryptoBody(16, 8192, 80, "\"expectedCryptoRevision\":0"))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.currentCryptoRevision").value(1));
		assertThat(jdbc.queryForObject("SELECT count(*) FROM password_vault_audit_events WHERE vault_id = ? "
				+ "AND event_type = 'VAULT_CREATED' AND metadata ->> 'reactivated' = 'true' AND metadata ->> 'keptEntryRows' = '2'",
				Integer.class, vault)).isEqualTo(1);
	}

	@Test
	void anotherAccountsVaultIdCanNeverBeTakenOrReactivated() throws Exception {
		UUID owner = user();
		UUID intruder = user();
		UUID vault = UUID.randomUUID();
		createVault(owner, vault);
		UUID device = registerDevice(owner);
		upload(owner, device, UUID.randomUUID(), 0, b64(48, 20));
		String before = jdbc.queryForObject("SELECT encode(wrapped_dek_ciphertext, 'base64') FROM password_vaults WHERE id = ?",
				String.class, vault);

		// While the vault is live, and while it is deleted but not purged.
		send(intruder, post(VAULT), vaultBody(vault, 16, 8192, 90)).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("REVISION_CONFLICT"));
		send(owner, delete(VAULT)).andExpect(status().isNoContent());
		send(intruder, post(VAULT), vaultBody(vault, 16, 8192, 90)).andExpect(status().isConflict());
		send(intruder, get(VAULT)).andExpect(status().isNotFound());

		assertThat(jdbc.queryForObject("SELECT user_id FROM password_vaults WHERE id = ?", UUID.class, vault)).isEqualTo(owner);
		assertThat(jdbc.queryForObject("SELECT vault_status FROM password_vaults WHERE id = ?", String.class, vault))
			.isEqualTo("DELETED");
		assertThat(jdbc.queryForObject("SELECT encode(wrapped_dek_ciphertext, 'base64') FROM password_vaults WHERE id = ?",
				String.class, vault)).isEqualTo(before);
		assertThat(rows("password_vault_entries", "vault_id", vault)).isEqualTo(1);
		assertThat(rows("password_vaults", "user_id", intruder)).isZero();

		// The owner may start a different vault beside the deleted one; the deleted id then waits for its purge.
		UUID next = UUID.randomUUID();
		createVault(owner, next);
		send(owner, post(VAULT), vaultBody(vault)).andExpect(status().isConflict());
		send(owner, get(VAULT)).andExpect(status().isOk()).andExpect(jsonPath("$.vaultId").value(next.toString()));
		assertThat(rows("password_vaults", "user_id", owner)).isEqualTo(2);
	}

	@Test
	void deletedVaultsArePurgedAfterThirtyDays() throws Exception {
		UUID dueUser = user();
		UUID recentUser = user();
		UUID liveUser = user();
		UUID due = UUID.randomUUID();
		UUID recent = UUID.randomUUID();
		UUID live = UUID.randomUUID();
		createVault(dueUser, due);
		upload(dueUser, registerDevice(dueUser), UUID.randomUUID(), 0, b64(48, 20));
		createVault(recentUser, recent);
		createVault(liveUser, live);
		send(dueUser, delete(VAULT)).andExpect(status().isNoContent());
		send(recentUser, delete(VAULT)).andExpect(status().isNoContent());
		Instant now = Instant.now();
		jdbc.update("UPDATE password_vaults SET deleted_at = ? WHERE id = ?", Timestamp.from(now.minus(Duration.ofDays(31))), due);
		jdbc.update("UPDATE password_vaults SET deleted_at = ? WHERE id = ?", Timestamp.from(now.minus(Duration.ofDays(29))), recent);
		// Age alone never purges a live vault.
		jdbc.update("UPDATE password_vaults SET created_at = ?, updated_at = ? WHERE id = ?",
				Timestamp.from(now.minus(Duration.ofDays(400))), Timestamp.from(now.minus(Duration.ofDays(400))), live);

		assertThat(retention.rules()).singleElement().satisfies(rule -> {
			assertThat(rule.code()).isEqualTo("deleted-password-vaults");
			assertThat(rule.period()).isEqualTo(Duration.ofDays(30));
			assertThat(rule.executable()).isTrue();
		});
		var rule = retention.rules().getFirst();
		transactions.executeWithoutResult(s -> retention.purge(rule, now, now.minus(rule.period()), 100));

		assertThat(rows("password_vaults", "id", due)).isZero();
		assertThat(rows("password_vault_entries", "vault_id", due)).isZero();
		assertThat(rows("password_vault_devices", "vault_id", due)).isZero();
		assertThat(rows("password_vaults", "id", recent)).isEqualTo(1);
		assertThat(rows("password_vaults", "id", live)).isEqualTo(1);
		// After the purge the id is free: it starts a new vault.
		createVault(dueUser, due);
	}

	@Test
	void accountDeletionHardDeletesAndPrivacyExportIncludesDeletedVaults() throws Exception {
		UUID user = user();
		UUID deleted = UUID.randomUUID();
		createVault(user, deleted);
		upload(user, registerDevice(user), UUID.randomUUID(), 0, b64(48, 20));
		send(user, delete(VAULT)).andExpect(status().isNoContent());
		UUID live = UUID.randomUUID();
		createVault(user, live);
		registerDevice(user);

		Map<String, List<Map<String, Object>>> sections = new HashMap<>();
		lifecycle.exportUser(user, new ExportWriter() {
			@Override
			public void section(String code, String dataClass, String description, List<Map<String, Object>> rows) {
				sections.put(code, rows);
			}

			@Override
			public void excluded(String code, String reason) {
			}
		});
		assertThat(sections.get("passwordVault")).extracting(row -> row.get("vaultStatus"))
			.containsExactlyInAnyOrder("DELETED", "ACTIVE");
		assertThat(sections.get("passwordVaultEntries")).hasSize(1);
		assertThat(sections.get("passwordVaultDevices")).hasSize(2);

		transactions.executeWithoutResult(s -> lifecycle.purgeUser(user, Instant.now()));
		assertThat(rows("password_vaults", "user_id", user)).isZero();
		assertThat(rows("password_vault_entries", "vault_id", deleted)).isZero();
		assertThat(rows("password_vault_devices", "user_id", user)).isZero();
		assertThat(rows("password_vault_audit_events", "user_id", user)).isZero();
	}

	@Test
	void aWriteThatWaitsForADeletionFindsNoVault() throws Exception {
		UUID user = user();
		UUID vault = UUID.randomUUID();
		createVault(user, vault);
		UUID device = registerDevice(user);
		var batch = new PasswordVaultEntryBatch(device,
				List.of(new PasswordVaultEntryMutation(UUID.randomUUID(), 0L, b64(12, 9), b64(48, 20), 1, false)));

		try (ExecutorService other = Executors.newSingleThreadExecutor()) {
			Future<?> write = transactions.execute(s -> {
				service.deleteVault(user); // joins this transaction, which now holds the vault row
				Future<?> pending = other.submit(() -> service.mutate(user, batch));
				long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
				while (jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE NOT granted", Integer.class) == 0) {
					assertThat(System.nanoTime()).as("the write waits for the row lock").isLessThan(deadline);
					Thread.onSpinWait();
				}
				return pending;
			});
			assertThatThrownBy(() -> write.get(20, TimeUnit.SECONDS)).cause()
				.isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ApiErrorCode.NOT_FOUND));
		}
		assertThat(rows("password_vault_entries", "vault_id", vault)).isZero();
	}

	@Test
	void keyMaterialHasItsOwnCompareAndSetAndOlderClientsKeepTheEarlierRule() throws Exception {
		UUID user = user();
		UUID vault = UUID.randomUUID();
		send(user, post(VAULT), vaultBody(vault)).andExpect(status().isCreated()).andExpect(jsonPath("$.cryptoRevision").value(0));
		UUID device = registerDevice(user);
		upload(user, device, UUID.randomUUID(), 0, b64(48, 20)); // revision 1: another device wrote an entry

		// With expectedCryptoRevision the entry revision no longer matters, even when a stale one is sent along.
		send(user, put(VAULT + "/crypto"), cryptoBody(16, 8192, 10, "\"expectedCryptoRevision\":0,\"expectedRevision\":0"))
			.andExpect(status().isOk()).andExpect(jsonPath("$.cryptoRevision").value(1))
			.andExpect(jsonPath("$.revision").value(1));
		// A second replacement based on the same read loses and changes nothing.
		send(user, put(VAULT + "/crypto"), cryptoBody(16, 8192, 30, "\"expectedCryptoRevision\":0,\"expectedRevision\":1"))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REVISION_CONFLICT"))
			.andExpect(jsonPath("$.currentCryptoRevision").value(1)).andExpect(jsonPath("$.currentRevision").value(1));
		send(user, get(VAULT)).andExpect(jsonPath("$.wrappedDekCiphertext").value(b64(48, 13)))
			.andExpect(jsonPath("$.cryptoRevision").value(1));

		// An older client: expectedRevision against the entry revision, exactly as before; the counter still moves.
		send(user, put(VAULT + "/crypto"), cryptoBody(16, 32768, 40, "\"expectedRevision\":0"))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.currentRevision").value(1));
		send(user, put(VAULT + "/crypto"), cryptoBody(16, 32768, 40, "\"expectedRevision\":1"))
			.andExpect(status().isOk()).andExpect(jsonPath("$.cryptoRevision").value(2));
		// A regenerated client that does not set the field yet serialises it as null: the same rule.
		send(user, put(VAULT + "/crypto"), cryptoBody(16, 32768, 60, "\"expectedRevision\":1,\"expectedCryptoRevision\":null"))
			.andExpect(status().isOk()).andExpect(jsonPath("$.cryptoRevision").value(3));
		send(user, put(VAULT + "/crypto"), cryptoBody(16, 32768, 70, ""))
			.andExpect(status().isOk()).andExpect(jsonPath("$.cryptoRevision").value(4));
		// ... so a newer client that read before those older replacements is refused.
		send(user, put(VAULT + "/crypto"), cryptoBody(16, 32768, 80, "\"expectedCryptoRevision\":1"))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.currentCryptoRevision").value(4));
		send(user, get(VAULT + "/export")).andExpect(status().isOk()).andExpect(jsonPath("$.vault.cryptoRevision").value(4));
	}

	@Test
	void kdfAndCiphertextBoundsMatchWhatClientsCanOpen() throws Exception {
		UUID user = user();
		UUID vault = UUID.randomUUID();
		for (int salt : new int[] { 15, 17, 32, 64 }) {
			send(user, post(VAULT), vaultBody(vault, salt, 8192, 0)).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.errors[0].field").value("kdfSalt"));
		}
		for (int memory : new int[] { 8191, 262145, 1048576 }) {
			send(user, post(VAULT), vaultBody(vault, 16, memory, 0)).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.errors[0].field").value("kdfParameters"));
		}
		send(user, post(VAULT), vaultBody(vault, 16, 262144, 0)).andExpect(status().isCreated());
		send(user, put(VAULT + "/crypto"), cryptoBody(32, 8192, 10, "")).andExpect(status().isBadRequest());
		send(user, put(VAULT + "/crypto"), cryptoBody(16, 262145, 10, "")).andExpect(status().isBadRequest());
		send(user, put(VAULT + "/crypto"), cryptoBody(16, 262144, 10, "")).andExpect(status().isOk());

		UUID device = registerDevice(user);
		UUID entry = UUID.randomUUID();
		send(user, post(VAULT + "/entries/batch"), batchBody(device, entry, 0, b64(65537, 1))).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[0].field").value("ciphertext"));
		upload(user, device, entry, 0, b64(65536, 1));
		// The response validator holds the largest accepted entry against the contract's maxLength.
		send(user, get(VAULT + "/entries/" + entry + "?deviceId=" + device)).andExpect(status().isOk())
			.andExpect(jsonPath("$.ciphertext").value(b64(65536, 1)));
	}

	@Nested
	@TestPropertySource(properties = "qal.password-manager.enabled=false")
	class SwitchedOff {

		@Autowired MockMvc off;
		@Autowired JdbcTemplate database;
		@Autowired AccessTokenService issuer;

		@Test
		void everyUserOperationAnswers503PasswordManagerDisabledAndNever404() throws Exception {
			UUID user = database.queryForObject("INSERT INTO users (account_type, account_status, time_zone) "
					+ "VALUES ('REGISTERED', 'ACTIVE', 'Africa/Addis_Ababa') RETURNING id", UUID.class);
			String bearer = "Bearer " + issuer.issue(user, UUID.randomUUID(), null, "REGISTERED").value();
			UUID device = UUID.randomUUID();
			UUID entry = UUID.randomUUID();
			String json = MediaType.APPLICATION_JSON_VALUE;
			List<MockHttpServletRequestBuilder> requests = List.of(
				post(VAULT).contentType(json).content(vaultBody(UUID.randomUUID())),
				get(VAULT),
				delete(VAULT),
				put(VAULT + "/crypto").contentType(json).content(cryptoBody(16, 8192, 0, "")),
				get(VAULT + "/export"),
				post(VAULT + "/devices").contentType(json).content(deviceBody(device)),
				get(VAULT + "/devices"),
				post(VAULT + "/devices/" + device + "/revoke"),
				get(VAULT + "/entries/" + entry + "?deviceId=" + device),
				put(VAULT + "/entries/" + entry).contentType(json).content(entryBody(device, 0, b64(40, 7))),
				delete(VAULT + "/entries/" + entry + "?deviceId=" + device + "&baseRevision=0"),
				post(VAULT + "/entries/batch").contentType(json).content(batchBody(device, entry, 0, b64(40, 8))),
				get(VAULT + "/changes?deviceId=" + device),
				get(CATALOG),
				get(CATALOG + "/categories"),
				get(CATALOG + "/version"),
				get(CATALOG + "/changes"),
				get(CATALOG + "/recently-updated"),
				get(CATALOG + "/" + UUID.randomUUID()));
			for (MockHttpServletRequestBuilder request : requests) {
				off.perform(request.header("Authorization", bearer)).andExpect(status().isServiceUnavailable())
					.andExpect(jsonPath("$.code").value("PASSWORD_MANAGER_DISABLED"));
			}
			assertThat(database.queryForObject("SELECT count(*) FROM password_vaults WHERE user_id = ?", Integer.class, user))
				.isZero();
		}
	}
}
