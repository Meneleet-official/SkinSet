package dev.skinset.gui;

import com.mojang.blaze3d.platform.NativeImage;
import dev.skinset.core.PresetStore;
import dev.skinset.core.SkinPreset;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.ClientAsset;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;

import java.io.ByteArrayInputStream;
import java.util.HashMap;
import java.util.Map;

/** Registers preset PNGs as dynamic textures for previews and releases them when the screen closes. */
final class SkinTextures {
	private final PresetStore store;
	private final Map<String, Identifier> loaded = new HashMap<>();
	private final Map<String, Integer> revisions = new HashMap<>();
	/** "id#revision" of pictures that could not be read, so a new picture of the same look is tried. */
	private final java.util.Set<String> failed = new java.util.HashSet<>();

	SkinTextures(PresetStore store) {
		this.store = store;
	}

	/** Render thread only. Returns null if the PNG cannot be read. */
	Identifier textureOf(SkinPreset p) {
		Identifier id = loaded.get(p.id);
		if (id != null) {
			if (revisions.getOrDefault(p.id, 0) == p.revision()) {
				return id;
			}
			// The look took a new picture (its file was saved): the old texture goes, the new one has a name of its own.
			Minecraft.getInstance().getTextureManager().release(id);
			loaded.remove(p.id);
		}
		String failKey = p.id + "#" + p.revision();
		if (failed.contains(failKey)) {
			return null; // unreadable files are not retried every frame
		}
		try (NativeImage image = NativeImage.read(new ByteArrayInputStream(store.read(p)))) {
			Identifier key = Identifier.fromNamespaceAndPath("skinset", "preset/" + p.id + "_" + p.revision());
			// The texture takes ownership of its own copy of the pixels.
			NativeImage copy = new NativeImage(image.getWidth(), image.getHeight(), false);
			copy.copyFrom(image);
			Minecraft.getInstance().getTextureManager().register(key, new DynamicTexture(() -> key.toString(), copy));
			loaded.put(p.id, key);
			revisions.put(p.id, p.revision());
			return key;
		} catch (Exception e) {
			failed.add(failKey);
			return null;
		}
	}

	PlayerSkin skinOf(SkinPreset p) {
		Identifier id = textureOf(p);
		if (id == null) {
			return null;
		}
		ClientAsset.Texture body = new ClientAsset.ResourceTexture(id, id);
		return PlayerSkin.insecure(body, null, null, p.slim() ? PlayerModelType.SLIM : PlayerModelType.WIDE);
	}

	void forget(SkinPreset p) {
		failed.removeIf(k -> k.startsWith(p.id + "#"));
		revisions.remove(p.id);
		Identifier id = loaded.remove(p.id);
		if (id != null) {
			Minecraft.getInstance().getTextureManager().release(id);
		}
	}

	void releaseAll() {
		for (Identifier id : loaded.values()) {
			Minecraft.getInstance().getTextureManager().release(id);
		}
		loaded.clear();
	}
}
