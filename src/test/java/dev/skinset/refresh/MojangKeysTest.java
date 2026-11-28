package dev.skinset.refresh;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MojangKeysTest {
	private static KeyPair pair() throws Exception {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
		generator.initialize(2048);
		return generator.generateKeyPair();
	}

	private static String sign(KeyPair pair, String value) throws Exception {
		Signature signature = Signature.getInstance("SHA1withRSA");
		signature.initSign(pair.getPrivate());
		signature.update(value.getBytes(StandardCharsets.UTF_8));
		return Base64.getEncoder().encodeToString(signature.sign());
	}

	private static String json(KeyPair... pairs) {
		StringBuilder sb = new StringBuilder("{\"profilePropertyKeys\":[");
		for (int i = 0; i < pairs.length; i++) {
			sb.append(i > 0 ? "," : "").append("{\"publicKey\":\"")
					.append(Base64.getEncoder().encodeToString(pairs[i].getPublic().getEncoded())).append("\"}");
		}
		return sb.append("],\"playerCertificateKeys\":[]}").toString();
	}

	@Test
	void parsesAllProfilePropertyKeysAndSkipsGarbage() throws Exception {
		KeyPair a = pair();
		KeyPair b = pair();
		assertEquals(2, MojangKeys.parse(json(a, b)).size());
		assertEquals(a.getPublic(), MojangKeys.parse(json(a)).get(0));
		assertTrue(MojangKeys.parse("{\"profilePropertyKeys\":[{\"publicKey\":\"!!\"},{},5]}").isEmpty());
		assertTrue(MojangKeys.parse("not json").isEmpty());
		assertTrue(MojangKeys.parse("{\"playerCertificateKeys\":[]}").isEmpty());
		assertTrue(MojangKeys.parse(null).isEmpty());
	}

	@Test
	void acceptsSignatureFromAnyLoadedKeyOnly() throws Exception {
		KeyPair a = pair();
		KeyPair b = pair();
		KeyPair other = pair();
		MojangKeys keys = new MojangKeys(() -> json(a, b), List.of());
		assertTrue(keys.refreshNow());
		SignatureVerifier verifier = SignatureVerifier.over(keys);
		String value = Base64.getEncoder().encodeToString("{\"textures\":{}}".getBytes(StandardCharsets.UTF_8));
		assertTrue(verifier.check(value, sign(a, value)));
		assertTrue(verifier.check(value, sign(b, value)));
		assertFalse(verifier.check(value, sign(other, value)));
		assertFalse(verifier.check(value + "x", sign(a, value)));
		assertFalse(verifier.check(value, "garbage!"));
		assertFalse(verifier.check(value, ""));
		assertFalse(verifier.check(null, null));
	}

	@Test
	void failsClosedWhenNothingIsLoadedAndKeepsOldKeysOnFailure() throws Exception {
		KeyPair a = pair();
		String value = "abc";
		String[] answer = {null};
		MojangKeys keys = new MojangKeys(() -> {
			if (answer[0] == null) {
				throw new IllegalStateException("down");
			}
			return answer[0];
		}, List.of());
		SignatureVerifier verifier = SignatureVerifier.over(keys);
		assertFalse(keys.refreshNow());
		assertFalse(verifier.check(value, sign(a, value)));
		answer[0] = json(a);
		assertTrue(keys.refreshNow());
		assertTrue(verifier.check(value, sign(a, value)));
		answer[0] = "broken";
		assertFalse(keys.refreshNow());
		assertTrue(verifier.check(value, sign(a, value)));
	}

	@Test
	void extraBundledKeyIsAccepted() throws Exception {
		KeyPair extra = pair();
		MojangKeys keys = new MojangKeys(() -> null, List.of(extra.getPublic()));
		assertFalse(keys.refreshNow());
		assertTrue(SignatureVerifier.over(keys).check("v", sign(extra, "v")));
	}

	@Test
	void backoffScheduleIsPure() {
		assertEquals(6L * 60 * 60 * 1000, MojangKeys.delayMillis(true, 0));
		assertEquals(5_000L, MojangKeys.delayMillis(false, 1));
		assertEquals(30_000L, MojangKeys.delayMillis(false, 2));
		assertEquals(300_000L, MojangKeys.delayMillis(false, 3));
		assertEquals(300_000L, MojangKeys.delayMillis(false, 50));
		assertEquals(5_000L, MojangKeys.delayMillis(false, 0));
	}

	@Test
	void rsaKeysUnder2048BitsAreSkipped() throws Exception {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
		generator.initialize(1024);
		KeyPair weak = generator.generateKeyPair();
		KeyPair strong = pair();
		assertTrue(MojangKeys.parse(json(weak)).isEmpty());
		assertEquals(List.of(strong.getPublic()), MojangKeys.parse(json(weak, strong)));
	}

	@Test
	void aSuccessfulFetchReplacesTheKeysButOnlyWeakOnesKeepTheOld() throws Exception {
		KeyPair a = pair();
		KeyPair b = pair();
		KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
		generator.initialize(1024);
		KeyPair weak = generator.generateKeyPair();
		String[] answer = {json(a)};
		MojangKeys keys = new MojangKeys(() -> answer[0], List.of());
		assertTrue(keys.refreshNow());
		answer[0] = json(weak);
		assertFalse(keys.refreshNow());
		assertEquals(List.of(a.getPublic()), keys.snapshot());
		answer[0] = "{\"profilePropertyKeys\":[]}";
		assertFalse(keys.refreshNow());
		assertEquals(List.of(a.getPublic()), keys.snapshot());
		answer[0] = json(b);
		assertTrue(keys.refreshNow());
		assertEquals(List.of(b.getPublic()), keys.snapshot(), "the new list replaces the old one");
	}
}
