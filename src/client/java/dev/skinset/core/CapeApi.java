package dev.skinset.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** Capes owned by the signed-in account. The access token is used per request and never stored or logged. */
public final class CapeApi {
	public record Owned(String id, String alias, String url, boolean active) {
	}

	private static final String PROFILE = "https://api.minecraftservices.com/minecraft/profile";
	private static final String ACTIVE = PROFILE + "/capes/active";
	private static final int MAX_CAPE_BYTES = 256 * 1024;

	private CapeApi() {
	}

	/** Blocking. Call off the render thread. */
	public static List<Owned> list(String token) throws SkinException {
		HttpResponse<String> r = send(builder(PROFILE, token).GET().build(), HttpResponse.BodyHandlers.ofString());
		check(r);
		try {
			List<Owned> out = new ArrayList<>();
			JsonObject root = JsonParser.parseString(r.body()).getAsJsonObject();
			if (root.has("capes")) {
				for (JsonElement e : root.getAsJsonArray("capes")) {
					JsonObject c = e.getAsJsonObject();
					out.add(new Owned(c.get("id").getAsString(),
							c.has("alias") ? c.get("alias").getAsString() : c.get("id").getAsString(),
							c.get("url").getAsString(),
							"ACTIVE".equals(c.get("state").getAsString())));
				}
			}
			return out;
		} catch (RuntimeException e) {
			throw new SkinException("skinset.error.network", e);
		}
	}

	/**
	 * Blocking. Pass null to hide the cape.
	 *
	 * @return the look the account has now, or null when Mojang's answer does not tell (the change still succeeded)
	 */
	public static ExpectedLook setActive(String token, String capeId) throws SkinException {
		HttpRequest req = capeId == null
				? builder(ACTIVE, token).DELETE().build()
				: builder(ACTIVE, token).header("Content-Type", "application/json")
						.PUT(HttpRequest.BodyPublishers.ofString("{\"capeId\":\"" + capeId.replaceAll("[^0-9a-fA-F-]", "") + "\"}", StandardCharsets.UTF_8))
						.build();
		HttpResponse<InputStream> response = send(req, HttpResponse.BodyHandlers.ofInputStream());
		if (response.statusCode() / 100 == 2) {
			return ExpectedLook.read(response.body());
		}
		try {
			response.body().close();
		} catch (IOException e) {
			Log.LOG.debug("Could not close an answer: {}", e.getClass().getSimpleName());
		}
		check(response);
		return null; // not reached: every other status has thrown
	}

	/** Blocking. Downloads a cape texture; only minecraft.net hosts are accepted. */
	public static byte[] download(String url) throws SkinException {
		try {
			// Mojang's profile lists texture URLs as http://textures.minecraft.net; the same host serves https.
			URI uri = URI.create(url.startsWith("http://") ? "https://" + url.substring(7) : url);
			if (!"https".equals(uri.getScheme()) || uri.getHost() == null || !uri.getHost().endsWith(".minecraft.net")) {
				throw new SkinException("skinset.error.bad_host");
			}
			HttpResponse<InputStream> r = Net.HTTP.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(15)).GET().build(),
					HttpResponse.BodyHandlers.ofInputStream());
			if (r.statusCode() != 200) {
				throw new SkinException("skinset.error.network");
			}
			try (InputStream in = r.body()) {
				byte[] data = in.readNBytes(MAX_CAPE_BYTES + 1);
				if (data.length > MAX_CAPE_BYTES) {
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

	private static HttpRequest.Builder builder(String url, String token) {
		return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).header("Authorization", "Bearer " + token);
	}

	private static <T> HttpResponse<T> send(HttpRequest req, HttpResponse.BodyHandler<T> handler) throws SkinException {
		try {
			return Net.HTTP.send(req, handler);
		} catch (IOException e) {
			throw new SkinException("skinset.error.network", e);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new SkinException("skinset.error.network", e);
		}
	}

	private static void check(HttpResponse<?> response) throws SkinException {
		int code = response.statusCode();
		if (code == 429) {
			throw SkinException.rateLimited(response.headers());
		}
		if (code == 401 || code == 403) {
			throw new SkinException("skinset.error.auth");
		}
		if (code / 100 != 2) {
			throw new SkinException("skinset.error.upload");
		}
	}
}
