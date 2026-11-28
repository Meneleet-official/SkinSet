package dev.skinset.refresh;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Objects;

/**
 * What a "textures" property shows: the skin picture, its model and the cape. The property's value is base64 JSON that
 * also carries a timestamp Mojang sets anew for every answer, so two values that hold the same skin are rarely equal as
 * text: compare {@link #sameLook} instead.
 *
 * @param profileId the profile the value was made for (32 hex digits, no dashes), or null when it does not say
 * @param skinUrl   the skin picture, or null for none (the default skin)
 * @param slim      the skin uses the slim (Alex) model
 * @param capeUrl   the cape picture, or null for none
 * @param signed    the value was verified as signed by Mojang (set by the caller, never by {@link #decode}); a signed look is never
 *                  "the same" as an unsigned one, so a signed apply is not skipped because the unsigned look is equal
 * @param timestamp the value's own "timestamp" (milliseconds, set by Mojang when it made the answer), 0 when missing; used to refuse old replays
 */
public record Textures(String profileId, String skinUrl, boolean slim, String capeUrl, boolean signed, long timestamp) {
	public Textures(String profileId, String skinUrl, boolean slim, String capeUrl) {
		this(profileId, skinUrl, slim, capeUrl, false, 0L);
	}

	public Textures(String profileId, String skinUrl, boolean slim, String capeUrl, boolean signed) {
		this(profileId, skinUrl, slim, capeUrl, signed, 0L);
	}

	public Textures asSigned() {
		return new Textures(profileId, skinUrl, slim, capeUrl, true, timestamp);
	}

	/** No skin and no cape: what a profile without a textures property shows. */
	public static final Textures NONE = new Textures(null, null, false, null);

	/** The textures in a property value, or null when it is not a textures payload at all. */
	public static Textures decode(String value) {
		if (value == null || value.isEmpty()) {
			return null;
		}
		try {
			JsonElement root = JsonParser.parseString(new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8));
			if (!root.isJsonObject()) {
				return null;
			}
			JsonObject payload = root.getAsJsonObject();
			String profileId = payload.has("profileId") ? payload.get("profileId").getAsString() : null;
			JsonObject textures = payload.has("textures") && payload.get("textures").isJsonObject()
					? payload.getAsJsonObject("textures") : new JsonObject();
			String skinUrl = null;
			boolean slim = false;
			if (textures.has("SKIN") && textures.get("SKIN").isJsonObject()) {
				JsonObject skin = textures.getAsJsonObject("SKIN");
				skinUrl = url(skin);
				if (skin.has("metadata") && skin.get("metadata").isJsonObject()) {
					JsonObject metadata = skin.getAsJsonObject("metadata");
					slim = metadata.has("model") && "slim".equals(metadata.get("model").getAsString());
				}
			}
			String capeUrl = textures.has("CAPE") && textures.get("CAPE").isJsonObject() ? url(textures.getAsJsonObject("CAPE")) : null;
			long timestamp = 0L;
			if (payload.has("timestamp") && payload.get("timestamp").isJsonPrimitive()) {
				try {
					timestamp = payload.get("timestamp").getAsLong();
				} catch (RuntimeException e) {
					timestamp = 0L; // not a number: counts as missing
				}
			}
			return new Textures(profileId, skinUrl, slim, capeUrl, false, timestamp);
		} catch (RuntimeException e) {
			// not base64, not JSON or not shaped like a textures payload
			return null;
		}
	}

	private static String url(JsonObject texture) {
		return texture.has("url") ? texture.get("url").getAsString() : null;
	}

	/** Shows the same skin, model and cape; a signed look differs from an unsigned one (the timestamp and the http/https of the links do not matter). */
	public boolean sameLook(Textures other) {
		return other != null && (!signed || other.signed) && slim == other.slim && Objects.equals(plain(skinUrl), plain(other.skinUrl))
				&& Objects.equals(plain(capeUrl), plain(other.capeUrl));
	}

	/** Made for this player: the payload names no profile, or this one. False when there is no id to compare with. */
	public boolean isFor(java.util.UUID id) {
		return id != null && (profileId == null || profileId.equalsIgnoreCase(id.toString().replace("-", "")));
	}

	private static String plain(String url) {
		if (url == null) {
			return null;
		}
		int scheme = url.indexOf("://");
		return scheme < 0 ? url : url.substring(scheme + 3);
	}
}
