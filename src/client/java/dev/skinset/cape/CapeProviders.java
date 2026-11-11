package dev.skinset.cape;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.skinset.core.CapeImages;
import dev.skinset.core.Settings;
import dev.skinset.core.SkinException;
import dev.skinset.core.SkinImages;
import net.minecraft.client.Minecraft;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;

/**
 * Capes from third-party cape services, the way the Capes mod (CaelTheColher) reads them: OptiFine by player name,
 * LabyMod, MinecraftCapes and Cosmetica by UUID. Each lookup tells that service which player is being looked at, so
 * other players' capes from a service are shown only when that service is switched on in the settings.
 * Results are cached for the session; misses are remembered for ten minutes.
 */
public final class CapeProviders {
	public enum Provider {
		OPTIFINE("optifine", "OptiFine"),
		LABYMOD("labymod", "LabyMod"),
		COSMETICA("cosmetica", "Cosmetica"),
		MINECRAFTCAPES("mccapes", "MinecraftCapes");

		/** Prefix of cape references ("optifine:NAME", "labymod:UUID", ...). */
		public final String prefix;
		public final String label;

		Provider(String prefix, String label) {
			this.prefix = prefix;
			this.label = label;
		}

		/** OptiFine is keyed by player name, the others by UUID. */
		public boolean byName() {
			return this == OPTIFINE;
		}

		public static Provider ofRef(String ref) {
			if (ref == null) {
				return null;
			}
			for (Provider p : values()) {
				if (ref.startsWith(p.prefix + ":")) {
					return p;
				}
			}
			return null;
		}
	}

