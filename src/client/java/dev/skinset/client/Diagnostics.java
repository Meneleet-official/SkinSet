package dev.skinset.client;

import dev.skinset.core.Platform;
import dev.skinset.core.PresetStore;
import dev.skinset.core.Settings;

/**
 * A few lines for a bug report: versions, the state of the session and of the library. Deliberately without the
 * access token, the nickname, the UUID and any path, so it can be pasted anywhere as it is.
 */
public final class Diagnostics {
	private Diagnostics() {
	}

	public static String report() {
		PresetStore store = PresetStore.get();
		Settings s = Settings.get();
		StringBuilder out = new StringBuilder();
		line(out, "SkinSet", Platform.version());
		line(out, "Minecraft", net.minecraft.SharedConstants.getCurrentVersion().name());
		line(out, "Loader", Platform.isModLoaded("neoforge") ? "NeoForge" : "Fabric");
		line(out, "Java", System.getProperty("java.version"));
		line(out, "OS", System.getProperty("os.name"));
		line(out, "Account", OfflineMode.active() ? "offline" : "licensed");
		line(out, "Session", SessionCheck.status().getString());
		line(out, "Sync", kind(AppearanceService.status()));
		line(out, "Library", (store.sharedLibrary() ? "shared" : "per account") + ", looks " + store.all().size()
				+ ", folders " + store.folders().size() + (store.writeFailed() ? ", WRITE FAILED" : ""));
		line(out, "Share looks", s.shareLooks);
		StringBuilder mods = new StringBuilder();
		for (String id : new String[] { "entity_model_features", "entity_texture_features", "skinlayers3d", "optifine", "modmenu" }) {
			if (Platform.isModLoaded(id)) {
				mods.append(mods.length() == 0 ? "" : ", ").append(id);
			}
		}
		line(out, "Related mods", mods.length() == 0 ? "none" : mods);
		return out.toString();
	}

	/**
	 * Which message a status is, by its translation key (and the key of an error inside it), without the words: the text
	 * of a sync status has the look's name in it, and a look is often named after a player.
	 */
	static String kind(net.minecraft.network.chat.Component status) {
		if (!(status.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t)) {
			return "-";
		}
		StringBuilder out = new StringBuilder(t.getKey());
		for (Object arg : t.getArgs()) {
			if (arg instanceof net.minecraft.network.chat.Component c
					&& c.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents inner) {
				out.append(" (").append(inner.getKey()).append(')');
			}
		}
		return out.toString();
	}

	private static void line(StringBuilder out, String name, Object value) {
		out.append(name).append(": ").append(value == null || value.toString().isEmpty() ? "-" : value).append('\n');
	}
}
