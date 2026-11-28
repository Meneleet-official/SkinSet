package dev.skinset.velocity;

import dev.skinset.refresh.SessionProfile;
import dev.skinset.refresh.SignatureVerifier;
import dev.skinset.refresh.Textures;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.UUID;
import java.util.function.BiPredicate;

/**
 * Whether a player's signed textures are taken: Mojang's signature is valid, the payload names this connection's player
 * and its texture links point at Mojang's texture host. It mirrors the rules of {@code RefreshService} (host
 * {@code textures.minecraft.net} over http or https, no port, user info or query, path {@code /texture/<hex>}).
 * Does RSA and JSON work: never call it under a lock or on the connection's event thread.
 */
final class SignedAcceptance {
	private static final String HOST = "textures.minecraft.net";

	private SignedAcceptance() {
	}

	/** The check with Mojang's keys. */
	static boolean accept(UUID id, SessionProfile profile) {
		return accept(id, profile, SignatureVerifier::verify);
	}

	/** {@code verifier}: (value, signature) is signed by Mojang; tests use their own key. */
	static boolean accept(UUID id, SessionProfile profile, BiPredicate<String, String> verifier) {
		if (id == null || profile == null || profile.value() == null || profile.signature() == null
				|| !verifier.test(profile.value(), profile.signature())) {
			return false;
		}
		Textures textures = Textures.decode(profile.value());
		return textures != null && textures.profileId() != null && textures.isFor(id)
				&& textureUrl(textures.skinUrl()) && textureUrl(textures.capeUrl());
	}

	/** No link at all is fine (no skin, no cape); a link must be a Mojang texture link. */
	private static boolean textureUrl(String url) {
		if (url == null) {
			return true;
		}
		try {
			URI uri = new URI(url);
			String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
			String path = uri.getRawPath();
			return (scheme.equals("http") || scheme.equals("https")) && HOST.equalsIgnoreCase(uri.getHost())
					&& uri.getPort() == -1 && uri.getRawUserInfo() == null && uri.getRawQuery() == null
					&& uri.getRawFragment() == null && path != null && path.startsWith("/texture/")
					&& path.length() > "/texture/".length() && path.substring("/texture/".length()).matches("[0-9a-fA-F]+");
		} catch (URISyntaxException e) {
			return false;
		}
	}
}
