package dev.skinset.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.regex.Pattern;

/** Fetches skin PNGs from a file, an https link, or a Minecraft nickname/UUID. */
public final class SkinSources {
	/** A fetched skin and the arm model it asks for. */
	public record Fetched(String name, String model, byte[] png) {
	}

	private static final HttpClient HTTP = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(8))
			.followRedirects(HttpClient.Redirect.NEVER)
			.build();
	private static final Pattern NICK = Pattern.compile("[A-Za-z0-9_]{1,16}");
	private static final Pattern UUID_RE = Pattern.compile("[0-9a-fA-F]{8}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{12}");

	private SkinSources() {
	}

	/** Blocking. Call off the render thread. */
	public static Fetched fetch(String input) throws SkinException {
		String s = input.trim();
		if (s.isEmpty()) {
			throw new SkinException("skinset.error.empty");
		}
		if (s.regionMatches(true, 0, "https://", 0, 8)) {
			return new Fetched(hostLabel(s), null, download(s));
		}
		if (s.regionMatches(true, 0, "http://", 0, 7)) {
			throw new SkinException("skinset.error.https_only");
		}
		if (UUID_RE.matcher(s).matches()) {
			return fromUuid(s.replace("-", ""), null);
		}
		if (NICK.matcher(s).matches()) {
			return fromNick(s);
		}
		try {
			return fromFile(Path.of(s.replace("\"", "")));
		} catch (RuntimeException e) {
			throw new SkinException("skinset.error.file", e);
		}
	}

	public static Fetched fromFile(Path file) throws SkinException {
		try {
			if (Files.size(file) > SkinImages.MAX_BYTES) {
				throw new SkinException("skinset.error.too_large");
			}
			String n = file.getFileName().toString();
			String base = n.toLowerCase(Locale.ROOT).endsWith(".png") ? n.substring(0, n.length() - 4) : n;
			return new Fetched(base, null, Files.readAllBytes(file));
		} catch (IOException e) {
			throw new SkinException("skinset.error.file", e);
		}
	}

	/** Blocking. The UUID (with dashes) of a player name, from Mojang. */
	public static String uuidOf(String nick) throws SkinException {
		if (!NICK.matcher(nick).matches()) {
			throw new SkinException("skinset.error.no_player");
		}
		JsonObject o = getJson("https://api.mojang.com/users/profiles/minecraft/" + nick, "skinset.error.no_player");
		String id = o.get("id").getAsString();
		return id.length() == 32 ? id.replaceFirst("(\\w{8})(\\w{4})(\\w{4})(\\w{4})(\\w{12})", "$1-$2-$3-$4-$5") : id;
	}

	private static Fetched fromNick(String nick) throws SkinException {
		JsonObject o = getJson("https://api.mojang.com/users/profiles/minecraft/" + nick, "skinset.error.no_player");
		return fromUuid(o.get("id").getAsString(), o.get("name").getAsString());
	}

	private static Fetched fromUuid(String uuid, String knownName) throws SkinException {
		JsonObject profile = getJson("https://sessionserver.mojang.com/session/minecraft/profile/" + uuid, "skinset.error.no_player");
		try {
			String name = knownName != null ? knownName : profile.get("name").getAsString();
			for (JsonElement prop : profile.getAsJsonArray("properties")) {
				JsonObject p = prop.getAsJsonObject();
				if (!"textures".equals(p.get("name").getAsString())) {
					continue;
				}
				String json = new String(Base64.getDecoder().decode(p.get("value").getAsString()), StandardCharsets.UTF_8);
				JsonObject skin = JsonParser.parseString(json).getAsJsonObject()
						.getAsJsonObject("textures").getAsJsonObject("SKIN");
				String url = skin.get("url").getAsString();
				if (url.startsWith("http://")) {
					url = "https://" + url.substring(7); // textures.minecraft.net serves https too
				}
				if (!URI.create(url).getHost().endsWith(".minecraft.net")) {
					throw new SkinException("skinset.error.bad_host");
				}
				boolean slim = skin.has("metadata") && "slim".equals(skin.getAsJsonObject("metadata").get("model").getAsString());
				return new Fetched(name, slim ? "slim" : "wide", download(url));
			}
		} catch (SkinException e) {
			throw e;
		} catch (RuntimeException e) {
			throw new SkinException("skinset.error.no_skin", e);
		}
		throw new SkinException("skinset.error.no_skin");
	}

	private static JsonObject getJson(String url, String notFoundKey) throws SkinException {
		try {
			HttpResponse<String> r = HTTP.send(request(url), HttpResponse.BodyHandlers.ofString());
			if (r.statusCode() == 204 || r.statusCode() == 404) {
				throw new SkinException(notFoundKey);
			}
			if (r.statusCode() == 429) {
				throw new SkinException("skinset.error.rate_limited");
			}
			if (r.statusCode() != 200) {
				throw new SkinException("skinset.error.network");
			}
			return JsonParser.parseString(r.body()).getAsJsonObject();
		} catch (IOException | RuntimeException e) {
			throw new SkinException("skinset.error.network", e);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new SkinException("skinset.error.network", e);
		}
	}

	private static byte[] download(String url) throws SkinException {
		try {
			HttpResponse<InputStream> r = HTTP.send(request(url), HttpResponse.BodyHandlers.ofInputStream());
			if (r.statusCode() != 200) {
				throw new SkinException(r.statusCode() == 429 ? "skinset.error.rate_limited" : "skinset.error.network");
			}
			try (InputStream in = r.body()) {
				byte[] data = in.readNBytes(SkinImages.MAX_BYTES + 1);
				if (data.length > SkinImages.MAX_BYTES) {
					throw new SkinException("skinset.error.too_large");
				}
				return data;
			}
		} catch (IOException | RuntimeException e) {
			throw new SkinException("skinset.error.network", e);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new SkinException("skinset.error.network", e);
		}
	}

	private static HttpRequest request(String url) {
		return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).header("User-Agent", "SkinSet").GET().build();
	}

	private static String hostLabel(String url) {
		try {
			return URI.create(url).getHost();
		} catch (RuntimeException e) {
			return "skin";
		}
	}
}
