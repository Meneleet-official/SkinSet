package dev.skinset.neoforge;

import dev.skinset.client.AppearanceService;
import dev.skinset.client.LibraryTransfer;
import dev.skinset.client.LocalAppearance;
import dev.skinset.client.LookSharing;
import dev.skinset.client.ScreenHooks;
import dev.skinset.core.PendingSaves;
import dev.skinset.core.Platform;
import dev.skinset.core.Settings;
import dev.skinset.gui.SettingsScreen;
import dev.skinset.net.LookPayload;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.event.lifecycle.ClientStoppingEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.common.NeoForge;

/** NeoForge entry point on the client: connects the mod's behaviour to NeoForge's events. */
@Mod(value = "skinset", dist = Dist.CLIENT)
public final class SkinSetNeoForgeClient {
	public SkinSetNeoForgeClient(IEventBus modBus, ModContainer container) {
		Platform.install(new NeoPlatform());
		// The config button in the game's mod list.
		container.registerExtensionPoint(IConfigScreenFactory.class, (mod, parent) -> new SettingsScreen(parent));
		LookSharing.install(new LookSharing.Channel() {
			@Override
			public boolean canSend() {
				var connection = Minecraft.getInstance().getConnection();
				return connection != null && NetworkRegistry.hasChannel(connection, LookPayload.TYPE.id());
			}

			@Override
			public void send(byte[] frame) {
				ClientPacketDistributor.sendToServer(new LookPayload(frame));
			}
		});
		LocalAppearance.setCape(Settings.get().activeCapeRef);

		// Looks other players share through a server with SkinSet (handled on the main thread, where textures are made).
		modBus.addListener((RegisterClientPayloadHandlersEvent event) ->
				event.register(LookPayload.TYPE, (payload, context) -> LookSharing.received(payload.frame())));
		modBus.addListener((RegisterKeyMappingsEvent event) -> {
			event.register(ScreenHooks.OPEN);
			event.register(ScreenHooks.QUICK);
		});

		NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> {
			Minecraft client = Minecraft.getInstance();
			ScreenHooks.tick(client);
			// The background account sync (retries after rate limits) runs from here, whether or not a screen is open.
			AppearanceService.tick(client);
			LookSharing.tick(client);
			LibraryTransfer.tick(client); // a library restore goes on a little each tick
		});
		NeoForge.EVENT_BUS.addListener((ClientStoppingEvent event) -> PendingSaves.flushAtExit());
		NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingIn event) -> LookSharing.onJoin());
		NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> Minecraft.getInstance().execute(() -> {
			dev.skinset.cape.CapeProviders.clear();
			LookSharing.onDisconnect();
		}));
		NeoForge.EVENT_BUS.addListener((ScreenEvent.Init.Post event) -> ScreenHooks.screenInit(
				Minecraft.getInstance(), event.getScreen(), event.getScreen().width, event.getScreen().height));
	}
}
