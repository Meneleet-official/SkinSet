package dev.skinset.client;

import com.mojang.blaze3d.platform.NativeImage;
import dev.tr7zw.skinlayers.SkinUtil;
import dev.tr7zw.skinlayers.accessor.ModelPartInjector;
import dev.tr7zw.skinlayers.accessor.SkullSettings;
import dev.tr7zw.skinlayers.api.Mesh;
import dev.tr7zw.skinlayers.api.MeshHelper;
import dev.tr7zw.skinlayers.api.OffsetProvider;
import dev.tr7zw.skinlayers.api.SkinLayersAPI;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The part that talks to 3D Skin Layers' API (its classes are only loaded when the mod is there; see
 * {@link SkinLayers3D}). The boxes are the ones the mod itself makes for a player: same sizes, same texture corners,
 * same offsets, so a preview looks like the figure in the world.
 */
final class SkinLayers3DImpl {
	private record Meshes(Mesh head, Mesh torso, Mesh leftArm, Mesh rightArm, Mesh leftLeg, Mesh rightLeg) {
		static final Meshes NONE = new Meshes(null, null, null, null, null, null);
	}

	private static final Map<String, Meshes> CACHE = new LinkedHashMap<>(16, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Meshes> eldest) {
			return size() > 96;
		}
	};

	private SkinLayers3DImpl() {
	}

	/** True when the skin has layers to show. */
	static boolean has(Identifier texture, boolean slim) {
		return meshes(texture, slim) != Meshes.NONE;
	}

	/** Puts the meshes of a skin on the six layer parts; false (and the flat layers stay) when it has none. */
	static boolean inject(ModelPart hat, ModelPart jacket, ModelPart leftSleeve, ModelPart rightSleeve, ModelPart leftPants,
			ModelPart rightPants, Identifier texture, boolean slim) {
		Meshes m = meshes(texture, slim);
		if (m == Meshes.NONE) {
			clear(hat, jacket, leftSleeve, rightSleeve, leftPants, rightPants);
			return false;
		}
		set(hat, m.head(), OffsetProvider.HEAD);
		set(jacket, m.torso(), OffsetProvider.BODY);
		set(leftSleeve, m.leftArm(), slim ? OffsetProvider.LEFT_ARM_SLIM : OffsetProvider.LEFT_ARM);
		set(rightSleeve, m.rightArm(), slim ? OffsetProvider.RIGHT_ARM_SLIM : OffsetProvider.RIGHT_ARM);
		set(leftPants, m.leftLeg(), OffsetProvider.LEFT_LEG);
		set(rightPants, m.rightLeg(), OffsetProvider.RIGHT_LEG);
		return true;
	}

	static void clear(ModelPart... parts) {
		for (ModelPart part : parts) {
			set(part, null, null);
		}
	}

	private static void set(ModelPart part, Mesh mesh, OffsetProvider offset) {
		((ModelPartInjector) (Object) part).setInjectedMesh(mesh, offset); // the mod's mixin makes every ModelPart one
	}

	private static Meshes meshes(Identifier texture, boolean slim) {
		AbstractTexture tex = Minecraft.getInstance().getTextureManager().getTexture(texture);
		NativeImage pixels = tex instanceof DynamicTexture dynamic ? dynamic.getPixels() : null;
		// A dynamic texture gets new pixels when a skin is replaced: they are part of the key, so the boxes follow.
		String key = texture + (slim ? "#slim" : "#wide") + (pixels == null ? "" : "@" + System.identityHashCode(pixels));
		Meshes cached = CACHE.get(key);
		if (cached != null) {
			return cached;
		}
		Meshes built = build(texture, slim, pixels);
		CACHE.put(key, built);
		return built;
	}

	private static Meshes build(Identifier texture, boolean slim, NativeImage known) {
		NativeImage image = known;
		if (image == null) {
			// A texture from a resource pack (or the account's own skin): read it the way the mod itself does.
			try {
				image = SkinUtil.getTexture(texture, noSkull());
			} catch (RuntimeException e) {
				image = null;
			}
		}
		if (image == null || image.getWidth() != 64 || image.getHeight() != 64) {
			return Meshes.NONE; // HD skins are not supported by the mod either
		}
		MeshHelper helper = SkinLayersAPI.getMeshHelper();
		int arm = slim ? 3 : 4;
		return new Meshes(
				helper.create3DMesh(image, 8, 8, 8, 32, 0, false, 0.6f),
				helper.create3DMesh(image, 8, 12, 4, 16, 32, true, 0f),
				helper.create3DMesh(image, arm, 12, 4, 48, 48, true, -2f),
				helper.create3DMesh(image, arm, 12, 4, 40, 32, true, -2f),
				helper.create3DMesh(image, 4, 12, 4, 0, 48, true, 0f),
				helper.create3DMesh(image, 4, 12, 4, 0, 32, true, 0f));
	}

	/** The mod's texture lookup wants a skull record to report failures to; this one just ignores them. */
	private static SkullSettings noSkull() {
		return (SkullSettings) Proxy.newProxyInstance(SkullSettings.class.getClassLoader(), new Class<?>[] { SkullSettings.class },
				(proxy, method, args) -> {
					Class<?> type = method.getReturnType();
					return type == boolean.class ? Boolean.FALSE : null;
				});
	}
}
