package dev.skinset.client;

import dev.skinset.core.CapeImages;
import dev.skinset.core.CapeStore;
import dev.skinset.core.Log;
import dev.skinset.core.Net;
import dev.skinset.core.PresetStore;
import dev.skinset.core.Settings;
import dev.skinset.core.SkinImages;
import dev.skinset.core.SkinPreset;
import dev.skinset.protocol.Frames;
import dev.skinset.protocol.Look;
import net.minecraft.client.Minecraft;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;

/**
 * Tells a server that has SkinSet (or the SkinSet plugin) what this player wears, so the other players see it at once,
 * without waiting for Mojang. Only the look worn in this game is sent (the skin picture, its model and a small cape),
 * and only to a server that announces the channel; a server without SkinSet is never sent anything.
 * <p>
 * With "share looks" off no look is sent and other players' looks are dropped. The frames about this player's own
 * account skin still go (HELLO, APPLIED, SIGNED_TEXTURES), and STOP takes back a look shared before.
 */
public final class LookSharing {
	/** How frames get to the server: the loader's own networking. */
	public interface Channel {
		/** True when the server we are connected to has the SkinSet channel. */
		boolean canSend();

		void send(byte[] frame);
	}

	private static volatile Channel channel;
	/** When to say HELLO on this connection. Render thread. */
	private static final Greeting GREETING = new Greeting();
	private static int ticks;
	/** Key of the look the server has now ("" = nothing shared, null = unknown: send again). */
	private static volatile String sentKey;
	private static volatile boolean busy;
	/** Counts connections: a background send that began in an earlier one must not reach, or mark, the current one. */
	private static volatile int epoch;
	/** What the server said it can do (null: an old server, or it has not answered yet). */
	private static volatile Frames.Caps serverCaps;
	static final int HELLO_RETRY_TICKS = 100;
	static final int HELLO_MAX_TRIES = 3;

	private LookSharing() {
	}

	/** What the server announced with CAPS, or null. */
	public static Frames.Caps serverCaps() {
		return serverCaps;
	}

	static void setServerCaps(Frames.Caps caps) {
		serverCaps = caps;
	}

	public static void install(Channel loaderChannel) {
		channel = loaderChannel;
	}

	private static final Channel NONE = new Channel() {
		@Override
		public boolean canSend() {
			return false;
		}

		@Override
		public void send(byte[] frame) {
		}
	};

	/** Never null: before {@link #install} there is simply nothing to send to. */
	private static Channel channel() {
		Channel c = channel;
		return c == null ? NONE : c;
	}

	/** Does the server we are on have the SkinSet channel (a plugin there that can relay and refresh)? */
	public static boolean serverHasChannel() {
		return channel().canSend();
	}

	/** A frame the server sent; dropped unless the player allows sharing. */
	public static void received(byte[] frame) {
		// Answers about our own skin (CAPS, REFRESH) are handled whatever the setting; only other players' looks need it.
		RemoteLooks.receive(frame, Settings.get().shareLooks);
	}

	/** A new connection: the server knows nothing about us yet. */
	public static void onJoin() {
		reset();
	}

	public static void onDisconnect() {
		reset();
		RemoteLooks.clear();
	}

	private static void reset() {
		epoch++;
		SessionRefresh.cancel();
		GREETING.reset();
		sentKey = null;
		serverCaps = null;
		SyncNotice.AWAITING.clear();
		busy = false;
	}

	/**
	 * The account now has a new skin at Mojang: a server with the SkinSet plugin fetches it and shows it to everyone,
	 * also players without the mod. Render thread.
	 */
	public static void applied() {
		if (channel().canSend()) { // carries no data: the server only learns that the account's skin changed (it is public at Mojang anyway)
			SyncNotice.AWAITING.sent(System.currentTimeMillis());
			channel().send(Frames.applied());
		}
		SessionRefresh.begin();
	}

	/** Counts connections (for background work that must not outlive one). */
	static int epoch() {
		return epoch;
	}

	/**
	 * Our own signed profile, fetched from Mojang by this client: lets the server skip its own (rate limited) fetch. Only the
	 * public profile goes, so it does not depend on "share looks"; only to a server that said it takes it. Render thread.
	 */
	static boolean sendSigned(int forEpoch, String value, String signature) {
		Frames.Caps caps = serverCaps;
		if (forEpoch == epoch && caps != null && caps.signed() && channel().canSend()) {
			channel().send(Frames.signedTextures(value, signature));
			return true;
		}
		return false;
	}

