package dev.skinset.client;

import com.mojang.blaze3d.platform.NativeImage;
import dev.skinset.cape.CapeTextures;
import dev.skinset.core.Log;
import dev.skinset.protocol.Frames;
import dev.skinset.protocol.Look;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.io.ByteArrayInputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The looks other players on this server have shared (see {@link LookSharing}), by player id. Shown instead of what
 * Mojang says, at once, and forgotten when the player leaves or the connection ends. Render thread only.
 */
public final class RemoteLooks {
	public record Entry(Identifier skin, boolean slim, CapeTextures.Tex cape, boolean hideCape, String key) {
	}

	/** More than any server holds; a server that sends more is not believed. */
	private static final int MAX_PLAYERS = 512;

	private static final Map<UUID, Entry> LOOKS = new HashMap<>();

	private RemoteLooks() {
	}

	/** Null when this player shared nothing. Cheap: called for every player every frame. */
	public static Entry get(UUID player) {
		return LOOKS.isEmpty() ? null : LOOKS.get(player);
	}

	/** Render thread. A frame the server sent. Bad frames are dropped: a server must not be able to crash the game. */
	public static void receive(byte[] frame) {
		receive(frame, true);
	}

	/**
	 * As {@link #receive(byte[])}; with {@code looks} false other players' looks are dropped, while the server's answers
	 * about this player's own skin (CAPS, REFRESH) are still handled.
	 */
	public static void receive(byte[] frame, boolean looks) {
		try {
			switch (Frames.fromServer(frame)) {
				case Frames.Remote remote -> {
					if (looks) {
						show(remote.who(), remote.look());
					}
				}
				case Frames.Gone gone -> {
					if (looks) {
						forget(gone.who());
					}
				}
				case Frames.Caps caps -> LookSharing.setServerCaps(caps);
				case Frames.Refresh refresh -> SyncNotice.refreshed(refresh.outcome());
				case Frames.Unknown unknown -> Log.LOG.debug("Ignored a server frame of type {} (a newer server)", unknown.type());
				default -> {
				}
			}
		} catch (Frames.BadFrame e) {
			Log.LOG.warn("Ignored an invalid look from the server: {}", e.getMessage());
		} catch (Exception e) {
			Log.LOG.warn("Could not show a look from the server: {}", e.toString());
		}
	}

	private static void show(UUID who, Look look) throws Exception {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player != null && mc.player.getUUID().equals(who)) {
			return; // your own look is yours; a server cannot change it
		}
		var user = mc.getUser();
		if (user != null && who.equals(user.getProfileId())) {
			return; // nor under the account's own id (an offline-mode server gives another one): our look never comes back from the server
		}
		String key = look.key();
		Entry old = LOOKS.get(who);
		if (old != null && old.key().equals(key)) {
			return;
		}
		if (old == null && LOOKS.size() >= MAX_PLAYERS) {
			return;
		}
		long stamp = System.nanoTime();
		Identifier skinId = Identifier.fromNamespaceAndPath("skinset", "remote_skin/" + who + "_" + stamp);
		// Both pictures are decoded before anything is registered: a bad one leaves the look shown now as it was.
		NativeImage copy;
		try (NativeImage image = NativeImage.read(new ByteArrayInputStream(look.skin()))) {
			copy = new NativeImage(image.getWidth(), image.getHeight(), false);
			copy.copyFrom(image);
		}
		if (look.cape() != null) {
			try (NativeImage ignored = NativeImage.read(new ByteArrayInputStream(look.cape()))) {
				// only checked here; CapeTextures reads it again when registering
			} catch (Exception e) {
				copy.close();
				throw e;
			}
		}
		mc.getTextureManager().register(skinId, new DynamicTexture(() -> skinId.toString(), copy));
		CapeTextures.Tex cape = null;
		if (look.cape() != null) {
			try {
				cape = CapeTextures.register("remote_cape/" + who + "_" + stamp, look.cape());
			} catch (Exception e) {
				mc.getTextureManager().release(skinId);
				throw e;
			}
		}
		LOOKS.put(who, new Entry(skinId, look.slim(), cape, look.hideCape(), key));
		if (old != null) {
			release(old);
		}
	}

	/** The textures of a look that is no longer shown. */
	private static void release(Entry e) {
		Minecraft.getInstance().getTextureManager().release(e.skin());
		if (e.cape() != null) {
			CapeTextures.release(e.cape().id().getPath()); // a cape's texture path is its key
		}
	}

	public static void forget(UUID who) {
		Entry old = LOOKS.remove(who);
		if (old != null) {
			release(old);
		}
	}

	/** The connection ended: every look from that server goes. */
	public static void clear() {
		for (UUID who : java.util.List.copyOf(LOOKS.keySet())) {
			forget(who);
		}
	}
}
