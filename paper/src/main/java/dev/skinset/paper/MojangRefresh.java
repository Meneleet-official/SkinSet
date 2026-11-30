package dev.skinset.paper;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import dev.skinset.protocol.Frames;
import dev.skinset.protocol.Frames.Outcome;
import dev.skinset.protocol.Protocol;
import dev.skinset.refresh.HttpSessionFetcher;
import dev.skinset.refresh.MojangGate;
import dev.skinset.refresh.RefreshService;
import dev.skinset.refresh.SessionProfile;
import dev.skinset.refresh.Textures;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.UUID;

/**
 * After a SkinSet player has applied a new skin to their Mojang account, shows it to everyone (also players without the
 * mod): a thin adapter that gives the shared {@link RefreshService} Paper's scheduler and players. The service asks
 * Mojang's session server (through one gate for the whole server) until it shows another skin than the player wears
 * here, then {@code setPlayerProfile} swaps it in; Paper hides and shows the player again to everyone, no relog. Only
 * asked for by the player's own SkinSet client (the relay lets that happen once in 4 seconds by default, see applied-cooldown-seconds).
 * <p>
 * Vanilla clients only draw another player's skin from a textures property signed by Mojang, so the picture SkinSet
 * players send each other cannot be shown to players without the mod: this has to wait for Mojang.
 */
final class MojangRefresh {
	private final SkinSetPlugin plugin;
	private final RefreshService service;

	MojangRefresh(SkinSetPlugin plugin) {
		this.plugin = plugin;
		this.service = new RefreshService(new RefreshService.Scheduler() {
			@Override
			public void later(Runnable task, long millis) {
				if (plugin.isEnabled()) {
					Bukkit.getScheduler().runTaskLaterAsynchronously(plugin, task, Math.max(1, millis / 50));
				}
			}

			@Override
			public void main(Runnable task) {
				if (plugin.isEnabled()) {
					Bukkit.getScheduler().runTask(plugin, task);
				}
			}
		}, new HttpSessionFetcher("SkinSet-Paper/" + plugin.getPluginMeta().getVersion()
				+ " (https://github.com/Meneleet-official/SkinSet)"), new MojangGate(), System::currentTimeMillis,
				new RefreshService.Applier() {
					@Override
					public Textures current(UUID id) {
						Player player = Bukkit.getPlayer(id);
						return player == null ? Textures.NONE : shown(player);
					}

					@Override
					public boolean online(UUID id) {
						return Bukkit.getPlayer(id) != null;
					}

					@Override
					public void apply(UUID id, SessionProfile fresh) {
						Player player = Bukkit.getPlayer(id);
						if (player == null) {
							return;
						}
						PlayerProfile profile = player.getPlayerProfile();
						profile.setProperty(new ProfileProperty("textures", fresh.value(), fresh.signature()));
						// Paper hides the player from everyone, swaps the profile in, then shows them again (and respawns
						// them for their own client), so every client loads the new skin. No relog needed.
						RidingRestore.State riding = RidingRestore.State.of(player);
						player.setPlayerProfile(profile);
						RidingRestore.restore(plugin, player, riding);
						plugin.getLogger().fine("Showing the new skin of " + player.getName() + " to everyone");
					}
				}, (id, outcome) -> tell(plugin, id, outcome));
	}

	/** Main thread. The player says they applied a new skin. */
	void request(UUID id) {
		service.request(id);
	}

	/** Main thread. The player sent their signed textures: used when Mojang's signature and the owner check out. */
	void offerSigned(UUID id, SessionProfile profile) {
		service.offerSigned(id, profile);
	}

	/** Main thread. The refresh is not done on this server (switched off, or another plugin owns the skins): tell the player. */
	void disabled(UUID id) {
		tell(plugin, id, Outcome.DISABLED);
	}

	void forget(UUID id) {
		service.forget(id);
	}

	/** Main thread. The end of a poll goes to the player's SkinSet client, which tells them in the game. */
	private static void tell(SkinSetPlugin plugin, UUID id, Outcome outcome) {
		Player player = Bukkit.getPlayer(id);
		if (player != null) {
			player.sendPluginMessage(plugin, Protocol.CHANNEL, Frames.refresh(outcome));
		}
	}

	/** What the player wears on this server now. */
	private static Textures shown(Player player) {
		for (ProfileProperty property : player.getPlayerProfile().getProperties()) {
			if ("textures".equals(property.getName())) {
				Textures textures = Textures.decode(property.getValue());
				return textures == null ? Textures.NONE : textures;
			}
		}
		return Textures.NONE;
	}
}
