package dev.skinset.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.skinset.refresh.Textures;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The look the account has after a change, read from the account profile that api.minecraftservices.com answers with:
 * what our signed profile has to show before it is worth handing to a server.
 *
 * @param skinHash    the last part of the active skin's texture link
 * @param slim        that skin uses the slim model
 * @param capeChanged the apply changed the cape, so {@code capeHash} has to match too
 * @param capeHash    the last part of the active cape's texture link, or null for no cape
 */
public record ExpectedLook(String skinHash, boolean slim, boolean capeChanged, String capeHash) {
	static final int MAX_BYTES = 64 * 1024;
	private static final long READ_TIMEOUT_MS = 10_000;
	private static final Pattern TEXTURE = Pattern.compile("/texture/([0-9a-fA-F]{1,128})$");

	/** The active skin and cape of an account profile answer, or null when it cannot be told. */
	public static ExpectedLook parse(String json) {
		try {
			JsonObject root = JsonParser.parseString(json).getAsJsonObject();
			JsonObject skin = active(root, "skins");
			if (skin == null) {
				return null;
			}
			String hash = hash(skin);
			String variant = skin.get("variant").getAsString();
			boolean slim = "SLIM".equalsIgnoreCase(variant);
			if (hash == null || !slim && !"CLASSIC".equalsIgnoreCase(variant)) {
				return null;
			}
			String capeHash = null;
			if (root.has("capes")) {
				JsonObject cape = active(root, "capes");
				if (cape != null && (capeHash = hash(cape)) == null) {
					return null; // there is a cape but not which one: "no cape" would be wrong
				}
			}
			return new ExpectedLook(hash, slim, false, capeHash);
		} catch (RuntimeException | StackOverflowError e) {
			return null;
		}
	}

	private static JsonObject active(JsonObject root, String array) {
		for (JsonElement element : root.getAsJsonArray(array)) {
			JsonObject entry = element.getAsJsonObject();
			if ("ACTIVE".equals(entry.get("state").getAsString())) {
				return entry;
			}
		}
		return null;
	}

	private static String hash(JsonObject texture) {
		Matcher m = texture.has("url") ? TEXTURE.matcher(texture.get("url").getAsString()) : null;
		return m != null && m.find() ? m.group(1) : null;
	}

	/**
	 * Reads and closes the body of a successful answer. Never throws: a body that is too large, too slow, broken or not a
	 * profile gives null, so that a change Mojang accepted never turns into a failure.
	 */
	static ExpectedLook read(InputStream body) {
		try (body) {
			// The request timeout stops counting once the headers are in; closing the stream ends a read that hangs.
			byte[] data = CompletableFuture.supplyAsync(() -> {
				try {
					return body.readNBytes(MAX_BYTES + 1);
				} catch (IOException e) {
					throw new UncheckedIOException(e);
				}
			}, Net.IO).get(READ_TIMEOUT_MS, TimeUnit.MILLISECONDS);
			return data.length > MAX_BYTES ? null : parse(new String(data, StandardCharsets.UTF_8));
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return null;
		} catch (Exception e) {
			return null;
		}
	}

	/**
	 * What to wait for after one apply, from the answers to its writes; null when it cannot be told.
	 *
	 * @param upload      the answer to the skin upload, or null (not parsed, or nothing was uploaded this time)
	 * @param capeChanged the apply also set or removed the cape
	 * @param removed     it removed the cape
	 * @param cape        the answer to the cape change, or null
	 */
	public static ExpectedLook after(ExpectedLook upload, boolean capeChanged, boolean removed, ExpectedLook cape) {
		if (!capeChanged) {
			return upload;
		}
		ExpectedLook skin = upload != null ? upload : cape;
		if (skin == null || !removed && (cape == null || cape.capeHash == null)) {
			return null;
		}
		return new ExpectedLook(skin.skinHash, skin.slim, true, removed ? null : cape.capeHash);
	}

	/** Do these textures show the expected skin and model, and the expected cape if the apply changed it? */
	public boolean matches(Textures textures) {
		return textures != null && skinHash.equalsIgnoreCase(lastPart(textures.skinUrl())) && slim == textures.slim()
				&& (!capeChanged || Objects.equals(lower(capeHash), lower(lastPart(textures.capeUrl()))));
	}

	private static String lastPart(String url) {
		return url == null ? null : url.substring(url.lastIndexOf('/') + 1);
	}

	private static String lower(String hash) {
		return hash == null ? null : hash.toLowerCase(java.util.Locale.ROOT);
	}
}
