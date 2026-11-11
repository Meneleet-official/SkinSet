package dev.skinset.client;

import dev.skinset.core.Platform;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Path;

/** The Fabric side of {@link Platform}. */
final class FabricPlatform implements Platform.Impl {
	@Override
	public Path configDir() {
		return FabricLoader.getInstance().getConfigDir();
	}

	@Override
	public java.util.List<net.minecraft.client.gui.components.AbstractWidget> widgets(net.minecraft.client.gui.screens.Screen screen) {
		return net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(screen);
	}

	@Override
	public boolean isModLoaded(String id) {
		return FabricLoader.getInstance().isModLoaded(id);
	}

	@Override
	public String version() {
		return FabricLoader.getInstance().getModContainer("skinset")
				.map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse(null);
	}
}
