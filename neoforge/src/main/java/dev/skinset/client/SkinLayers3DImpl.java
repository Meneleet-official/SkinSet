package dev.skinset.client;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.resources.Identifier;

/**
 * Stands in for the Fabric build's 3D Skin Layers support, which is written against that mod's own API and cannot be
 * built here. {@link SkinLayers3D} only reaches this when the mod is loaded, and then gets "no meshes": plain flat layers.
 */
final class SkinLayers3DImpl {
	private SkinLayers3DImpl() {
	}

	static boolean has(Identifier texture, boolean slim) {
		return false;
	}

	static boolean inject(ModelPart hat, ModelPart jacket, ModelPart leftSleeve, ModelPart rightSleeve, ModelPart leftPants,
			ModelPart rightPants, Identifier texture, boolean slim) {
		return false;
	}

	static void clear(ModelPart... parts) {
	}
}
