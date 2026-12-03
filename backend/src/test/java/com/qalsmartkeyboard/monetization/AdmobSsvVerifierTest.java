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