	/** Every client tick. Does nothing, cheaply, unless a SkinSet server is there and something changed. */
	public static void tick(Minecraft mc) {
		ticks++;
		boolean share = Settings.get().shareLooks;
		boolean connected = mc.player != null && channel().canSend();
		// Whatever the setting: the server answers with CAPS, which our own skin's refresh needs.
		if (GREETING.due(connected, share, serverCaps != null, ticks)) {
			if (GREETING.tries == 1) {
				Log.LOG.info(share ? "This server has SkinSet: your look is shared with its other players"
						: "This server has SkinSet: sharing looks is off, so your look is not sent to it");
			}
			channel().send(Frames.hello());
		}
		if (!share) {
			// Sharing was switched off: the server stops showing the look it has, instead of keeping it until we leave.
			String had = sentKey;
			if (had != null && !had.isEmpty() && !busy && channel().canSend()) {
				channel().send(Frames.stop());
				sentKey = "";
			}
			return;
		}
		if (!connected) {
			return;
		}
		if (ticks % 20 != 0 && sentKey != null) {
			return; // what is worn changes rarely: looked at once a second, not every tick
		}
		// The look put on in this game, or else the one the account wears (a restart forgets the first, not the second).
		SkinPreset worn = LocalAppearance.skin() != null ? LocalAppearance.skin() : LocalAppearance.knownLook();
		if (worn != null && AppearanceService.stale(worn)) {
			return; // its file changed after it went to the account: servers get it when Wear is pressed, not before
		}
		String wanted = worn == null ? "" : worn.id + "@" + PresetStore.get().hashOf(worn) + "|" + worn.model + "|" + LocalAppearance.capeRef();
		if (busy || wanted.equals(sentKey)) {
			return;
		}
		busy = true;
		String capeRef = LocalAppearance.capeRef();
		int myEpoch = epoch;
		Net.run(() -> {
			try {
				Look look = worn == null ? null : build(worn, capeRef);
				if (myEpoch != epoch || !Settings.get().shareLooks) {
					return; // the connection changed, or sharing was switched off, while the picture was prepared: not sent
				}
				if (look == null) {
					channel().send(Frames.stop());
				} else {
					channel().send(Frames.share(look));
				}
				if (myEpoch == epoch) {
					sentKey = wanted;
				}
			} catch (Exception e) {
				Log.LOG.debug("Could not send the look to the server: {}", e.toString());
				if (myEpoch == epoch) {
					sentKey = wanted; // not tried again until the look changes
				}
			} finally {
				if (myEpoch == epoch) {
					busy = false; // a new connection has already cleared it
				}
			}
		});
	}

	/**
	 * HELLO goes once per connection, again while no CAPS came, and each time sharing is switched back on: the other
	 * players' looks were dropped while it was off, and the server sends them all again to a repeated HELLO.
	 */
	static final class Greeting {
		private boolean sent;
		/** Sharing has been off since the last HELLO (or that HELLO went while it was off). */
		private boolean missedLooks;
		private int tries;
		private long at;

		void reset() {
			sent = false;
			missedLooks = false;
			tries = 0;
		}

		/**
		 * Asked every tick; true when a HELLO is to be sent now.
		 *
		 * @param connected in a game on a server with the channel
		 * @param answered  CAPS came
		 */
		boolean due(boolean connected, boolean share, boolean answered, long tick) {
			missedLooks |= sent && !share;
			if (!connected) {
				return false;
			}
			if (!sent || share && missedLooks) {
				sent = true;
				missedLooks = !share;
				tries = 1;
			} else if (!answered && tries < HELLO_MAX_TRIES && tick - at >= HELLO_RETRY_TICKS) {
				tries++; // the first HELLO may have come before the server was ready; an old server never answers, hence the limit
			} else {
				return false;
			}
			at = tick;
			return true;
		}
	}

	/** The look as it goes on the wire, or null when it cannot be shared (too big or not a 64x64 skin). */
	public static Look build(SkinPreset worn, String capeRef) throws Exception {
		byte[] skin = canonical(PresetStore.get().read(worn));
		byte[] cape = null;
		boolean hide = SkinPreset.NO_CAPE.equals(capeRef);
		if (capeRef != null && capeRef.startsWith("local:")) {
			CapeStore.LocalCape local = CapeStore.get().byId(capeRef.substring(6));
			if (local != null) {
				byte[] padded = CapeImages.padToCapeCanvas(CapeStore.get().read(local));
				byte[] small = canonical(padded);
				if (Look.problem(skin, small) == null) {
					cape = small;
				}
			}
		}
		Look look = new Look(skin, "slim".equals(worn.model), cape, hide);
		if (look.problem() != null && cape != null) {
			look = new Look(skin, look.slim(), null, hide);
		}
		return look.problem() == null ? look : null;
	}

	/** The picture re-encoded: no metadata, one compact form, so it fits the limit whatever program made it. */
	private static byte[] canonical(byte[] png) throws Exception {
		BufferedImage image = SkinImages.decode(png, 1024L * 1024, "skinset.error.too_large");
		if (image == null) {
			return png;
		}
		BufferedImage argb = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_ARGB);
		argb.getGraphics().drawImage(image, 0, 0, null);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(argb, "png", out);
		return out.toByteArray();
	}
}
