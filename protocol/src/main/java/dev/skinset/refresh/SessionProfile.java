package dev.skinset.refresh;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** A player's profile as Mojang's session server returns it: the signed "textures" property, which holds the skin. */
public record SessionProfile(String value, String signature) {

	/** The textures property of the answer, or null when it has none or is not a profile at all. */
	public static SessionProfile parse(String json) {
		try {
			JsonElement root = JsonParser.parseString(json);
			if (!root.isJsonObject()) {
				return null;
			}
			JsonArray properties = root.getAsJsonObject().getAsJsonArray("properties");
			if (properties == null) {
				return null;
			}
			for (JsonElement element : properties) {
				JsonObject property = element.getAsJsonObject();
				if (property.has("name") && "textures".equals(property.get("name").getAsString())
						&& property.has("value") && property.has("signature")) {
					return new SessionProfile(property.get("value").getAsString(), property.get("signature").getAsString());
				}
			}
		} catch (RuntimeException e) {
			// not a profile: handled as "no answer" by the caller
		}
		return null;
	}
}
