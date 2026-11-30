package dev.skinset.client;

import dev.skinset.core.Settings;
import dev.skinset.protocol.Frames;
import net.minecraft.client.Minecraft;

/**
 * Who will see a look if it is worn now, said before Wear is pressed (after it, {@link SyncNotice} says what happened).
 */
public final class Audience {
	private Audience() {
	}

	/**
	 * Which text says it, or null when not connected to a world (nothing to say).
	 *
	 * @param share   "share looks" is on; off keeps the look from the server, but not the refresh from Mojang
	 * @param channel does the server have the SkinSet channel
	 * @param relay   what the server's CAPS said about relaying looks (null: it did not say)
	 * @param refresh what the server's CAPS said about refreshing skins from Mojang (null: it did not say)
	 */
	static String key(boolean connected, boolean singleplayer, boolean published, boolean offlineAccount, boolean share, boolean channel,
			Boolean relay, Boolean refresh) {
		if (!connected) {
			return null;
		}
		if (singleplayer && !published) {
			return "skinset.audience.single";
		}
		if (offlineAccount) {
			// No skin at Mojang to change: only a server that relays looks can show it to anyone.
			return channel && share && !Boolean.FALSE.equals(relay) ? "skinset.audience.skinset_only" : "skinset.audience.only_you";
		}
		if (!channel) {
			return "skinset.audience.rejoin";
		}
		if (Boolean.TRUE.equals(refresh)) {
			// Asked for with APPLIED, which goes whatever "share looks" says; unshared, nobody sees it before that.
			return share ? "skinset.audience.everyone_soon" : "skinset.audience.everyone_wait";
		}
		if (!share) {
			return "skinset.audience.rejoin";
		}
		// No CAPS (yet, or an old server component) counts as a relay, as in the notice SyncNotice shows after Wear.
		return Boolean.FALSE.equals(relay) ? "skinset.audience.rejoin" : "skinset.audience.skinset_then_rejoin";
	}

	/** {@link #key} for the game as it is now. Render thread. */
	public static String current() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.getConnection() == null) {
			return null;
		}
		boolean singleplayer = mc.hasSingleplayerServer();
		Frames.Caps caps = LookSharing.serverCaps();
		return key(true, singleplayer, singleplayer && mc.getSingleplayerServer() != null && mc.getSingleplayerServer().isPublished(),
				OfflineMode.active(), Settings.get().shareLooks, LookSharing.serverHasChannel(),
				caps == null ? null : caps.relay(), caps == null ? null : caps.refresh());
	}
}
