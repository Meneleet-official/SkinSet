package dev.skinset.paper;

import dev.skinset.protocol.Protocol;
import dev.skinset.protocol.Relay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.util.UUID;

/**
 * SkinSet for Paper. Players with the SkinSet mod see each other's looks at once (the server passes them on), and a
 * skin a player has just applied to their account is shown to everyone, also players without the mod.
 */
public final class SkinSetPlugin extends JavaPlugin implements PluginMessageListener, Listener {
	private Relay relay;
	private MojangRefresh refresh;
	private boolean refreshFromMojang;

	private record Peer(SkinSetPlugin plugin, Player player) implements Relay.Peer {
		@Override
		public UUID id() {
			return player.getUniqueId();
		}

		@Override
		public void send(byte[] frame) {
			player.sendPluginMessage(plugin, Protocol.CHANNEL, frame);
		}
	}

	@Override
	public void onEnable() {
		saveDefaultConfig();
		relay = new Relay(getConfig().getBoolean("share-looks", true),
				Math.max(0, Math.min(getConfig().getInt("min-interval-seconds", 3), 3600)) * 1000L);
		refreshFromMojang = getConfig().getBoolean("refresh-from-mojang", true);
		refresh = new MojangRefresh(this);
		relay.onAware(id -> {
			Player player = getServer().getPlayer(id);
			getLogger().info((player == null ? id.toString() : player.getName()) + " has SkinSet");
		});
		relay.onApplied(id -> {
			if (refreshFromMojang) {
				refresh.request(id);
			}
		});

		getServer().getMessenger().registerOutgoingPluginChannel(this, Protocol.CHANNEL);
		getServer().getMessenger().registerIncomingPluginChannel(this, Protocol.CHANNEL, this);
		getServer().getPluginManager().registerEvents(this, this);
		// A reload while players are online: they are known again, and say hello again when they next join.
		for (Player player : getServer().getOnlinePlayers()) {
			relay.join(new Peer(this, player));
		}
	}

	@Override
	public void onDisable() {
		getServer().getMessenger().unregisterIncomingPluginChannel(this);
		getServer().getMessenger().unregisterOutgoingPluginChannel(this);
	}

	@Override
	public void onPluginMessageReceived(String channel, Player player, byte[] message) {
		if (!Protocol.CHANNEL.equals(channel)) {
			return;
		}
		Relay.Result result = relay.handle(new Peer(this, player), message, System.currentTimeMillis());
		if (result == Relay.Result.BAD) {
			getLogger().fine("Ignored an invalid look from " + player.getName());
		}
	}

	@EventHandler
	public void onJoin(PlayerJoinEvent event) {
		relay.join(new Peer(this, event.getPlayer()));
	}

	@EventHandler
	public void onQuit(PlayerQuitEvent event) {
		UUID id = event.getPlayer().getUniqueId();
		relay.leave(id);
		refresh.forget(id);
	}
}
