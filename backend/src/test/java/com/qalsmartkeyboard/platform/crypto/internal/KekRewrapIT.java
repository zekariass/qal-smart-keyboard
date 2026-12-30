package com.qalsmartkeyboard.platform.crypto.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import com.qalsmartkeyboard.platform.crypto.CryptoShreddedException;
import com.qalsmartkeyboard.platform.crypto.DataKeyRewrap;
import com.qalsmartkeyboard.platform.crypto.DataKeyRewrap.Outcome;
import com.qalsmartkeyboard.platform.crypto.DataKeyRewrap.RunResult;
import com.qalsmartkeyboard.platform.crypto.DataKeyRewrap.VersionCount;
import com.qalsmartkeyboard.platform.crypto.EncryptedValue;
import com.qalsmartkeyboard.platform.crypto.EncryptionContext;
import com.qalsmartkeyboard.platform.crypto.KeyManagementException;
import com.qalsmartkeyboard.platform.crypto.kms.CloudKeyManagementService;

/**
 * The KEK re-wrap job (ADR 0005 amendment 2026-12-30) against PostgreSQL 18 with every migration: the real
 * {@code CloudKeyManagementService} over a stand-in Cloud KMS with two key versions, the real JDBC store, transaction
 * manager and advisory lock. Test methods run without a surrounding transaction, so commits and races are real.
 */
@SpringBootTest
@Testcontainers
class KekRewrapIT {

