package dev.skinset.client;

import dev.skinset.core.Platform;
import dev.skinset.core.Settings;
import dev.skinset.net.LookPayload;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;

/** Fabric entry point: connects the mod's behaviour to Fabric's events. */
public class SkinSetClient implements ClientModInitializer {
	static {
		Platform.install(new FabricPlatform());
		LookSharing.install(new LookSharing.Channel() {
			@Override
			public boolean canSend() {
				return ClientPlayNetworking.canSend(LookPayload.TYPE);
			}

			@Override
			public void send(byte[] frame) {
				ClientPlayNetworking.send(new LookPayload(frame));
			}
		});
	}

	@Override
	public void onInitializeClient() {
		LocalAppearance.setCape(Settings.get().activeCapeRef);
		KeyMappingHelper.registerKeyMapping(ScreenHooks.OPEN);

		ClientTickEvents.END_CLIENT_TICK.register(ScreenHooks::tick);
		// The background account sync (retries after rate limits) runs from here, whether or not a screen is open.
		ClientTickEvents.END_CLIENT_TICK.register(AppearanceService::tick);
		ClientTickEvents.END_CLIENT_TICK.register(LookSharing::tick);

		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> LookSharing.onJoin());
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
			dev.skinset.cape.CapeProviders.clear();
			LookSharing.onDisconnect();
		}));
		// Looks other players share through a server with SkinSet; dropped unless the player allows sharing.
		ClientPlayNetworking.registerGlobalReceiver(LookPayload.TYPE, (payload, context) -> LookSharing.received(payload.frame()));

		ScreenEvents.AFTER_INIT.register(ScreenHooks::screenInit);
	}
}
