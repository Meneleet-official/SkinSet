package dev.skinset.neoforge;

import dev.skinset.net.LookPayload;
import dev.skinset.protocol.Frames;
import dev.skinset.protocol.Relay;
import dev.skinset.refresh.MojangKeys;
import dev.skinset.server.ServerConfig;
import dev.skinset.server.ServerRefresh;
import dev.skinset.server.SkinSetCommand;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;

/**
 * Runs the relay on a NeoForge server (dedicated, or the host of a LAN world). Vanilla players are never sent anything.
 * A skin a player has just applied to their account is shown to them too, see {@link ServerRefresh}.
 */
final class NeoRelay {
	private static final Logger LOG = LoggerFactory.getLogger("skinset");

	private static Relay relay;
	private static ServerConfig config;
	private static volatile ServerRefresh refresh;

	private NeoRelay() {
	}

	private record Peer(ServerPlayer player) implements Relay.Peer {
		@Override
		public UUID id() {
			return player.getUUID();
		}

		@Override
		public void send(byte[] frame) {
			PacketDistributor.sendToPlayer(player, new LookPayload(frame));
		}
	}

	static void init() {
		config = ServerConfig.load(FMLPaths.CONFIGDIR.get());
		relay = new Relay(config.enabled, false, false, config.minIntervalSeconds * 1000L, config.appliedCooldownSeconds * 1000L);
		if (!config.enabled) {
			LOG.info("SkinSet: sharing looks between players is switched off in config/skinset-server.json");
		}
		relay.onSigned((id, profile) -> {
			ServerRefresh current = refresh;
			if (current != null && config.refreshFromMojang) {
				current.offerSigned(id, profile);
			}
		});
		relay.onApplied(id -> {
			ServerRefresh current = refresh;
			if (current != null) {
				// the frame is handled on the server thread; the refresh answers DISABLED itself when it cannot run
				if (config.refreshFromMojang) {
					current.request(id);
				} else {
					current.disabled(id);
				}
			}
		});
	}

	static void started(ServerStartedEvent event) {
		MojangKeys.warmUp();
		MinecraftServer server = event.getServer();
		String version = ModList.get().getModContainerById("skinset")
				.map(mod -> mod.getModInfo().getVersion().toString()).orElse("dev");
		refresh = new ServerRefresh(server, (id, outcome) -> {
			ServerPlayer player = server.getPlayerList().getPlayer(id);
			if (player != null) {
				new Peer(player).send(Frames.refresh(outcome));
			}
		}, "SkinSet-NeoForge/" + version + " (https://github.com/Meneleet-official/SkinSet)", id -> relay != null && relay.hasMod(id));
	}

	static void stopping(ServerStoppingEvent event) {
		ServerRefresh current = refresh;
		refresh = null;
		if (current != null) {
			current.stop();
		}
	}

	static void tick(ServerTickEvent.Post event) {
		if (relay != null && event.getServer().getTickCount() % 20 == 0) {
			relay.tick(System.currentTimeMillis());
		}
	}

	static void commands(RegisterCommandsEvent event) {
		if (relay != null) {
			SkinSetCommand.register(event.getDispatcher(), relay);
		}
	}

	static void received(LookPayload payload, IPayloadContext context) {
		if (relay != null && context.player() instanceof ServerPlayer player) {
			Relay.Result result = relay.handle(new Peer(player), payload.frame(), System.currentTimeMillis());
			if (result == Relay.Result.BAD) {
				LOG.debug("SkinSet: ignored an invalid look from {}", player.getName().getString());
			}
		}
	}

	static void loggedIn(PlayerEvent.PlayerLoggedInEvent event) {
		if (relay != null && event.getEntity() instanceof ServerPlayer player) {
			// Asked again at every join: a LAN world may have been opened since the server started.
			boolean refreshes = config.refreshFromMojang && ServerRefresh.possible(player.level().getServer());
			relay.configure(config.enabled, refreshes, refreshes, config.minIntervalSeconds * 1000L,
					config.appliedCooldownSeconds * 1000L);
			relay.join(new Peer(player));
		}
	}

	static void loggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
		if (relay != null) {
			relay.leave(event.getEntity().getUUID());
			ServerRefresh current = refresh;
			if (current != null) {
				current.forget(event.getEntity().getUUID());
			}
		}
	}
}
