package com.qalsmartkeyboard.passwordmanager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import com.qalsmartkeyboard.identity.token.AccessTokenService;
import com.qalsmartkeyboard.testsupport.contract.ContractValidated;

/**
 * End-to-end vault and catalogue tests on PostgreSQL: zero-knowledge shapes, user isolation, device revocation,
 * compare-and-set revisions, tombstones, incremental sync, catalogue administration and dynamic version changes.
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

	static String vaultBody(UUID vaultId) {
		return "{\"vaultId\":\"" + vaultId + "\",\"kdfAlgorithm\":\"ARGON2ID\",\"kdfVersion\":1,"
			+ "\"kdfSalt\":\"" + b64(16, 1) + "\",\"kdfParameters\":{\"memoryKiB\":8192,\"iterations\":2,\"parallelism\":1},"
			+ "\"wrappedDekNonce\":\"" + b64(12, 2) + "\",\"wrappedDekCiphertext\":\"" + b64(48, 3) + "\","
			+ "\"recoveryWrappedDekNonce\":\"" + b64(12, 4) + "\",\"recoveryWrappedDekCiphertext\":\"" + b64(48, 5) + "\",\"cryptoVersion\":1}";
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
		mvc.perform(put(VAULT + "/entries/" + entry + "?deviceId=" + device).header("Authorization", bearer(user))
			.contentType(MediaType.APPLICATION_JSON).content(entryBody(device, 0, ciphertext)))
			.andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1))
			.andExpect(jsonPath("$.ciphertext").value(ciphertext));

		// A second account cannot read metadata, entries, devices or changes.
		mvc.perform(get(VAULT).header("Authorization", bearer(other))).andExpect(status().isNotFound());
		mvc.perform(get(VAULT + "/entries/" + entry + "?deviceId=" + device).header("Authorization", bearer(other)))
			.andExpect(status().isNotFound());

		// A stale compare-and-set revision conflicts; the retry with identical bytes is idempotent.
		mvc.perform(put(VAULT + "/entries/" + entry + "?deviceId=" + device).header("Authorization", bearer(user))
			.contentType(MediaType.APPLICATION_JSON).content(entryBody(device, 0, ciphertext)))
			.andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));
		mvc.perform(put(VAULT + "/entries/" + entry + "?deviceId=" + device).header("Authorization", bearer(user))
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
}
