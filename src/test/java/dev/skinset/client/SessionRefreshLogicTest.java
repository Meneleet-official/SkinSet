package dev.skinset.client;

import com.google.common.collect.ImmutableMultimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import com.mojang.authlib.services.ProfileResult;
import dev.skinset.protocol.Frames;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** When our signed profile is asked from Mojang at all: pure choice, no game needed. */
class SessionRefreshLogicTest {
	private static final UUID ID = UUID.fromString("11111111-2222-3333-4444-555555555555");

	private static ProfileResult joined(UUID id, String profileId, String signature) {
		String value = Base64.getEncoder().encodeToString(("{\"profileId\":\"" + profileId + "\",\"textures\":{}}")
				.getBytes(StandardCharsets.UTF_8));
		return new ProfileResult(new GameProfile(id, "someone", new PropertyMap(ImmutableMultimap.of("textures",
				new Property("textures", value, signature)))));
	}

	@Test
	void onlyOurOwnSignedTexturesAreTakenFromHasJoined() {
		String own = "11111111222233334444555555555555";
		assertEquals("sig", SessionRefresh.signedTextures(joined(ID, own, "sig"), ID).signature());
		assertNull(SessionRefresh.signedTextures(joined(ID, own, null), ID));
		assertNull(SessionRefresh.signedTextures(joined(ID, "0".repeat(32), "sig"), ID));
		assertNull(SessionRefresh.signedTextures(joined(new UUID(1, 2), own, "sig"), ID));
		assertNull(SessionRefresh.signedTextures(null, ID));
	}

	@Test
	void notInSingleplayerNorWithoutTheChannel() {
		Frames.Caps signs = new Frames.Caps(true, true, true);
		assertFalse(SessionRefresh.wanted(true, true, signs));
		assertFalse(SessionRefresh.wanted(false, false, signs));
		assertFalse(SessionRefresh.wanted(false, false, null));
	}

	@Test
	void onlyForAServerThatTakesSignedTexturesOrHasNotAnsweredYet() {
		assertTrue(SessionRefresh.wanted(false, true, new Frames.Caps(false, true, true)));
		assertTrue(SessionRefresh.wanted(false, true, null));
		assertFalse(SessionRefresh.wanted(false, true, new Frames.Caps(true, true, false)));
	}
}
