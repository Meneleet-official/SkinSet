package dev.skinset.paper;

import dev.skinset.protocol.Frames;
import dev.skinset.protocol.Protocol;
import dev.skinset.protocol.Relay;
import dev.skinset.refresh.MojangKeys;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * SkinSet for Paper. Players with the SkinSet mod see each other's looks at once (the server passes them on), and a
 * skin a player has just applied to their account is shown to everyone, also players without the mod.
 */
public final class SkinSetPlugin extends JavaPlugin implements PluginMessageListener, Listener, TabExecutor {
	private Relay relay;
	private MojangRefresh refresh;
	private boolean refreshFromMojang;
	/** SkinsRestorer is on and the config says to leave the skins to it: no profile is replaced, the player is told "disabled". */
	private boolean leaveSkinsToSkinsRestorer;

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
		refreshFromMojang = getConfig().getBoolean("refresh-from-mojang", true);
		String skinsRestorer = getConfig().getString("skinsrestorer", "skip");
		boolean overrides = "override".equalsIgnoreCase(skinsRestorer);
		if (!overrides && !"skip".equalsIgnoreCase(skinsRestorer)) {
			getLogger().warning("skinsrestorer must be skip or override, not \"" + skinsRestorer + "\": using skip");
		}
		leaveSkinsToSkinsRestorer = refreshFromMojang && !overrides && getServer().getPluginManager().isPluginEnabled("SkinsRestorer");
		if (leaveSkinsToSkinsRestorer) {
			getLogger().warning("SkinsRestorer is installed: new skins are not swapped in for players without the mod "
					+ "(skinsrestorer: skip). Set skinsrestorer: override in config.yml to let SkinSet replace them.");
		}
		// A server with an offline-mode id (version 3) is handled when asked: the answer is "not possible", with no request to Mojang.
		boolean refreshes = refreshFromMojang && !leaveSkinsToSkinsRestorer;
		relay = new Relay(getConfig().getBoolean("share-looks", true), refreshes, refreshes,
				Math.max(1, Math.min(getConfig().getInt("min-interval-seconds", 3), 3600)) * 1000L,
				Math.max(1, getConfig().getInt("applied-cooldown-seconds", 4)) * 1000L);
		refresh = new MojangRefresh(this);
		MojangKeys.warmUp();
		relay.onSigned((id, profile) -> {
			if (!refreshes) {
				return;
			}
			// Plugin messages arrive on the main thread; hop there if that ever changes.
			if (getServer().isPrimaryThread()) {
				refresh.offerSigned(id, profile);
			} else if (isEnabled()) {
				getServer().getScheduler().runTask(this, () -> refresh.offerSigned(id, profile));
			}
		});
		relay.onAware(id -> {
			Player player = getServer().getPlayer(id);
			getLogger().info((player == null ? id.toString() : player.getName()) + " has SkinSet");
		});
		relay.onApplied(id -> {
			if (!refreshFromMojang || leaveSkinsToSkinsRestorer) {
				refresh.disabled(id);
			} else {
				refresh.request(id);
			}
		});

		getServer().getMessenger().registerOutgoingPluginChannel(this, Protocol.CHANNEL);
		getServer().getMessenger().registerIncomingPluginChannel(this, Protocol.CHANNEL, this);
		getServer().getPluginManager().registerEvents(this, this);
		getCommand("skinset").setExecutor(this);
		getServer().getScheduler().runTaskTimer(this, () -> relay.tick(System.currentTimeMillis()), 20L, 20L);
		// A reload while players are online: they are known again, and say hello again when they next join.
		for (Player player : getServer().getOnlinePlayers()) {
			relay.join(new Peer(this, player));
		}
	}

	@Override
	public void onDisable() {
		getServer().getScheduler().cancelTasks(this);
		getServer().getMessenger().unregisterIncomingPluginChannel(this);
		getServer().getMessenger().unregisterOutgoingPluginChannel(this);
	}

	@Override
	public void onPluginMessageReceived(String channel, Player player, byte[] message) {
		if (!Protocol.CHANNEL.equals(channel)) {
			return;
		}
		if (!player.hasPermission("skinset.share") && needsSharePermission(message)) {
			return;
		}
		Relay.Result result = relay.handle(new Peer(this, player), message, System.currentTimeMillis());
		if (result == Relay.Result.BAD) {
			getLogger().fine("Ignored an invalid look from " + player.getName());
		}
	}

	/** SHARE, APPLIED and SIGNED_TEXTURES are what {@code skinset.share} is for; HELLO and STOP stay open to everyone. */
	private static boolean needsSharePermission(byte[] message) {
		try {
			Frames.Message parsed = Frames.fromClient(message);
			return parsed instanceof Frames.Share || parsed instanceof Frames.Applied || parsed instanceof Frames.SignedTextures;
		} catch (Frames.BadFrame e) {
			return false;
		}
	}

	@EventHandler
	public void onJoin(PlayerJoinEvent event) {
		relay.join(new Peer(this, event.getPlayer()));
	}

	@EventHandler
	public void onQuit(PlayerQuitEvent event) {
		UUID id = event.getPlayer().getUniqueId();
		relay.leave(id, System.currentTimeMillis());
		refresh.forget(id);
	}

	/** {@code /skinset hide|show <player>}: keeps a player's look from being shared, or lets it be shared again. */
	@Override
	public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
		if (args.length != 2 || !(args[0].equalsIgnoreCase("hide") || args[0].equalsIgnoreCase("show"))) {
			return false;
		}
		Player target = getServer().getPlayerExact(args[1]);
		if (target == null) {
			sender.sendMessage("SkinSet: " + args[1] + " is not online");
			return true;
		}
		if (args[0].equalsIgnoreCase("hide")) {
			relay.hide(target.getUniqueId());
			sender.sendMessage("SkinSet: the look of " + target.getName() + " is hidden");
		} else {
			relay.show(target.getUniqueId());
			sender.sendMessage("SkinSet: " + target.getName() + " can share their look again");
		}
		return true;
	}

	@Override
	public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
		if (args.length == 1) {
			return List.of("hide", "show").stream().filter(word -> word.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
		}
		if (args.length == 2) {
			return getServer().getOnlinePlayers().stream().map(Player::getName)
					.filter(name -> name.toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
		}
		return List.of();
	}
}
