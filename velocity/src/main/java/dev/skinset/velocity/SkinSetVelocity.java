package dev.skinset.velocity;

import com.google.inject.Inject;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.permission.Tristate;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.util.GameProfile;
import dev.skinset.protocol.Frames;
import dev.skinset.protocol.Protocol;
import dev.skinset.protocol.Relay;
import dev.skinset.refresh.HttpSessionFetcher;
import dev.skinset.refresh.MojangGate;
import dev.skinset.refresh.MojangKeys;
import dev.skinset.refresh.RefreshJobs;
import dev.skinset.refresh.SessionProfile;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * SkinSet for Velocity. Players with the SkinSet mod see each other's looks at once on every server of the network:
 * the proxy passes them on, also between players on different servers (see {@link ProxyRelay} for which frames go
 * where). The plugin description is {@code velocity-plugin.json}.
 */
public final class SkinSetVelocity {
	static final MinecraftChannelIdentifier CHANNEL = MinecraftChannelIdentifier.from(Protocol.CHANNEL);

	private final ProxyServer server;
	private final Logger logger;
	private final Path dataDirectory;
	private volatile ProxyRelay relay = new ProxyRelay(false, false, 0);
	private volatile ProfilePin pin;

	private record Peer(Player player) implements Relay.Peer {
		@Override
		public UUID id() {
			return player.getUniqueId();
		}

		@Override
		public void send(byte[] frame) {
			// False when the player is gone or cannot take it now; they get the looks again when they say hello.
			player.sendPluginMessage(CHANNEL, frame);
		}
	}

	@Inject
	public SkinSetVelocity(ProxyServer server, Logger logger, @DataDirectory Path dataDirectory) {
		this.server = server;
		this.logger = logger;
		this.dataDirectory = dataDirectory;
	}

	@Subscribe
	public void onProxyInitialize(ProxyInitializeEvent event) {
		Settings settings;
		try {
			settings = Settings.load(dataDirectory, () -> SkinSetVelocity.class.getResourceAsStream("/" + Settings.FILE));
		} catch (IOException e) {
			logger.warn("Could not read {}; using the defaults: {}", dataDirectory.resolve(Settings.FILE), e.toString());
			settings = Settings.DEFAULTS;
		}
		ProxyRelay proxyRelay = new ProxyRelay(settings.shareLooks(), settings.refreshFromMojang(), settings.minIntervalMillis(),
				settings.appliedCooldownMillis());
		proxyRelay.onAware(id -> logger.info("{} has SkinSet",
				server.getPlayer(id).map(Player::getUsername).orElse(id.toString())));
		if (settings.refreshFromMojang()) {
			MojangKeys.warmUp();
			String version = server.getPluginManager().fromInstance(this)
					.flatMap(container -> container.getDescription().getVersion()).orElse("dev");
			pin = new ProfilePin(
					(task, millis) -> server.getScheduler().buildTask(this, task).delay(millis, TimeUnit.MILLISECONDS).schedule(),
					new HttpSessionFetcher("SkinSet-Velocity/" + version + " (https://github.com/Meneleet-official/SkinSet)"),
					new MojangGate(), System::currentTimeMillis, new ProfilePin.Target() {
						@Override
						public boolean online(UUID id) {
							return server.getPlayer(id).isPresent();
						}

						@Override
						public void pin(UUID id, SessionProfile profile) {
							server.getPlayer(id).ifPresent(player -> keepTextures(player, profile));
						}
					});
			proxyRelay.onShown(id -> {
				ProfilePin current = pin;
				if (current != null && RefreshJobs.isMojangId(id)) {
					current.request(id);
				}
			});
		}
		// Signed textures from a client are checked (RSA, JSON) on the scheduler's threads, not on the connection's: only an accepted
		// profile is kept here at once and passed on to the backend as a new canonical frame, never as the client's own bytes.
		proxyRelay.checkOn(task -> server.getScheduler().buildTask(this, task).schedule(), SignedAcceptance::accept);
		proxyRelay.onSigned((id, profile) -> {
			ProfilePin current = pin;
			if (current != null) {
				current.pinSigned(id, profile);
			}
			server.getPlayer(id).flatMap(Player::getCurrentServer).ifPresent(connection -> {
				try {
					connection.sendPluginMessage(CHANNEL, Frames.signedTextures(profile.value(), profile.signature()));
				} catch (IllegalArgumentException tooLong) {
					// cannot happen for a frame that just came in at most 8 KB; nothing to pass on then
				}
			});
		});
		// An accepted APPLIED goes to the backend as a new canonical frame, never as the client's own bytes.
		proxyRelay.onApplied(id -> server.getPlayer(id).flatMap(Player::getCurrentServer)
				.ifPresent(connection -> connection.sendPluginMessage(CHANNEL, Frames.applied())));
		relay = proxyRelay;
		server.getScheduler().buildTask(this, () -> relay.tick(System.currentTimeMillis()))
				.repeat(1, TimeUnit.SECONDS).schedule();
		registerCommand();
		if (settings.shareLooks()) {
			// Announced to every client, so the SkinSet mod knows it may send its look here.
			server.getChannelRegistrar().register(CHANNEL);
		} else {
			logger.info("share-looks is off: the proxy leaves the SkinSet channel to the servers behind it");
		}
	}

