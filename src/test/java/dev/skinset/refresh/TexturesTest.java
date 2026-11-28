package dev.skinset.refresh;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TexturesTest {
	private static final String ID = "0f4a2b3c4d5e46f7a8b9c0d1e2f3a4b5";

	private static String value(long timestamp, String textures) {
		String json = "{\"timestamp\":" + timestamp + ",\"profileId\":\"" + ID + "\",\"profileName\":\"Steve\","
				+ "\"signatureRequired\":true,\"textures\":" + textures + "}";
		return Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
	}

	private static final String OLD = "{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/aaa\"}}";
	private static final String NEW = "{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/bbb\"}}";

	@Test
	void readsSkinModelAndCape() {
		Textures t = Textures.decode(value(1, "{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/aaa\","
				+ "\"metadata\":{\"model\":\"slim\"}},\"CAPE\":{\"url\":\"http://textures.minecraft.net/texture/ccc\"}}"));
		assertEquals(new Textures(ID, "http://textures.minecraft.net/texture/aaa", true,
				"http://textures.minecraft.net/texture/ccc", false, 1L), t);
	}

	@Test
	void theSameSkinAnsweredLaterIsNotNew() {
		// The value differs as text (Mojang puts a new timestamp in every answer) but shows the same skin.
		String atLogin = value(1_700_000_000_000L, OLD);
		String later = value(1_700_000_060_000L, OLD);
		assertFalse(atLogin.equals(later));
		assertTrue(Textures.decode(atLogin).sameLook(Textures.decode(later)));
		assertFalse(Textures.decode(atLogin).sameLook(Textures.decode(value(1_700_000_060_000L, NEW))));
	}

	@Test
	void modelAndCapeCount() {
		Textures wide = Textures.decode(value(1, OLD));
		Textures slim = Textures.decode(value(2, "{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/aaa\","
				+ "\"metadata\":{\"model\":\"slim\"}}}"));
		Textures caped = Textures.decode(value(3, "{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/aaa\"},"
				+ "\"CAPE\":{\"url\":\"http://textures.minecraft.net/texture/ccc\"}}"));
		assertFalse(wide.sameLook(slim));
		assertFalse(wide.sameLook(caped));
	}

	@Test
	void httpOrHttpsIsTheSamePicture() {
		Textures http = Textures.decode(value(1, OLD));
		Textures https = Textures.decode(value(2, "{\"SKIN\":{\"url\":\"https://textures.minecraft.net/texture/aaa\"}}"));
		assertTrue(http.sameLook(https));
	}

	@Test
	void noSkinIsTheDefaultSkin() {
		Textures none = Textures.decode(value(1, "{}"));
		assertTrue(none.sameLook(Textures.NONE));
		assertFalse(Textures.NONE.sameLook(Textures.decode(value(1, NEW))));
		assertFalse(Textures.NONE.sameLook(null));
	}

	@Test
	void knowsWhoItIsFor() {
		Textures t = Textures.decode(value(1, OLD));
		assertTrue(t.isFor(UUID.fromString("0f4a2b3c-4d5e-46f7-a8b9-c0d1e2f3a4b5")));
		assertFalse(t.isFor(UUID.fromString("11111111-2222-4333-8444-555555555555")));
		assertFalse(t.isFor(null));
		assertFalse(Textures.NONE.isFor(null));
	}

	@Test
	void readsTheTimestampAndTakesZeroWhenMissing() {
		assertEquals(1_700_000_000_000L, Textures.decode(value(1_700_000_000_000L, OLD)).timestamp());
		String noStamp = Base64.getEncoder().encodeToString(("{\"profileId\":\"" + ID + "\",\"textures\":{}}").getBytes(StandardCharsets.UTF_8));
		assertEquals(0L, Textures.decode(noStamp).timestamp());
		String badStamp = Base64.getEncoder().encodeToString("{\"timestamp\":\"x\",\"textures\":{}}".getBytes(StandardCharsets.UTF_8));
		assertEquals(0L, Textures.decode(badStamp).timestamp());
		assertEquals(5L, Textures.decode(value(5, OLD)).asSigned().timestamp());
	}

	@Test
	void anythingElseIsNotTextures() {
		assertNull(Textures.decode(null));
		assertNull(Textures.decode(""));
		assertNull(Textures.decode("not base64!"));
		assertNull(Textures.decode(Base64.getEncoder().encodeToString("[1,2]".getBytes(StandardCharsets.UTF_8))));
		assertNull(Textures.decode(Base64.getEncoder().encodeToString("nope".getBytes(StandardCharsets.UTF_8))));
	}
}