	private static final long MISS_TTL_MS = 10 * 60 * 1000;
	/** Enough for animated capes (frames stacked downwards) while an image can never take more than about 64 MB. */
	private static final long MAX_PIXELS = 16_000_000;
	/** LabyMod answers players without a cape with a placeholder image whose first pixels spell this UUID. */
	private static final String LABYMOD_PLACEHOLDER = "ff305f81-ff30-5f90-ff30-5f90ff305f90";
	private static final HttpClient HTTP = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(6))
			.followRedirects(HttpClient.Redirect.NORMAL)
			.build();
	private static final Semaphore SLOTS = new Semaphore(4);
	/** Busy servers show hundreds of players; the capes not seen for longest make room. Render thread only. */
	private static final int MAX_ENTRIES = 512;
	private static final Map<String, CapeProviders.Entry> CACHE = new LinkedHashMap<>(64, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<String, CapeProviders.Entry> eldest) {
			if (size() <= MAX_ENTRIES) {
				return false;
			}
			CapeTextures.release(eldest.getKey());
			return true;
		}
	};

	private static final class Entry {
		volatile CapeTextures.Tex tex;
		volatile long missedAt;
		volatile boolean loading;
	}

	private CapeProviders() {
	}

	/** Render thread. Left the server: its players' capes are not needed any more. */
	public static void clear() {
		CACHE.keySet().forEach(CapeTextures::release);
		CACHE.clear();
	}

	/** The key a provider looks the local player up by: name for OptiFine, UUID otherwise. */
	public static String ownKey(Provider p) {
		var user = Minecraft.getInstance().getUser();
		if (user == null) {
			return null;
		}
		return p.byName() ? user.getName() : user.getProfileId() == null ? null : user.getProfileId().toString();
	}

	private static boolean validKey(Provider p, String key) {
		if (key == null) {
			return false;
		}
		if (p.byName()) {
			return OptifineCapes.validNick(key);
		}
		try {
			UUID.fromString(key);
			return true;
		} catch (IllegalArgumentException e) {
			return false;
		}
	}

	/** The cape texture if already loaded; otherwise starts loading and returns null. Render thread. */
	public static CapeTextures.Tex get(Provider p, String key) {
		if (!Minecraft.getInstance().isSameThread() || !validKey(p, key)) {
			return null; // the skin lookup this serves can be called from any thread by other mods; the cache cannot
		}
		String texKey = p.prefix + "/" + key.toLowerCase(Locale.ROOT);
		Entry e = CACHE.computeIfAbsent(texKey, k -> new Entry());
		if (e.tex != null) {
			return e.tex;
		}
		if (e.loading || System.currentTimeMillis() - e.missedAt < MISS_TTL_MS) {
			return null;
		}
		e.loading = true;
		dev.skinset.core.Net.run(() -> {
			try {
				SLOTS.acquire();
				try {
					byte[] png = fetch(p, key);
					Minecraft.getInstance().execute(() -> {
						if (CACHE.get(texKey) != e) {
							return; // forgotten while it was on its way
						}
						try {
							e.tex = CapeTextures.register(texKey, png);
						} catch (IOException ex) {
							e.missedAt = System.currentTimeMillis();
						}
						e.loading = false;
					});
				} finally {
					SLOTS.release();
				}
			} catch (SkinException | InterruptedException | RuntimeException ex) {
				e.missedAt = System.currentTimeMillis();
				e.loading = false;
			}
		});
		return null;
	}

	/** Blocking. Downloads the cape, keeps the first frame of animated ones and pads it to a 2:1 canvas. */
	public static byte[] fetch(Provider p, String key) throws SkinException {
		if (!validKey(p, key)) {
			throw new SkinException("skinset.error.no_player");
		}
		byte[] image = switch (p) {
			case OPTIFINE -> image("http://s.optifine.net/capes/" + key + ".png");
			case LABYMOD -> {
				byte[] data = image("https://dl.labymod.net/capes/" + key);
				if (isLabyPlaceholder(data)) {
					throw new SkinException("skinset.error.no_cape");
				}
				yield data;
			}
			case MINECRAFTCAPES -> {
				JsonObject o = json("https://api.minecraftcapes.net/profile/" + key.replace("-", ""));
				yield imageOrData(string(o, "cape_url"));
			}
			case COSMETICA -> {
				JsonObject o = json("https://api.cosmetica.cc/users/" + key + "/cape");
				JsonElement cloak = o.get("cloak");
				if (cloak == null || !cloak.isJsonObject()) {
					throw new SkinException("skinset.error.no_cape");
				}
				yield imageOrData(string(cloak.getAsJsonObject(), "texture"));
			}
		};
		return CapeImages.padToCapeCanvas(firstFrame(image));
	}

	/** The third-party cape to draw on another player, or null to leave the skin alone. */
	public static CapeTextures.Tex forPlayer(UUID id, String name, boolean hasMojangCape) {
		Minecraft mc = Minecraft.getInstance();
		if (hasMojangCape || id == null || (mc.getUser() != null && id.equals(mc.getUser().getProfileId()))) {
			return null; // a Mojang cape wins; the local player's cape is decided by LocalAppearance
		}
		Settings s = Settings.get();
		for (Provider p : Provider.values()) {
			if (!enabledForOthers(s, p)) {
				continue;
			}
			CapeTextures.Tex t = get(p, p.byName() ? name : id.toString());
			if (t != null) {
				return t;
			}
		}
		return null;
	}

	public static boolean enabledForOthers(Settings s, Provider p) {
		return switch (p) {
			case OPTIFINE -> s.otherPlayersOptifineCapes;
			case LABYMOD -> s.otherPlayersLabyModCapes;
			case COSMETICA -> s.otherPlayersCosmeticaCapes;
			case MINECRAFTCAPES -> s.otherPlayersMinecraftCapes;
		};
	}

	public static void setEnabledForOthers(Settings s, Provider p, boolean on) {
		s.otherCapesAsked = true; // the player has made the choice themselves: the first-launch question must not undo it
		switch (p) {
			case OPTIFINE -> s.otherPlayersOptifineCapes = on;
			case LABYMOD -> s.otherPlayersLabyModCapes = on;
			case COSMETICA -> s.otherPlayersCosmeticaCapes = on;
			case MINECRAFTCAPES -> s.otherPlayersMinecraftCapes = on;
		}
	}

	private static String string(JsonObject o, String field) throws SkinException {
		JsonElement e = o.get(field);
		if (e == null || e.isJsonNull() || e.getAsString().isBlank()) {
			throw new SkinException("skinset.error.no_cape");
		}
		return e.getAsString();
	}

	/** Some services give the texture inline as a data URI or plain base64 instead of a link. */
	private static byte[] imageOrData(String value) throws SkinException {
		if (value.startsWith("data:")) {
			int comma = value.indexOf(',');
			return Base64.getDecoder().decode(value.substring(comma + 1));
		}
		if (!value.startsWith("http")) {
			try {
				return Base64.getDecoder().decode(value);
			} catch (IllegalArgumentException e) {
				throw new SkinException("skinset.error.no_cape", e);
			}
		}
		return image(value);
	}

	private static JsonObject json(String url) throws SkinException {
		byte[] body = get(url, 64 * 1024);
		try {
			return JsonParser.parseString(new String(body, StandardCharsets.UTF_8)).getAsJsonObject();
		} catch (RuntimeException e) {
			throw new SkinException("skinset.error.no_cape", e);
		}
	}

	private static byte[] image(String url) throws SkinException {
		return get(url, CapeImages.MAX_BYTES * 8);
	}

	private static byte[] get(String url, int limit) throws SkinException {
		try {
			HttpResponse<InputStream> r = HTTP.send(HttpRequest.newBuilder(URI.create(url))
							.timeout(Duration.ofSeconds(10)).header("User-Agent", "SkinSet").GET().build(),
					HttpResponse.BodyHandlers.ofInputStream());
			if (r.statusCode() == 404 || r.statusCode() == 204) {
				throw new SkinException("skinset.error.no_cape");
			}
			if (r.statusCode() / 100 != 2) {
				throw new SkinException(r.statusCode() == 429 ? "skinset.error.rate_limited" : "skinset.error.network");
			}
			try (InputStream in = r.body()) {
				byte[] data = in.readNBytes(limit + 1);
				if (data.length > limit) {
					throw new SkinException("skinset.error.too_large");
				}
				return data;
			}
		} catch (IOException | IllegalArgumentException e) {
			throw new SkinException("skinset.error.network", e);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new SkinException("skinset.error.network", e);
		}
	}

	private static boolean isLabyPlaceholder(byte[] png) {
		try {
			BufferedImage img = SkinImages.decode(png, MAX_PIXELS, "skinset.error.too_large");
			if (img == null || img.getWidth() < 4) {
				return false;
			}
			long most = ((long) img.getRGB(0, 0) << 32) | (img.getRGB(1, 0) & 0xFFFFFFFFL);
			long least = ((long) img.getRGB(2, 0) << 32) | (img.getRGB(3, 0) & 0xFFFFFFFFL);
			return new UUID(most, least).toString().equals(LABYMOD_PLACEHOLDER);
		} catch (IOException | SkinException e) {
			return false;
		}
	}

	/** Animated capes are frames stacked downwards (each width x width/2); only the first one is used. */
	static byte[] firstFrame(byte[] png) throws SkinException {
		try {
			BufferedImage img = SkinImages.decode(png, MAX_PIXELS, "skinset.error.too_large");
			if (img == null) {
				throw new SkinException("skinset.error.not_png");
			}
			int frameH = img.getWidth() / 2;
			if (img.getHeight() <= frameH || frameH <= 0) {
				return png;
			}
			BufferedImage frame = img.getSubimage(0, 0, img.getWidth(), frameH);
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			ImageIO.write(frame, "png", out);
			return out.toByteArray();
		} catch (IOException e) {
			throw new SkinException("skinset.error.not_png", e);
		}
	}
}
