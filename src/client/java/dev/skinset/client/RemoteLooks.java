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
		try {
			switch (Frames.fromServer(frame)) {
				case Frames.Remote remote -> show(remote.who(), remote.look());
				case Frames.Gone gone -> forget(gone.who());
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
		String key = look.key();
		Entry old = LOOKS.get(who);
		if (old != null && old.key().equals(key)) {
			return;
		}
		if (old == null && LOOKS.size() >= MAX_PLAYERS) {
			return;
		}
		Identifier skinId = Identifier.fromNamespaceAndPath("skinset", "remote_skin/" + who + "_" + System.nanoTime());
		try (NativeImage image = NativeImage.read(new ByteArrayInputStream(look.skin()))) {
			NativeImage copy = new NativeImage(image.getWidth(), image.getHeight(), false);
			copy.copyFrom(image);
			mc.getTextureManager().register(skinId, new DynamicTexture(() -> skinId.toString(), copy));
		}
		CapeTextures.Tex cape = null;
		if (look.cape() != null) {
			String capeKey = "remote_cape/" + who;
			CapeTextures.release(capeKey);
			cape = CapeTextures.register(capeKey, look.cape());
		} else {
			CapeTextures.release("remote_cape/" + who);
		}
		LOOKS.put(who, new Entry(skinId, look.slim(), cape, look.hideCape(), key));
		if (old != null) {
			mc.getTextureManager().release(old.skin());
		}
	}

	public static void forget(UUID who) {
		Entry old = LOOKS.remove(who);
		if (old != null) {
			Minecraft.getInstance().getTextureManager().release(old.skin());
			CapeTextures.release("remote_cape/" + who);
		}
	}

	/** The connection ended: every look from that server goes. */
	public static void clear() {
		for (UUID who : java.util.List.copyOf(LOOKS.keySet())) {
			forget(who);
		}
	}
}