	@Subscribe
	public void onPluginMessage(PluginMessageEvent event) {
		if (!CHANNEL.equals(event.getIdentifier())) {
			return;
		}
		ProxyRelay.Route route;
		if (event.getSource() instanceof Player player) {
			// UNDEFINED (no permission plugin) must not forbid it: hasPermission would say no to everyone.
			if (needsSharePermission(event.getData()) && player.getPermissionValue("skinset.share") == Tristate.FALSE) {
				event.setResult(PluginMessageEvent.ForwardResult.handled());
				return;
			}
			route = relay.fromClient(new Peer(player), event.getData(), System.currentTimeMillis());
		} else if (event.getSource() instanceof ServerConnection connection) {
			route = relay.fromBackend(connection.getPlayer().getUniqueId(), event.getData());
		} else {
			return;
		}
		event.setResult(route == ProxyRelay.Route.FORWARD
				? PluginMessageEvent.ForwardResult.forward()
				: PluginMessageEvent.ForwardResult.handled());
	}

	/** SHARE, APPLIED and SIGNED_TEXTURES are what {@code skinset.share} is for; HELLO and STOP stay open to everyone. */
	private static boolean needsSharePermission(byte[] data) {
		try {
			Frames.Message message = Frames.fromClient(data);
			return message instanceof Frames.Share || message instanceof Frames.Applied || message instanceof Frames.SignedTextures;
		} catch (Frames.BadFrame e) {
			return false;
		}
	}

	/** Replaces the textures of the profile the proxy hands to every server this player moves to. */
	private static void keepTextures(Player player, SessionProfile profile) {
		List<GameProfile.Property> properties = new ArrayList<>();
		for (GameProfile.Property property : player.getGameProfileProperties()) {
			if (!"textures".equals(property.getName())) {
				properties.add(property);
			}
		}
		properties.add(new GameProfile.Property("textures", profile.value(), profile.signature()));
		player.setGameProfileProperties(properties);
	}

	/** {@code /skinset hide|show <player>} for admins ({@code skinset.admin}, nobody by default). */
	private void registerCommand() {
		var root = BrigadierCommand.literalArgumentBuilder("skinset")
				.requires(source -> source.getPermissionValue("skinset.admin") == Tristate.TRUE);
		for (String word : new String[]{"hide", "show"}) {
			boolean hide = word.equals("hide");
			root.then(BrigadierCommand.literalArgumentBuilder(word)
					.then(BrigadierCommand.requiredArgumentBuilder("player", StringArgumentType.word())
							.suggests((context, builder) -> {
								server.getAllPlayers().forEach(player -> builder.suggest(player.getUsername()));
								return builder.buildFuture();
							})
							.executes(context -> {
								CommandSource source = context.getSource();
								String name = StringArgumentType.getString(context, "player");
								var target = server.getPlayer(name);
								if (target.isEmpty()) {
									source.sendPlainMessage("SkinSet: " + name + " is not online");
									return 0;
								}
								if (hide) {
									relay.hide(target.get().getUniqueId());
									source.sendPlainMessage("SkinSet: the look of " + name + " is hidden");
								} else {
									relay.show(target.get().getUniqueId());
									source.sendPlainMessage("SkinSet: " + name + " can share their look again");
								}
								return 1;
							})));
		}
		CommandManager commands = server.getCommandManager();
		commands.register(commands.metaBuilder("skinset").plugin(this).build(), new BrigadierCommand(root));
	}

	@Subscribe
	public void onServerConnected(ServerConnectedEvent event) {
		if (event.getPreviousServer().isPresent()) { // a switch, not the first server after joining
			relay.switched(event.getPlayer().getUniqueId());
		}
	}

	@Subscribe
	public void onPostLogin(PostLoginEvent event) {
		relay.join(new Peer(event.getPlayer()));
	}

	@Subscribe
	public void onDisconnect(DisconnectEvent event) {
		Player player = event.getPlayer();
		// Also fired for a login that never completed, e.g. a second login with the id of a player who is online
		// (anyone can do that on an offline-mode proxy): that must not take the online player's look away.
		if (server.getPlayer(player.getUniqueId()).filter(online -> online != player).isPresent()) {
			return;
		}
		relay.leave(player.getUniqueId());
		ProfilePin current = pin;
		if (current != null) {
			current.forget(player.getUniqueId());
		}
	}
}
