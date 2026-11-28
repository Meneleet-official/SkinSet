package dev.skinset.client;

import dev.skinset.core.Log;
import dev.skinset.protocol.Frames;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.network.chat.Component;

/**
 * Tells the player, honestly, who sees the new skin and when. Shown as a vanilla toast, so it works in the world, in
 * the quick switch and in every screen. It only informs: nothing here reconnects, kicks or asks to rejoin by itself.
 */
public final class SyncNotice {
	private static final String TITLE = "skinset.sync.title";
	private static final String NO_SERVER = "skinset.sync.no_server";
	private static final String RELAY_ONLY = "skinset.sync.relay_only";
	private static final String WAITING = "skinset.sync.waiting";
	private static final String SHOWN = "skinset.sync.shown";
	private static final String GAVE_UP = "skinset.sync.gave_up";
	private static final String NOT_POSSIBLE = "skinset.sync.not_possible";
	/** The old text, for a server that is too old to say what it can do. */
	private static final String OLD_SERVER = "skinset.toast.rejoin.server";

	/** One id, so a newer notice replaces the one still on screen instead of stacking. */
	private static final SystemToast.SystemToastId TOAST_ID = new SystemToast.SystemToastId();

	/** Set while the SkinSet screen is open: it says the same thing in its own status area, so no system toast on top. */
	private static volatile boolean screenOpen;

	private SyncNotice() {
	}

	/** The SkinSet screen tells whether it is showing the notice itself (then {@link #applied()} sends no toast). */
	public static void suppressWhileScreen(boolean open) {
		screenOpen = open;
	}

	/**
	 * Which text says it, or null for none.
	 *
	 * @param channel does the server have the SkinSet channel
	 * @param relay   what the server's CAPS said about relaying looks (null: it did not say)
	 * @param refresh what the server's CAPS said about refreshing skins from Mojang (null: it did not say)
	 */
	static String pick(boolean singleplayer, boolean channel, Boolean relay, Boolean refresh) {
		if (singleplayer) {
			return null;
		}
		if (!channel) {
			return NO_SERVER;
		}
		if (relay == null && refresh == null) {
			return OLD_SERVER;
		}
		if (Boolean.TRUE.equals(refresh)) {
			return WAITING;
		}
		return RELAY_ONLY;
	}

	/** The text for what the server reported about its attempt to show the new skin to everyone. */
	static String pick(Frames.Outcome outcome) {
		return switch (outcome) {
			case SHOWN -> SHOWN;
			case GAVE_UP -> GAVE_UP;
			case NOT_POSSIBLE -> NOT_POSSIBLE;
			case DISABLED -> RELAY_ONLY;
		};
	}

	/** Heading of a notice about a new skin. */
	public static Component appliedTitle() {
		return Component.translatable(TITLE);
	}

	/** The line under the heading; {@code status} is what the account sync reports and is used when there is nothing to add. */
	public static Component appliedDetail(Component status) {
		String key = currentKey();
		return key == null ? status : Component.translatable(key);
	}

	/** The skin has just reached the account. Tells the server (if it has SkinSet) and the player. Render thread. */
	public static void applied() {
		LookSharing.applied();
		String key = currentKey();
		if (key != null && !screenOpen) {
			show(key);
		}
	}

	/** How long after our own APPLIED a server's REFRESH answer is believed; later ones (or unasked ones) are dropped. */
	static final long REFRESH_WINDOW_MS = 60_000;

	static boolean withinRefreshWindow(long appliedAtMs, long nowMs) {
		return appliedAtMs > 0 && nowMs >= appliedAtMs && nowMs - appliedAtMs <= REFRESH_WINDOW_MS;
	}

	/** The server reported how showing the new skin to everyone ended. Render thread. */
	public static void refreshed(Frames.Outcome outcome) {
		if (!LookSharing.refreshExpected()) {
			Log.LOG.debug("Ignored a REFRESH ({}) nobody asked for", outcome);
			return;
		}
		Log.LOG.debug("The server reported {} for the new skin", outcome);
		Minecraft mc = Minecraft.getInstance();
		if (mc.hasSingleplayerServer()) {
			return;
		}
		if (outcome == Frames.Outcome.SHOWN) {
			mc.execute(LocalPlayerSkinRefresh::reset);
		}
		show(pick(outcome));
	}

	private static String currentKey() {
		Minecraft mc = Minecraft.getInstance();
		Frames.Caps caps = LookSharing.serverCaps();
		return pick(mc.hasSingleplayerServer(), LookSharing.serverHasChannel(),
				caps == null ? null : caps.relay(), caps == null ? null : caps.refresh());
	}

	private static void show(String key) {
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> SystemToast.addOrUpdate(mc.gui.toastManager(), TOAST_ID, appliedTitle(), Component.translatable(key)));
	}
}
