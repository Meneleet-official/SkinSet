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
 */
public final class LookSharing {
	/** How frames get to the server: the loader's own networking. */
	public interface Channel {
		/** True when the server we are connected to has the SkinSet channel. */
		boolean canSend();

		void send(byte[] frame);
	}

	private static volatile Channel channel;
	private static boolean helloSent;
	private static int ticks;
	/** Key of the look the server has now ("" = nothing shared, null = unknown: send again). */
	private static volatile String sentKey;
	private static volatile boolean busy;

	private LookSharing() {
	}

	public static void install(Channel loaderChannel) {
		channel = loaderChannel;
	}

	private static Channel channel() {
		return channel;
	}

	/** A frame the server sent; dropped unless the player allows sharing. */
	public static void received(byte[] frame) {
		if (Settings.get().shareLooks) {
			RemoteLooks.receive(frame);
		}
	}

	/** A new connection: the server knows nothing about us yet. */
	public static void onJoin() {
		helloSent = false;
		sentKey = null;
		busy = false;
	}

	public static void onDisconnect() {
		helloSent = false;
		sentKey = null;
		RemoteLooks.clear();
	}

	/**
	 * The account now has a new skin at Mojang: a server with the SkinSet plugin fetches it and shows it to everyone,
	 * also players without the mod. Render thread.
	 */
	public static void applied() {
		if (Settings.get().shareLooks && channel().canSend()) {
			channel().send(Frames.applied());
		}
	}

	/** Every client tick. Does nothing, cheaply, unless a SkinSet server is there and something changed. */
	public static void tick(Minecraft mc) {
		if (mc.player == null || !Settings.get().shareLooks || !channel().canSend()) {
			return;
		}
		if (!helloSent) {
			helloSent = true;
			Log.LOG.info("This server has SkinSet: your look is shared with its other players");
			channel().send(Frames.hello());
		}
		if (++ticks % 20 != 0 && sentKey != null) {
			return; // what is worn changes rarely: looked at once a second, not every tick
		}
		// The look put on in this game, or else the one the account wears (a restart forgets the first, not the second).
		SkinPreset worn = LocalAppearance.skin() != null ? LocalAppearance.skin() : LocalAppearance.knownLook();
		String wanted = worn == null ? "" : worn.id + "@" + PresetStore.get().hashOf(worn) + "|" + worn.model + "|" + LocalAppearance.capeRef();
		if (busy || wanted.equals(sentKey)) {
			return;
		}
		busy = true;
		String capeRef = LocalAppearance.capeRef();
		Net.run(() -> {
			try {
				Look look = worn == null ? null : build(worn, capeRef);
				if (look == null) {
					channel().send(Frames.stop());
				} else {
					channel().send(Frames.share(look));
				}
				sentKey = wanted;
			} catch (Exception e) {
				Log.LOG.debug("Could not send the look to the server: {}", e.toString());
				sentKey = wanted; // not tried again until the look changes
			} finally {
				busy = false;
			}
		});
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
