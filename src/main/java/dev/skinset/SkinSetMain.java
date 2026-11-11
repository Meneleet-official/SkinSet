package dev.skinset;

import dev.skinset.net.LookPayload;
import dev.skinset.server.FabricRelay;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;

/** Runs on the client and on any server (it loads no client classes): the channel and the server's relay. */
public class SkinSetMain implements ModInitializer {
	@Override
	public void onInitialize() {
		PayloadTypeRegistry.serverboundPlay().register(LookPayload.TYPE, LookPayload.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(LookPayload.TYPE, LookPayload.CODEC);
		FabricRelay.register();
	}
}
