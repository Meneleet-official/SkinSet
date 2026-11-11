package dev.skinset.server;

import dev.skinset.net.LookPayload;
import dev.skinset.protocol.Relay;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;

/**
 * Runs the relay on a Fabric server (dedicated, or the host of a LAN world): looks that SkinSet players send are passed
 * on to the other SkinSet players of the server. Vanilla players are never sent anything.
 */
public final class FabricRelay {
	private static final Logger LOG = LoggerFactory.getLogger("skinset");

	private static Relay relay;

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
		ServerConfig config = ServerConfig.load(net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir());
		relay = new Relay(config.enabled, config.minIntervalSeconds * 1000L);
		if (!config.enabled) {
			LOG.info("SkinSet: sharing looks between players is switched off in config/skinset-server.json");
		}

		ServerPlayNetworking.registerGlobalReceiver(LookPayload.TYPE, (payload, context) -> {
			Relay.Result result = relay.handle(new Peer(context.player()), payload.frame(), System.currentTimeMillis());
			if (result == Relay.Result.BAD) {
				LOG.debug("SkinSet: ignored an invalid look from {}", context.player().getName().getString());
			}
		});
		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> relay.join(new Peer(handler.getPlayer())));
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> relay.leave(handler.getPlayer().getUUID()));
	}
}
