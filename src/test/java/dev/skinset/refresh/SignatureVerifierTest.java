package dev.skinset.refresh;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SignatureVerifierTest {
	private static KeyPair keys() throws Exception {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
		generator.initialize(2048);
		return generator.generateKeyPair();
	}

	/** Signs the way Mojang's session server does: SHA1withRSA over the base64 text of the value. */
	private static String sign(KeyPair pair, String value) throws Exception {
		Signature signature = Signature.getInstance("SHA1withRSA");
		signature.initSign(pair.getPrivate());
		signature.update(value.getBytes(StandardCharsets.UTF_8));
		return Base64.getEncoder().encodeToString(signature.sign());
	}

	@Test
	void acceptsASignatureOfTheValueUnderTheKeyAndNothingElse() throws Exception {
		KeyPair pair = keys();
		SignatureVerifier verifier = new SignatureVerifier(pair.getPublic());
		String value = Base64.getEncoder().encodeToString("{\"textures\":{}}".getBytes(StandardCharsets.UTF_8));
		String signature = sign(pair, value);
		assertTrue(verifier.check(value, signature));
		assertFalse(verifier.check(value + "A", signature)); // another value
		assertFalse(verifier.check(value, sign(keys(), value))); // signed by someone else
		assertFalse(verifier.check(value, signature.substring(4))); // damaged
		assertFalse(verifier.check(value, "not base64!"));
		assertFalse(verifier.check(value, ""));
		assertFalse(verifier.check(null, signature));
		assertFalse(verifier.check(value, null));
		assertFalse(new SignatureVerifier(null).check(value, signature));
	}

	@Test
	void mojangsKeyDoesNotAcceptASignatureMadeWithAnotherKey() throws Exception {
		KeyPair pair = keys();
		String value = Base64.getEncoder().encodeToString("x".getBytes(StandardCharsets.UTF_8));
		assertFalse(SignatureVerifier.verify(value, sign(pair, value)));
		assertFalse(SignatureVerifier.verify(null, null));
		assertFalse(SignatureVerifier.verify("", ""));
	}
}
