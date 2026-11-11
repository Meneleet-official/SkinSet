package dev.skinset.paper;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * After a SkinSet player has applied a new skin to their Mojang account, shows it to everyone (also players without the
 * mod): asks Mojang's session server for the player's signed profile until it carries something new, then swaps it in
 * and lets Paper tell the other players. Only asked for by the player's own SkinSet client, at most once in a while.
 */
final class MojangRefresh {
	/** Seconds to wait before each try: Mojang's session server keeps an old answer for a short while (first one soon). */
	private static final int[] WAIT_SECONDS = {3, 7, 15, 30, 60, 120};
	private static final long COOLDOWN_MILLIS = 30_000;

	private final SkinSetPlugin plugin;
	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
			.followRedirects(HttpClient.Redirect.NEVER).build();
	private final Set<UUID> running = ConcurrentHashMap.newKeySet();
	private final Map<UUID, Long> lastRequest = new ConcurrentHashMap<>();

	MojangRefresh(SkinSetPlugin plugin) {
		this.plugin = plugin;
	}

	/** Main thread. The player says they applied a new skin. */
	void request(UUID id) {
		// An offline-mode server has its own ids: asking Mojang about one would show someone else's skin.
		if (!Bukkit.getOnlineMode()) {
			return;
		}
		Player player = Bukkit.getPlayer(id);
		if (player == null || !running.add(id)) {
			return;
		}
		long now = System.currentTimeMillis();
		Long last = lastRequest.put(id, now);
		if (last != null && now - last < COOLDOWN_MILLIS) {
			running.remove(id);
			return;
		}
		attempt(id, currentValue(player), 0);
	}

	void forget(UUID id) {
		lastRequest.remove(id);
		running.remove(id);
	}

	private static String currentValue(Player player) {
		for (ProfileProperty property : player.getPlayerProfile().getProperties()) {
			if ("textures".equals(property.getName())) {
				return property.getValue();
			}
		}
		return "";
	}

	private void attempt(UUID id, String before, int number) {
		if (number >= WAIT_SECONDS.length) {
			running.remove(id);
			plugin.getLogger().fine("Mojang still has the old skin for " + id + "; giving up");
			return;
		}
		Bukkit.getScheduler().runTaskLaterAsynchronously(plugin, () -> {
			SessionProfile fresh = fetch(id);
			if (fresh == null || fresh.value().equals(before)) {
				Bukkit.getScheduler().runTask(plugin, () -> attempt(id, before, number + 1));
				return;
			}
			Bukkit.getScheduler().runTask(plugin, () -> {
				running.remove(id);
				Player player = Bukkit.getPlayer(id);
				if (player != null) {
					PlayerProfile profile = player.getPlayerProfile();
					profile.setProperty(new ProfileProperty("textures", fresh.value(), fresh.signature()));
					player.setPlayerProfile(profile);
				}
			});
		}, WAIT_SECONDS[number] * 20L);
	}

	/** Async. Null when Mojang does not answer with a profile (rate limit, outage): the next try goes on. */
	private SessionProfile fetch(UUID id) {
		try {
			HttpRequest request = HttpRequest.newBuilder(URI.create("https://sessionserver.mojang.com/session/minecraft/profile/"
							+ id.toString().replace("-", "") + "?unsigned=false"))
					.timeout(Duration.ofSeconds(15))
					.header("User-Agent", "SkinSet-Paper/" + plugin.getPluginMeta().getVersion()
							+ " (https://github.com/Meneleet-official/SkinSet)")
					.GET().build();
			HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
			return response.statusCode() == 200 ? SessionProfile.parse(response.body()) : null;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return null;
		} catch (Exception e) {
			return null;
		}
	}
}
