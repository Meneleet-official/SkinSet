package dev.skinset.refresh;

import org.junit.jupiter.api.Test;

import java.security.KeyPairGenerator;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MojangKeysWarningTest {
	@Test
	void warnsOnceAtTheThirdConsecutiveFailureAndAgainAfterASuccess() throws Exception {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
		generator.initialize(2048);
		String good = "{\"profilePropertyKeys\":[{\"publicKey\":\""
				+ Base64.getEncoder().encodeToString(generator.generateKeyPair().getPublic().getEncoded()) + "\"}]}";
		String[] answer = {null};
		List<String> warnings = new ArrayList<>();
		MojangKeys keys = new MojangKeys(() -> answer[0], List.of(), warnings::add);

		keys.refreshNow();
		keys.refreshNow();
		assertEquals(0, warnings.size());
		keys.refreshNow();
		assertEquals(1, warnings.size());
		assertTrue(warnings.get(0).contains("rejected"));
		for (int i = 0; i < 5; i++) {
			keys.refreshNow();
		}
		assertEquals(1, warnings.size());

		answer[0] = good;
		assertTrue(keys.refreshNow());
		answer[0] = null;
		keys.refreshNow();
		keys.refreshNow();
		assertEquals(1, warnings.size());
		keys.refreshNow();
		assertEquals(2, warnings.size());
		assertTrue(warnings.get(1).contains("stay in use"));
	}
}
