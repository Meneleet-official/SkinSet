package dev.skinset.neoforge;

import dev.skinset.net.LookPayload;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** NeoForge entry point on every side: the channel and the server's relay. Loads no client classes. */
@Mod("skinset")
public final class SkinSetNeoForge {
	public SkinSetNeoForge(IEventBus modBus) {
		modBus.addListener(SkinSetNeoForge::registerPayloads);
		NeoRelay.init();
		NeoForge.EVENT_BUS.addListener(NeoRelay::loggedIn);
		NeoForge.EVENT_BUS.addListener(NeoRelay::loggedOut);
		NeoForge.EVENT_BUS.addListener(NeoRelay::started);
		NeoForge.EVENT_BUS.addListener(NeoRelay::stopping);
		NeoForge.EVENT_BUS.addListener(NeoRelay::tick);
		NeoForge.EVENT_BUS.addListener(NeoRelay::commands);
	}

	private static void registerPayloads(RegisterPayloadHandlersEvent event) {
		// Optional: a client or a server without SkinSet can still connect, and only ones that have it exchange looks.
		// The server's handler is here; the client's is registered by SkinSetNeoForgeClient.
		event.registrar("1").optional().playBidirectional(LookPayload.TYPE, LookPayload.CODEC, NeoRelay::received);
	}
}
