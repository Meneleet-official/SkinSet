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
	private final java.util.Set<String> failed = new java.util.HashSet<>();

	SkinTextures(PresetStore store) {
		this.store = store;
	}

	/** Render thread only. Returns null if the PNG cannot be read. */
	Identifier textureOf(SkinPreset p) {
		Identifier id = loaded.get(p.id);
		if (id != null) {
			return id;
		}
		if (failed.contains(p.id)) {
			return null; // unreadable files are not retried every frame
		}
		try (NativeImage image = NativeImage.read(new ByteArrayInputStream(store.read(p)))) {
			Identifier key = Identifier.fromNamespaceAndPath("skinset", "preset/" + p.id);
			// The texture takes ownership of its own copy of the pixels.
			NativeImage copy = new NativeImage(image.getWidth(), image.getHeight(), false);
			copy.copyFrom(image);
			Minecraft.getInstance().getTextureManager().register(key, new DynamicTexture(() -> key.toString(), copy));
			loaded.put(p.id, key);
			return key;
		} catch (Exception e) {
			failed.add(p.id);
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
		failed.remove(p.id);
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
