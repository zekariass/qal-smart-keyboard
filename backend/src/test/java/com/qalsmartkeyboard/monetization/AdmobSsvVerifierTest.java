package com.qalsmartkeyboard.monetization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.qalsmartkeyboard.platform.ApiException;

import tools.jackson.databind.json.JsonMapper;

/** Cryptographic boundary of AdMob SSV: exact signed query bytes, the trailing key id, and tamper rejection. */
class AdmobSsvVerifierTest {

	@Test
	void aCorrectlySignedCallbackVerifiesAndExposesTheTrailingKeyId() throws Exception {
		java.security.KeyPair pair = keyPair();
		AdmobSsvVerifier verifier = verifier(pair);
		String signed = "ad_network=5450213213286189855&ad_unit=1234567890&custom_data=opaque-token"
				+ "&reward_amount=1&reward_item=credits&timestamp=1507770365237823&transaction_id=abc123";
		String query = signed + "&signature=" + signature(pair, signed) + "&key_id=3901585526";

		Map<String, String> verified = verifier.verify(query);

		assertThat(verified).containsEntry("transaction_id", "abc123").containsEntry("custom_data", "opaque-token")
				.containsEntry("key_id", "3901585526");
	}

	@Test
	void changingTheSignedContentOrTheSignatureIsRejected() throws Exception {
		java.security.KeyPair pair = keyPair();
		AdmobSsvVerifier verifier = verifier(pair);
		String signed = "ad_unit=1234567890&custom_data=opaque-token&reward_amount=1&reward_item=credits"
				+ "&transaction_id=abc123";
		String goodSignature = signature(pair, signed);

		assertThatThrownBy(() -> verifier.verify(signed.replace("reward_amount=1", "reward_amount=7")
				+ "&signature=" + goodSignature + "&key_id=3901585526")).isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> verifier.verify(signed + "&signature=AAAA&key_id=3901585526"))
				.isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> verifier.verify(signed + "&key_id=3901585526")).isInstanceOf(ApiException.class);
	}

	@Test
	void anUnknownKeyIdForcesARefetchAtMostOncePerInterval() throws Exception {
		// A2-09: Google signs with a key published after the last fetch; the 12 h cache must not refuse it
		java.security.KeyPair old = keyPair();
		java.security.KeyPair rotated = keyPair();
		java.util.concurrent.atomic.AtomicReference<Instant> now = new java.util.concurrent.atomic.AtomicReference<>(
				Instant.parse("2030-01-01T00:00:00Z"));
		Clock clock = new Clock() {
			@Override
			public java.time.ZoneId getZone() {
				return ZoneOffset.UTC;
			}

			@Override
			public Clock withZone(java.time.ZoneId zone) {
				return this;
			}

			@Override
			public Instant instant() {
				return now.get();
			}
		};
		java.util.concurrent.atomic.AtomicInteger fetches = new java.util.concurrent.atomic.AtomicInteger();
		java.util.concurrent.atomic.AtomicReference<String> published = new java.util.concurrent.atomic.AtomicReference<>(
				keysJson(Map.of(1L, old)));
		AdmobSsvVerifier verifier = new AdmobSsvVerifier(JsonMapper.builder().build(), clock, () -> {
			fetches.incrementAndGet();
			return published.get();
		});
		String signed = "ad_unit=1234567890&custom_data=t&reward_amount=1&reward_item=credits&transaction_id=x1";
		assertThat(verifier.verify(signed + "&signature=" + signature(old, signed) + "&key_id=1"))
				.containsEntry("transaction_id", "x1");
		assertThat(fetches).hasValue(1);

		// key 2 is not published yet: one forced fetch, then refused without another fetch inside the interval
		String rotatedQuery = signed + "&signature=" + signature(rotated, signed) + "&key_id=2";
		now.set(now.get().plusSeconds(120));
		assertThatThrownBy(() -> verifier.verify(rotatedQuery)).isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> verifier.verify(rotatedQuery)).isInstanceOf(ApiException.class);
		assertThat(fetches).hasValue(2);

		// Google publishes key 2; after the interval the next callback refetches and verifies, well inside the 12 h
		published.set(keysJson(Map.of(1L, old, 2L, rotated)));
		now.set(now.get().plus(AdmobSsvVerifier.FORCED_REFRESH_INTERVAL));
		assertThat(verifier.verify(rotatedQuery)).containsEntry("key_id", "2");
		assertThat(fetches).hasValue(3);
		// a known key is served from the cache
		verifier.verify(signed + "&signature=" + signature(old, signed) + "&key_id=1");
		assertThat(fetches).hasValue(3);
	}

	private static String keysJson(Map<Long, java.security.KeyPair> keys) {
		StringBuilder out = new StringBuilder("{\"keys\":[");
		keys.forEach((id, pair) -> out.append(out.charAt(out.length() - 1) == '[' ? "" : ",")
				.append("{\"keyId\":").append(id).append(",\"base64\":\"")
				.append(Base64.getEncoder().encodeToString(pair.getPublic().getEncoded())).append("\"}"));
		return out.append("]}").toString();
	}

	private static AdmobSsvVerifier verifier(java.security.KeyPair pair) {
		ObjectProvider<Clock> clockProvider = new ObjectProvider<>() {
			@Override
			public Clock getObject(Object... args) {
				return clock();
			}

			@Override
			public Clock getIfAvailable() {
				return clock();
			}

			@Override
			public Clock getIfUnique() {
				return clock();
			}

			@Override
			public Clock getObject() {
				return clock();
			}
		};
		AdmobSsvVerifier verifier = new AdmobSsvVerifier(JsonMapper.builder().build(), clockProvider);
		verifier.installKeyForTest(3901585526L, pair.getPublic());
		return verifier;
	}

	private static Clock clock() {
		return Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC);
	}

	private static java.security.KeyPair keyPair() throws Exception {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
		generator.initialize(new ECGenParameterSpec("secp256r1"));
		return generator.generateKeyPair();
	}

	private static String signature(java.security.KeyPair pair, String signed) throws Exception {
		Signature signer = Signature.getInstance("SHA256withECDSA");
		signer.initSign(pair.getPrivate());
		signer.update(signed.getBytes(StandardCharsets.UTF_8));
		return Base64.getUrlEncoder().withoutPadding().encodeToString(signer.sign());
	}
}
