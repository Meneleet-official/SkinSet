package dev.skinset.core;

import dev.skinset.refresh.Textures;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Reading the account profile Mojang answers a change with, and telling when a signed profile shows that look. */
class ExpectedLookTest {
	private static final String URL = "http://textures.minecraft.net/texture/";

	private static String skin(String state, String hash, String variant) {
		return "{\"state\":\"" + state + "\",\"url\":\"" + URL + hash + "\",\"variant\":\"" + variant + "\"}";
	}

	private static String cape(String state, String hash) {
		return "{\"state\":\"" + state + "\",\"url\":\"" + URL + hash + "\"}";
	}

	private static String profile(String skins, String capes) {
		return "{\"id\":\"x\",\"name\":\"n\",\"skins\":[" + skins + "],\"capes\":[" + capes + "]}";
	}

	private static Textures textures(String skin, boolean slim, String cape) {
		return new Textures(null, URL + skin, slim, cape == null ? null : URL + cape);
	}

	@Test
	void readsTheActiveSkinModelAndCape() {
		String json = profile(skin("INACTIVE", "0a", "CLASSIC") + "," + skin("ACTIVE", "ab12", "SLIM"),
				cape("INACTIVE", "c1") + "," + cape("ACTIVE", "c2"));
		assertEquals(new ExpectedLook("ab12", true, false, "c2"), ExpectedLook.parse(json));
		assertEquals(new ExpectedLook("ab12", false, false, null),
				ExpectedLook.parse(profile(skin("ACTIVE", "ab12", "CLASSIC"), cape("INACTIVE", "c1"))));
		assertEquals(new ExpectedLook("ab12", false, false, null),
				ExpectedLook.parse("{\"skins\":[" + skin("ACTIVE", "ab12", "CLASSIC") + "]}"));
	}

	@Test
	void anythingElseGivesNull() {
		for (String bad : new String[] {null, "", "null", "[]", "text", "{}", "{\"skins\":5}", profile("", ""),
				profile(skin("INACTIVE", "ab", "SLIM"), ""), profile(skin("ACTIVE", "ab", "WIDE"), ""),
				profile(skin("ACTIVE", "not-a-hash", "SLIM"), ""), profile(skin("ACTIVE", "ab", "SLIM"), "{\"state\":\"ACTIVE\"}"),
				"{\"skins\":[{\"state\":\"ACTIVE\",\"variant\":\"SLIM\"}]}", "[".repeat(50_000)}) {
			assertNull(ExpectedLook.parse(bad), String.valueOf(bad).substring(0, Math.min(80, String.valueOf(bad).length())));
		}
	}

	@Test
	void aBodyIsReadUpToACapAndNeverThrows() {
		String json = profile(skin("ACTIVE", "ab", "SLIM"), "");
		assertEquals("ab", ExpectedLook.read(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8))).skinHash());
		String tooLong = json + " ".repeat(ExpectedLook.MAX_BYTES);
		assertNull(ExpectedLook.read(new ByteArrayInputStream(tooLong.getBytes(StandardCharsets.UTF_8))));
		assertNull(ExpectedLook.read(new InputStream() {
			@Override
			public int read() throws IOException {
				throw new IOException("broken");
			}
		}));
	}

	@Test
	void matchesSkinAndModelAndTheCapeOnlyWhenItWasChanged() {
		ExpectedLook skinOnly = new ExpectedLook("ab", true, false, "c1");
		assertTrue(skinOnly.matches(textures("ab", true, "c1")));
		assertTrue(skinOnly.matches(textures("AB", true, "other")));
		assertTrue(skinOnly.matches(textures("ab", true, null)));
		assertFalse(skinOnly.matches(textures("cd", true, "c1")));
		assertFalse(skinOnly.matches(textures("ab", false, "c1")));
		assertFalse(skinOnly.matches(new Textures(null, null, true, null)));
		assertFalse(skinOnly.matches(null));
		ExpectedLook withCape = new ExpectedLook("ab", true, true, "c1");
		assertTrue(withCape.matches(textures("ab", true, "c1")));
		assertFalse(withCape.matches(textures("ab", true, "c2")));
		assertFalse(withCape.matches(textures("ab", true, null)));
		ExpectedLook noCape = new ExpectedLook("ab", true, true, null);
		assertTrue(noCape.matches(textures("ab", true, null)));
		assertFalse(noCape.matches(textures("ab", true, "c1")));
	}

	@Test
	void whatOneApplyExpects() {
		ExpectedLook upload = new ExpectedLook("ab", true, false, "old");
		ExpectedLook cape = new ExpectedLook("ee", false, false, "c9");
		assertEquals(upload, ExpectedLook.after(upload, false, false, null));
		assertNull(ExpectedLook.after(null, false, false, null));
		// A cape was set: the skin from the upload, the cape from the later answer.
		assertEquals(new ExpectedLook("ab", true, true, "c9"), ExpectedLook.after(upload, true, false, cape));
		// A retry that only had the cape left.
		assertEquals(new ExpectedLook("ee", false, true, "c9"), ExpectedLook.after(null, true, false, cape));
		// Set, but which cape is not known.
		assertNull(ExpectedLook.after(upload, true, false, null));
		assertNull(ExpectedLook.after(upload, true, false, new ExpectedLook("ab", true, false, null)));
		// A removal expects no cape whatever the answer says.
		assertEquals(new ExpectedLook("ab", true, true, null), ExpectedLook.after(upload, true, true, null));
		assertEquals(new ExpectedLook("ee", false, true, null), ExpectedLook.after(null, true, true, cape));
		assertNull(ExpectedLook.after(null, true, true, null));
	}
}
