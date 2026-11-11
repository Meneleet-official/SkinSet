package dev.skinset.gui;

import net.minecraft.client.renderer.entity.state.EntityRenderState;

/**
 * Stands in for the Fabric build's Entity Model Features support (written against that mod's classes, which this build
 * cannot compile against). Attaching always fails, and the preview keeps its plain look.
 */
final class EmfPreviewEntity {
	private EmfPreviewEntity() {
	}

	static EmfPreviewEntity attach(EntityRenderState state) {
		throw new UnsupportedOperationException("Entity Model Features support is not part of the NeoForge build");
	}

	void update(float ageInTicks, float yaw, boolean sneaking, double lift) {
	}
}
