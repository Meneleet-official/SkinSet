package dev.skinset.client;

import com.mojang.blaze3d.platform.NativeImage;
import dev.skinset.cape.CapeTextures;
import dev.skinset.cape.OptifineCapes;
import dev.skinset.core.CapeStore;
import dev.skinset.core.PresetStore;
import dev.skinset.core.SkinPreset;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.io.ByteArrayInputStream;

/**
 * What the local player looks like on this machine right now, before (or without) Mojang confirming it.
 * It lives only for the running game: nothing here is written to disk, and a restart shows the account's real skin.
 * That is deliberate: the mod never silently re-applies an old choice at launch.
 */
public final class LocalAppearance {
	private static volatile SkinPreset skin;
	private static volatile String cape;
	/** The cape in {@link #cape} came with a look (not from the cape tab): the next look that keeps the cape drops it. */
	private static volatile boolean capeFromLook;
	private static Identifier skinId;
	private static String skinKey;

	private LocalAppearance() {
	}

	/** Show this look on the local player immediately. */
	public static void show(SkinPreset p) {
		skin = p;
		skinKey = null;
		if (p.cape != null) {
			cape = p.cape;
			capeFromLook = true;
		} else if (capeFromLook) {
			// "Keep the cape" keeps what the player chose, not the cape the look worn before this one brought along
			// (an OptiFine cape would otherwise stay on every look after it).
			cape = null;
			capeFromLook = false;
		}
	}

	/** Cape reference shown on the local player instead of the account cape; null = no override. */
	public static void setCape(String ref) {
		cape = ref;
		capeFromLook = false; // chosen by the player: it stays across looks that keep the cape
	}

	public static String capeRef() {
		return cape;
	}

	/** Drop the local override and show whatever the account has. */
	public static void clear() {
		skin = null;
		cape = null;
		capeFromLook = false;
		skinKey = null;
		if (skinId != null) {
			Minecraft.getInstance().getTextureManager().release(skinId);
			skinId = null;
		}
	}

	/** The look was deleted: stop showing it if it is the one on screen. */
	public static void forget(SkinPreset p) {
		if (skin != null && skin.id.equals(p.id)) {
			clear();
		}
	}

	public static SkinPreset skin() {
		return skin;
	}

	public static boolean overridesCape() {
		return cape != null;
	}

	/** Render thread. Texture of the overriding skin, or null if none (or unreadable). */
	public static Identifier skinTexture() {
		SkinPreset p = skin;
		if (p == null) {
			return null;
		}
		String key = p.id + "#" + p.revision(); // a look that followed its file to a new picture is loaded again
		if (key.equals(skinKey) && skinId != null) {
			return skinId;
		}
		try {
			byte[] png = PresetStore.get().read(p);
			try (NativeImage image = NativeImage.read(new ByteArrayInputStream(png))) {
				// A fresh id per load so an edited skin is never served from a stale texture.
				Identifier id = Identifier.fromNamespaceAndPath("skinset", "local_skin/" + p.id + "_" + System.nanoTime());
				NativeImage copy = new NativeImage(image.getWidth(), image.getHeight(), false);
				copy.copyFrom(image);
				Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(() -> id.toString(), copy));
				if (skinId != null) {
					Minecraft.getInstance().getTextureManager().release(skinId);
				}
				skinId = id;
				skinKey = key;
				return id;
			}
		} catch (Exception e) {
			skin = null;
			return null;
		}
	}

	private static Identifier knownId;
	private static String knownKey;

	/** The look this account wore last, as SkinSet knows it (the one marked as worn), or null. */
	public static SkinPreset knownLook() {
		PresetStore store = PresetStore.get();
		String id = store.appliedId();
		return id == null ? null : store.byId(id);
	}

	/**
	 * Render thread. A texture of a look from the library, for showing the account's skin before the game has it (its
	 * answer from Mojang can be slow, or never come); null if the picture cannot be read.
	 */
	public static Identifier knownTexture(SkinPreset p) {
		PresetStore store = PresetStore.get();
		String key = p.id + "@" + store.hashOf(p); // an edited skin is a new picture
		if (key.equals(knownKey) && knownId != null) {
			return knownId;
		}
		try (NativeImage image = NativeImage.read(new ByteArrayInputStream(store.read(p)))) {
			Identifier id = Identifier.fromNamespaceAndPath("skinset", "known_skin/" + p.id + "_" + System.nanoTime());
			NativeImage copy = new NativeImage(image.getWidth(), image.getHeight(), false);
			copy.copyFrom(image);
			Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(() -> id.toString(), copy));
			if (knownId != null) {
				Minecraft.getInstance().getTextureManager().release(knownId);
			}
			knownId = id;
			knownKey = key;
			return id;
		} catch (Exception e) {
			knownKey = key; // unreadable: not tried again every frame
			knownId = null;
			return null;
		}
	}

	/** Render thread. null means "no override texture": either no cape wanted or still loading. Check {@link #overridesCape()}. */
	public static CapeTextures.Tex capeTexture() {
		return capeTexture(cape);
	}

	/** Render thread. Resolves "local:ID" and "optifine:NICK" references to a texture; others give null. */
	public static CapeTextures.Tex capeTexture(String ref) {
		if (ref == null) {
			return null;
		}
		try {
			if (ref.startsWith("mojang:")) {
				if (OwnedCapes.state() == OwnedCapes.State.NOT_LOADED && !OfflineMode.active()) {
					// A look with an account cape worn from the wheel before any cape screen was opened: without the list
					// the game's cached (old) cape would be drawn instead of the chosen one.
					OwnedCapes.load(false);
				}
				OwnedCapes.Cape owned = OwnedCapes.byId(ref.substring(7));
				return owned == null ? null : owned.tex();
			}
			if (ref.startsWith("pack:")) {
				return PackCollections.capeTexture(ref);
			}
			if (ref.startsWith("local:")) {
				CapeStore.LocalCape c = CapeStore.get().byId(ref.substring(6));
				if (c == null) {
					return null;
				}
				String key = "local/" + c.id;
				CapeTextures.Tex cached = CapeTextures.get(key);
				if (cached != null || CapeTextures.failed(key)) {
					return cached;
				}
				try {
					return CapeTextures.register(key, CapeStore.get().read(c));
				} catch (Exception e) {
					CapeTextures.markFailed(key); // an unreadable cape is not decoded again every frame
					return null;
				}
			}
			// OptiFine, LabyMod, Cosmetica, MinecraftCapes: "prefix:name-or-uuid".
			dev.skinset.cape.CapeProviders.Provider provider = dev.skinset.cape.CapeProviders.Provider.ofRef(ref);
			if (provider != null) {
				return dev.skinset.cape.CapeProviders.get(provider, ref.substring(provider.prefix.length() + 1));
			}
		} catch (Exception ignored) {
		}
		return null;
	}
}
