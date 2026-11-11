package dev.skinset.cape;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** Registers cape PNGs as dynamic textures. Render thread only. */
public final class CapeTextures {
	public record Tex(Identifier id, int width, int height) {
	}

	private static final Map<String, Tex> REGISTERED = new HashMap<>();

	private CapeTextures() {
	}

	/** Already registered texture for this key, or null. Cheap; no I/O. */
	public static Tex get(String key) {
		return REGISTERED.get(key);
	}

	public static void release(String key) {
		Tex tex = REGISTERED.remove(key);
		if (tex != null) {
			Minecraft.getInstance().getTextureManager().release(tex.id());
		}
	}

	public static Tex register(String key, byte[] png) throws IOException {
		Tex existing = REGISTERED.get(key);
		if (existing != null) {
			return existing;
		}
		try (NativeImage image = NativeImage.read(new ByteArrayInputStream(png))) {
			Identifier id = Identifier.fromNamespaceAndPath("skinset", key);
			NativeImage copy = new NativeImage(image.getWidth(), image.getHeight(), false);
			copy.copyFrom(image);
			Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(() -> id.toString(), copy));
			Tex tex = new Tex(id, image.getWidth(), image.getHeight());
			REGISTERED.put(key, tex);
			return tex;
		}
	}
}
