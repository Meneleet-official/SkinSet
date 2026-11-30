package dev.skinset.client;

import dev.skinset.core.Log;
import dev.skinset.core.Settings;
import dev.skinset.protocol.Frames;
import dev.skinset.refresh.RefreshJobs;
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
	/** Waiting for Mojang with "share looks" off: nobody sees the skin before the server has it. */
	private static final String WAITING_UNSHARED = "skinset.sync.waiting_unshared";
	private static final String SHOWN = "skinset.sync.shown";
	private static final String GAVE_UP = "skinset.sync.gave_up";
	private static final String NOT_POSSIBLE = "skinset.sync.not_possible";
	private static final String ONLY_YOU = "skinset.audience.only_you";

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
	 * Which text says it, or null for none. Agrees with {@link Audience} about "share looks" off.
	 *
	 * @param share   "share looks" is on; off keeps the look from the relay, but not the refresh from Mojang
	 * @param channel does the server have the SkinSet channel
	 * @param relay   what the server's CAPS said about relaying looks (null: it did not say)
	 * @param refresh what the server's CAPS said about refreshing skins from Mojang (null: it did not say)
	 */
	static String pick(boolean singleplayer, boolean share, boolean channel, Boolean relay, Boolean refresh) {
		if (singleplayer) {
			return null;
		}
		if (!channel) {
			return NO_SERVER;
		}
		if (!share) {
			return Boolean.TRUE.equals(refresh) ? WAITING_UNSHARED : NO_SERVER;
		}
		if (relay == null && refresh == null) {
			// No CAPS (yet, or an old server component): it relays looks; whether it refreshes from Mojang is not known.
			return RELAY_ONLY;
		}
		if (Boolean.TRUE.equals(refresh)) {
			return WAITING;
		}
		return Boolean.TRUE.equals(relay) ? RELAY_ONLY : NO_SERVER;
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

	/**
	 * {@link #pick(Frames.Outcome)}, without saying that SkinSet players see the skin when the look is not relayed to them
	 * ("share looks" is off, or the server does not relay).
	 */
	static String pick(Frames.Outcome outcome, boolean relayed) {
		if (relayed) {
			return pick(outcome);
		}
		return switch (outcome) {
			case SHOWN -> SHOWN;
			case GAVE_UP, DISABLED -> NO_SERVER;
			case NOT_POSSIBLE -> ONLY_YOU;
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

	/**
	 * The longest a server's REFRESH is waited for: every try of its schedule ({@link RefreshJobs}) slowed down to the
	 * wait after "too many requests", and a minute more for jitter, the shared request limit and slow answers.
	 */
	static final long AWAIT_CEILING_MS = awaitCeilingMs();

	/** Our own APPLIEDs that still wait for the server's REFRESH; unasked and late ones are dropped. */
	static final Awaiting AWAITING = new Awaiting();

	private static long awaitCeilingMs() {
		long seconds = 60;
		for (int wait : RefreshJobs.WAIT_SECONDS) {
			seconds += Math.max(wait, RefreshJobs.RATE_LIMITED_WAIT_SECONDS);
		}
		return seconds * 1000;
	}

	/**
	 * Counts the unanswered APPLIEDs: two quick Wears can get a REFRESH each. The server may also answer several with one
	 * (it merges them into one poll), so a count can be left over; it only lengthens the time in which a REFRESH is
	 * believed, up to the ceiling after the newest APPLIED (a merged poll starts its schedule over with that one).
	 */
	static final class Awaiting {
		private int unanswered;
		/** When (millis) the newest APPLIED went out. */
		private long newest;

		synchronized void sent(long nowMs) {
			if (!inTime(nowMs)) {
				unanswered = 0;
			}
			unanswered++;
			newest = nowMs;
		}

		synchronized void clear() {
			unanswered = 0;
		}

		/** A REFRESH came (every outcome is final): true if one was awaited and is in time. It answers one APPLIED. */
		synchronized boolean answered(long nowMs) {
			if (unanswered == 0 || !inTime(nowMs)) {
				unanswered = 0;
				return false;
			}
			unanswered--;
			return true;
		}

		private boolean inTime(long nowMs) {
			return nowMs >= newest && nowMs - newest <= AWAIT_CEILING_MS;
		}
	}

	/** The server reported how showing the new skin to everyone ended. Render thread. */
	public static void refreshed(Frames.Outcome outcome) {
		Minecraft mc = Minecraft.getInstance();
		if (outcome == Frames.Outcome.SHOWN) {
			mc.execute(LocalPlayerSkinRefresh::reset); // harmless when unasked: it only drops a cache
		}
		if (!AWAITING.answered(System.currentTimeMillis())) {
			Log.LOG.debug("Ignored a REFRESH ({}) nobody asked for", outcome);
			return;
		}
		Log.LOG.debug("The server reported {} for the new skin", outcome);
		if (mc.hasSingleplayerServer()) {
			return;
		}
		Frames.Caps caps = LookSharing.serverCaps();
		show(pick(outcome, Settings.get().shareLooks && (caps == null || caps.relay())));
	}

	private static String currentKey() {
		Minecraft mc = Minecraft.getInstance();
		Frames.Caps caps = LookSharing.serverCaps();
		return pick(mc.hasSingleplayerServer(), Settings.get().shareLooks, LookSharing.serverHasChannel(),
				caps == null ? null : caps.relay(), caps == null ? null : caps.refresh());
	}

	private static void show(String key) {
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> SystemToast.addOrUpdate(mc.gui.toastManager(), TOAST_ID, appliedTitle(), Component.translatable(key)));
	}
}
