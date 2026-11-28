package dev.skinset.client;

import dev.skinset.mixin.AbstractClientPlayerAccess;
import net.minecraft.client.Minecraft;

import java.util.UUID;

/** Drops the local player's cached PlayerInfo so the next getPlayerInfo() rebuilds it from the current tab-list entry. */
public final class LocalPlayerSkinRefresh {
	private LocalPlayerSkinRefresh() {
	}

	public static boolean isLocal(UUID id) {
		Minecraft mc = Minecraft.getInstance();
		return id != null && mc.player != null && id.equals(mc.player.getUUID());
	}

	/** Render thread. Drops the cached PlayerInfo of any player entity in the level (not only the local one), so a new skin shows in place. */
	public static void reset(UUID id) {
		try {
			Minecraft mc = Minecraft.getInstance();
			if (id != null && mc.level != null && mc.level.getPlayerByUUID(id) instanceof AbstractClientPlayerAccess access) {
				access.skinset$setPlayerInfo(null);
			}
		} catch (Throwable ignored) {
			// cosmetic only
		}
	}

	/** Render thread. */
	public static void reset() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player instanceof AbstractClientPlayerAccess access) {
			access.skinset$setPlayerInfo(null);
		}
	}
}
