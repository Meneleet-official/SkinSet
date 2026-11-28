package dev.skinset.server;

import dev.skinset.net.LookPayload;
import dev.skinset.protocol.Frames;
import dev.skinset.protocol.Relay;
import dev.skinset.refresh.MojangKeys;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;

/**
 * Runs the relay on a Fabric server (dedicated, or the host of a LAN world): looks that SkinSet players send are passed
 * on to the other SkinSet players of the server. Vanilla players are never sent anything. A skin a player has just
 * applied to their account is shown to them too, see {@link ServerRefresh}.
 */
public final class FabricRelay {
	private static final Logger LOG = LoggerFactory.getLogger("skinset");

	private static Relay relay;
	private static ServerConfig config;
	private static volatile ServerRefresh refresh;

	private FabricRelay() {
	}

	private record Peer(ServerPlayer player) implements Relay.Peer {
		@Override
		public UUID id() {
			return player.getUUID();
		}

		@Override
		public void send(byte[] frame) {
			ServerPlayNetworking.send(player, new LookPayload(frame));
		}
	}

	public static void register() {
		config = ServerConfig.load(FabricLoader.getInstance().getConfigDir());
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

		ServerPlayNetworking.registerGlobalReceiver(LookPayload.TYPE, (payload, context) -> {
			Relay.Result result = relay.handle(new Peer(context.player()), payload.frame(), System.currentTimeMillis());
			if (result == Relay.Result.BAD) {
				LOG.debug("SkinSet: ignored an invalid look from {}", context.player().getName().getString());
			}
		});
		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
			// Asked again at every join: a LAN world may have been opened since the server started.
			boolean refreshes = config.refreshFromMojang && ServerRefresh.possible(server);
			relay.configure(config.enabled, refreshes, refreshes, config.minIntervalSeconds * 1000L,
					config.appliedCooldownSeconds * 1000L);
			relay.join(new Peer(handler.getPlayer()));
		});
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
			UUID id = handler.getPlayer().getUUID();
			relay.leave(id);
			ServerRefresh current = refresh;
			if (current != null) {
				current.forget(id);
			}
		});

		ServerLifecycleEvents.SERVER_STARTED.register(FabricRelay::started);
		ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
			ServerRefresh current = refresh;
			refresh = null;
			if (current != null) {
				current.stop();
			}
		});
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			if (server.getTickCount() % 20 == 0) {
				relay.tick(System.currentTimeMillis());
			}
		});
		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
				SkinSetCommand.register(dispatcher, relay));
	}

	private static void started(MinecraftServer server) {
		MojangKeys.warmUp();
		String version = FabricLoader.getInstance().getModContainer("skinset")
				.map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse("dev");
		refresh = new ServerRefresh(server, (id, outcome) -> {
			ServerPlayer player = server.getPlayerList().getPlayer(id);
			if (player != null) {
				new Peer(player).send(Frames.refresh(outcome));
			}
		}, "SkinSet-Fabric/" + version + " (https://github.com/Meneleet-official/SkinSet)", id -> relay != null && relay.hasMod(id));
	}
}