	@Container
	@ServiceConnection
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
			DockerImageName.parse(System.getProperty("qal.test.postgres-image", "postgres:18")));

	private static final String KEY = "projects/zekey/locations/europe-west1/keyRings/zekey/cryptoKeys/user-dek";
	private static final String V1 = VersionedFakeCloudKms.versionName(KEY, 1);
	private static final String V2 = VersionedFakeCloudKms.versionName(KEY, 2);
	private static final String TEXT = "ሰላም ለዓለም — Selam";

	@Autowired
	JdbcTemplate jdbc;
	@Autowired
	JdbcClient jdbcClient;
	@Autowired
	DataSource dataSource;
	@Autowired
	PlatformTransactionManager transactionManager;

	private VersionedFakeCloudKms cloud;
	private CloudKeyManagementService kms;
	private KekRewrapJob job;

	@BeforeEach
	void setUp() {
		// each test starts from an empty key table, so the job sees only that test's rows
		jdbc.update("DELETE FROM user_destination_profiles");
		jdbc.update("DELETE FROM user_data_keys");
		cloud = new VersionedFakeCloudKms();
		kms = new CloudKeyManagementService(cloud, KEY);
		job = new KekRewrapJob(new JdbcUserDataKeyStore(jdbcClient), kms, transactionManager,
				new AdvisoryRunLock(dataSource), 2, Duration.ZERO, null);
	}

	@AfterEach
	void tearDown() {
		job.close();
	}

	/** An application instance with no DEK cache, so every decrypt unwraps through the KMS. */
	private EnvelopeEncryptionService encryption() {
		return new EnvelopeEncryptionService(new JdbcUserDataKeyStore(jdbcClient), kms,
				new DataKeyCache(0, Duration.ZERO, InstantSource.system()), transactionManager, new SecureRandom());
	}

	private UUID newUser() {
		return jdbc.queryForObject("INSERT INTO users (account_status) VALUES ('ACTIVE') RETURNING id", UUID.class);
	}

	/** Seals {@link #TEXT} into a real ciphertext column and returns the profile id. */
	private UUID storeLabel(EnvelopeEncryptionService encryption, UUID user) {
		UUID profileId = UUID.randomUUID();
		EncryptedValue sealed = encryption.encryptString(user, label(profileId), TEXT);
		jdbc.update("""
				INSERT INTO user_destination_profiles (id, user_id, label_ciphertext, key_version, destination_language_id)
				VALUES (?, ?, ?, ?, (SELECT id FROM supported_languages WHERE language_code = 'am'))""",
				profileId, user, sealed.ciphertext(), sealed.keyVersion());
		return profileId;
	}

	private static EncryptionContext label(UUID profileId) {
		return EncryptionContext.of("user_destination_profiles", "label_ciphertext", profileId);
	}

	private String readLabel(EnvelopeEncryptionService encryption, UUID user, UUID profileId) {
		byte[] ciphertext = jdbc.queryForObject("SELECT label_ciphertext FROM user_destination_profiles WHERE id = ?",
				byte[].class, profileId);
		return encryption.decryptString(user, label(profileId), ciphertext);
	}

	private List<Map<String, Object>> keyRows(UUID user) {
		return jdbc.queryForList("""
				SELECT key_version, key_status, wrapped_dek, kms_key_id, kms_key_version, updated_at, destroyed_at
				FROM user_data_keys WHERE user_id = ? ORDER BY key_version""", user);
	}

	@Test
	void dataSealedBeforeTheRewrapStillOpensAfterItWithTheOldVersionDisabled() {
		EnvelopeEncryptionService encryption = encryption();
		UUID alice = newUser();
		UUID aliceOld = storeLabel(encryption, alice);
		encryption.rotateKey(alice); // alice: version 1 ROTATED, version 2 ACTIVE
		UUID aliceNew = storeLabel(encryption, alice);
		UUID bob = newUser();
		UUID bobLabel = storeLabel(encryption, bob);
		UUID carol = newUser();
		UUID carolLabel = storeLabel(encryption, carol);
		assertThat(keyRows(alice)).extracting(r -> r.get("kms_key_version")).containsOnly(V1);
		byte[] aliceDekRowBefore = (byte[]) keyRows(alice).get(0).get("wrapped_dek");
		byte[] profileBefore = jdbc.queryForObject("SELECT label_ciphertext FROM user_destination_profiles WHERE id = ?",
				byte[].class, aliceOld);

		cloud.setPrimary(cloud.addVersion()); // Cloud KMS rotation: version 2 becomes primary
		assertThat(job.wrapping().versions()).containsExactly(new VersionCount(V1, 4, false));

		RunResult result = job.runNow(); // batch size 2: three batches

		assertThat(result).isEqualTo(new RunResult(Outcome.COMPLETED, V2, 4, 0, 0, 0L));
		for (UUID user : List.of(alice, bob, carol)) {
			assertThat(keyRows(user)).allSatisfy(row -> {
				assertThat(row.get("kms_key_version")).isEqualTo(V2);
				assertThat(row.get("kms_key_id")).isEqualTo(KEY);
			});
		}
		assertThat(keyRows(alice)).extracting(r -> r.get("key_status")).containsExactly("ROTATED", "ACTIVE");
		assertThat((byte[]) keyRows(alice).get(0).get("wrapped_dek")).isNotEqualTo(aliceDekRowBefore);
		// the data itself is never touched
		assertThat(jdbc.queryForObject("SELECT label_ciphertext FROM user_destination_profiles WHERE id = ?",
				byte[].class, aliceOld)).isEqualTo(profileBefore);

		cloud.disable(1);
		EnvelopeEncryptionService other = encryption();
		assertThat(readLabel(other, alice, aliceOld)).isEqualTo(TEXT);
		assertThat(readLabel(other, alice, aliceNew)).isEqualTo(TEXT);
		assertThat(readLabel(other, bob, bobLabel)).isEqualTo(TEXT);
		assertThat(readLabel(other, carol, carolLabel)).isEqualTo(TEXT);
		DataKeyRewrap.Wrapping wrapping = job.wrapping();
		assertThat(wrapping.versions()).containsExactly(new VersionCount(V2, 4, true));
		assertThat(wrapping.rowsOnOtherVersions()).isZero();
		assertThat(wrapping.running()).isFalse();
	}

	@Test
	void withoutTheRewrapDisablingTheOldVersionWouldLoseTheData() {
		// the control for the test above: the stand-in really refuses a disabled version
		EnvelopeEncryptionService encryption = encryption();
		UUID user = newUser();
		UUID profile = storeLabel(encryption, user);
		cloud.setPrimary(cloud.addVersion());
		cloud.disable(1);
		assertThatThrownBy(() -> readLabel(encryption(), user, profile)).isInstanceOf(KeyManagementException.class);
	}

	@Test
	void aDestroyedKeyIsUntouched() {
		EnvelopeEncryptionService encryption = encryption();
		UUID kept = newUser();
		storeLabel(encryption, kept);
		UUID shredded = newUser();
		storeLabel(encryption, shredded);
		encryption.cryptoShred(shredded);
		Map<String, Object> destroyedBefore = keyRows(shredded).get(0);
		cloud.setPrimary(cloud.addVersion());

		RunResult result = job.runNow();

		assertThat(result.rewrapped()).isEqualTo(1);
		assertThat(keyRows(shredded)).singleElement().satisfies(row -> {
			assertThat(row.get("key_status")).isEqualTo("DESTROYED");
			assertThat(row.get("wrapped_dek")).isNull();
			assertThat(row.get("kms_key_version")).isEqualTo(V1);
			assertThat(row.get("updated_at")).isEqualTo(destroyedBefore.get("updated_at"));
		});
		assertThat(job.wrapping().versions()).containsExactly(new VersionCount(V2, 1, true));
	}

	@Test
	void aConcurrentChangeMakesTheRowBeSkippedNotOverwritten() {
		EnvelopeEncryptionService encryption = encryption();
		UUID moved = newUser();
		storeLabel(encryption, moved);
		UUID changed = newUser();
		storeLabel(encryption, changed);
		UUID shredded = newUser();
		UUID shreddedLabel = storeLabel(encryption, shredded);
		cloud.setPrimary(cloud.addVersion());
		byte[] otherWrap = { 7, 7, 7, 7 };
		// between the job's read and its update: another writer swaps one row and an account deletion shreds another
		cloud.onDecrypt = context -> {
			String user = context.get("userId");
			if (changed.toString().equals(user)) {
				jdbc.update("UPDATE user_data_keys SET wrapped_dek = ?, kms_key_version = 'elsewhere' WHERE user_id = ?",
						otherWrap, changed);
			}
			else if (shredded.toString().equals(user) && !encryption.isShredded(shredded)) {
				encryption.cryptoShred(shredded);
			}
		};

		RunResult result = job.runNow();

		assertThat(result.rewrapped()).isEqualTo(1);
		assertThat(result.skipped()).isEqualTo(2);
		assertThat(result.failed()).isZero();
		assertThat(keyRows(moved).get(0).get("kms_key_version")).isEqualTo(V2);
		assertThat(keyRows(changed)).singleElement().satisfies(row -> {
			assertThat((byte[]) row.get("wrapped_dek")).isEqualTo(otherWrap);
			assertThat(row.get("kms_key_version")).isEqualTo("elsewhere");
		});
		assertThat(keyRows(shredded)).singleElement().satisfies(row -> {
			assertThat(row.get("key_status")).isEqualTo("DESTROYED");
			assertThat(row.get("wrapped_dek")).isNull();
		});
		cloud.onDecrypt = context -> {
		};
		assertThatThrownBy(() -> readLabel(encryption(), shredded, shreddedLabel))
				.isInstanceOf(CryptoShreddedException.class);
	}

	@Test
	void aSecondRunDoesNothing() {
		EnvelopeEncryptionService encryption = encryption();
		for (int i = 0; i < 3; i++) {
			storeLabel(encryption, newUser());
		}
		cloud.setPrimary(cloud.addVersion());
		assertThat(job.runNow().rewrapped()).isEqualTo(3);
		List<Map<String, Object>> after = jdbc.queryForList(
				"SELECT id, wrapped_dek, kms_key_version, updated_at FROM user_data_keys ORDER BY id");
		int decrypts = cloud.decrypts.get();

		assertThat(job.runNow()).isEqualTo(new RunResult(Outcome.COMPLETED, V2, 0, 0, 0, 0L));

		assertThat(cloud.decrypts.get()).isEqualTo(decrypts);
		List<Map<String, Object>> again = jdbc.queryForList(
				"SELECT id, wrapped_dek, kms_key_version, updated_at FROM user_data_keys ORDER BY id");
		assertThat(again).hasSize(3);
		for (int i = 0; i < again.size(); i++) {
			assertThat((byte[]) again.get(i).get("wrapped_dek")).isEqualTo((byte[]) after.get(i).get("wrapped_dek"));
			assertThat(again.get(i).get("updated_at")).isEqualTo(after.get(i).get("updated_at"));
		}
	}

	@Test
	void rowsWithoutARecordedVersionAreMovedToo() {
		EnvelopeEncryptionService encryption = encryption();
		UUID user = newUser();
		UUID profile = storeLabel(encryption, user);
		jdbc.update("UPDATE user_data_keys SET kms_key_version = NULL WHERE user_id = ?", user); // wrapped before V44
		assertThat(job.wrapping().versions()).containsExactly(new VersionCount(null, 1, false));

		assertThat(job.runNow().rewrapped()).isEqualTo(1);

		assertThat(keyRows(user).get(0).get("kms_key_version")).isEqualTo(V1);
		assertThat(readLabel(encryption(), user, profile)).isEqualTo(TEXT);
	}

	@Test
	void aRunHeldByAnotherInstanceDoesNothing() throws Exception {
		EnvelopeEncryptionService encryption = encryption();
		storeLabel(encryption, newUser());
		cloud.setPrimary(cloud.addVersion());
		try (Connection other = dataSource.getConnection()) {
			assertThat(advisory(other, "pg_try_advisory_lock")).isTrue();
			try {
				assertThat(job.runNow().outcome()).isEqualTo(Outcome.ALREADY_RUNNING);
				assertThat(job.start()).isEqualTo(DataKeyRewrap.StartOutcome.ALREADY_RUNNING);
				assertThat(job.wrapping().running()).isTrue();
				assertThat(jdbc.queryForObject("SELECT count(*) FROM user_data_keys WHERE kms_key_version = ?",
						Long.class, V2)).isZero();
			}
			finally {
				advisory(other, "pg_advisory_unlock");
			}
		}
		assertThat(job.wrapping().running()).isFalse();
		assertThat(job.runNow().rewrapped()).isEqualTo(1);
	}

	private static boolean advisory(Connection connection, String function) throws Exception {
		try (PreparedStatement statement = connection
				.prepareStatement("SELECT " + function + "(hashtextextended(?, 0))")) {
			statement.setString(1, AdvisoryRunLock.LOCK_NAME);
			try (ResultSet rs = statement.executeQuery()) {
				rs.next();
				return rs.getBoolean(1);
			}
		}
	}
}
