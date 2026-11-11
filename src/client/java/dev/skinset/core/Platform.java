package dev.skinset.core;

import java.nio.file.Path;

/**
 * What the mod needs from the loader it runs on (Fabric or NeoForge), so everything else is the same on both.
 * The loader's entry point installs its own implementation before anything else runs.
 */
public final class Platform {
	public interface Impl {
		/** The game's config folder. */
		Path configDir();

		boolean isModLoaded(String id);

		/** The widgets of a screen, to add to or replace in. */
		java.util.List<net.minecraft.client.gui.components.AbstractWidget> widgets(net.minecraft.client.gui.screens.Screen screen);

		/** Version of this mod as the loader knows it, or null. */
		String version();
	}

	private static volatile Impl impl;

	private Platform() {
	}

	public static void install(Impl implementation) {
		impl = implementation;
	}

	private static Impl get() {
		Impl current = impl;
		if (current == null) {
			throw new IllegalStateException("SkinSet: the loader has not been set up yet");
		}
		return current;
	}

	public static Path configDir() {
		return get().configDir();
	}

	public static java.util.List<net.minecraft.client.gui.components.AbstractWidget> widgets(net.minecraft.client.gui.screens.Screen screen) {
		return get().widgets(screen);
	}

	public static boolean isModLoaded(String id) {
		return get().isModLoaded(id);
	}

	public static String version() {
		return get().version();
	}
}
