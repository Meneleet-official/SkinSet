package dev.skinset.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.User;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Whether the game runs with an offline (not Microsoft) account: such an account has no skin at Mojang to change, so
 * a look is only worn on this client and SkinSet puts it back on at every launch.
 */
public final class OfflineMode {
	private OfflineMode() {
	}

	public static boolean active() {
		User user = Minecraft.getInstance().getUser();
		if (user == null) {
			return false;
		}
		String token = user.getAccessToken();
		if (token == null || token.isBlank() || token.equals("0") || token.equals("-") || token.equals("null")) {
			return true;
		}
		// Offline players get the id every offline server derives from the name.
		UUID offline = UUID.nameUUIDFromBytes(("OfflinePlayer:" + user.getName()).getBytes(StandardCharsets.UTF_8));
		return offline.equals(user.getProfileId());
	}
}
