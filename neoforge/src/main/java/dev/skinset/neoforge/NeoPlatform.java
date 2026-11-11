package dev.skinset.neoforge;

import dev.skinset.core.Platform;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;

import java.nio.file.Path;
import java.util.List;

/** The NeoForge side of {@link Platform}. */
final class NeoPlatform implements Platform.Impl {
	@Override
	public Path configDir() {
		return FMLPaths.CONFIGDIR.get();
	}

	@Override
	public List<AbstractWidget> widgets(Screen screen) {
		return new NeoWidgets(screen);
	}

	@Override
	public boolean isModLoaded(String id) {
		return ModList.get().isLoaded(id);
	}

	@Override
	public String version() {
		return ModList.get().getModContainerById("skinset").map(c -> c.getModInfo().getVersion().toString()).orElse(null);
	}
}
