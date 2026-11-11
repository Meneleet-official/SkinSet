package dev.skinset.neoforge;

import dev.skinset.net.LookPayload;
import dev.skinset.protocol.Relay;
import dev.skinset.server.ServerConfig;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;

/** Runs the relay on a NeoForge server (dedicated, or the host of a LAN world). Vanilla players are never sent anything. */
final class NeoRelay {
	private static final Logger LOG = LoggerFactory.getLogger("skinset");

	private static Relay relay;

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
		ServerConfig config = ServerConfig.load(FMLPaths.CONFIGDIR.get());
		relay = new Relay(config.enabled, config.minIntervalSeconds * 1000L);
		if (!config.enabled) {
			LOG.info("SkinSet: sharing looks between players is switched off in config/skinset-server.json");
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
			relay.join(new Peer(player));
		}
	}

	static void loggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
		if (relay != null) {
			relay.leave(event.getEntity().getUUID());
		}
	}
}
