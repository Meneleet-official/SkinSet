package dev.skinset.refresh;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.security.Signature;
import java.util.Base64;
import java.util.List;
import java.util.function.Supplier;

/**
 * Checks that a "textures" property value was signed by Mojang: {@code SHA1withRSA} over the base64 text of the value (as
 * Mojang's session server signs it), against any of the keys {@link MojangKeys} has loaded. With no key loaded nothing verifies.
 */
public final class SignatureVerifier {
	private static final class Holder {
		static final SignatureVerifier MOJANG = new SignatureVerifier(() -> MojangKeys.shared().keys());
	}

	private final Supplier<List<PublicKey>> keys;

	/** For tests with their own key pair; production code uses {@link #verify(String, String)}. */
	public SignatureVerifier(PublicKey key) {
		this.keys = key == null ? List::of : () -> List.of(key);
	}

	private SignatureVerifier(Supplier<List<PublicKey>> keys) {
		this.keys = keys;
	}

	/** A verifier over the keys of the given provider (tests). */
	static SignatureVerifier over(MojangKeys provider) {
		return new SignatureVerifier(provider::snapshot);
	}

	/** Starts fetching Mojang's keys in the background; call at startup so the first verify has them. Never blocks. */
	public static void warmUp() {
		MojangKeys.warmUp();
	}

	/** True only when {@code signatureBase64} is Mojang's signature of {@code valueBase64}. Never throws. */
	public static boolean verify(String valueBase64, String signatureBase64) {
		return Holder.MOJANG.check(valueBase64, signatureBase64);
	}

	/** True when the signature is valid for the value under any of this verifier's keys. Never throws. */
	public boolean check(String valueBase64, String signatureBase64) {
		if (valueBase64 == null || signatureBase64 == null) {
			return false;
		}
		try {
			byte[] sig = Base64.getDecoder().decode(signatureBase64);
			byte[] data = valueBase64.getBytes(StandardCharsets.UTF_8);
			for (PublicKey key : keys.get()) {
				try {
					Signature signature = Signature.getInstance("SHA1withRSA");
					signature.initVerify(key);
					signature.update(data);
					if (signature.verify(sig)) {
						return true;
					}
				} catch (GeneralSecurityException e) {
					// try the next key
				}
			}
		} catch (RuntimeException e) {
			return false;
		}
		return false;
	}
}
