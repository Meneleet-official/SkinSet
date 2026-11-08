package dev.skinset.gui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

/** Flat front view of a skin, built from its texture regions (base layer first, then the outer layer on top). */
final class Figure {
	private Figure() {
	}

	/** Front view of the skin built from its texture regions (base layer, then the overlay layer on top). */
	static void draw(GuiGraphicsExtractor g, Identifier tex, boolean slim, int ox, int oy, int s) {
		int aw = slim ? 3 : 4;
		int rightArmX = slim ? 1 : 0;
		part(g, tex, s, ox, oy, 4, 0, 8, 8, 8, 8);
		part(g, tex, s, ox, oy, 4, 0, 8, 8, 40, 8);
		part(g, tex, s, ox, oy, 4, 8, 8, 12, 20, 20);
		part(g, tex, s, ox, oy, 4, 8, 8, 12, 20, 36);
		part(g, tex, s, ox, oy, rightArmX, 8, aw, 12, 44, 20);
		part(g, tex, s, ox, oy, rightArmX, 8, aw, 12, 44, 36);
		part(g, tex, s, ox, oy, 12, 8, aw, 12, 36, 52);
		part(g, tex, s, ox, oy, 12, 8, aw, 12, 52, 52);
		part(g, tex, s, ox, oy, 4, 20, 4, 12, 4, 20);
		part(g, tex, s, ox, oy, 4, 20, 4, 12, 4, 36);
		part(g, tex, s, ox, oy, 8, 20, 4, 12, 20, 52);
		part(g, tex, s, ox, oy, 8, 20, 4, 12, 4, 52);
	}

	private static void part(GuiGraphicsExtractor g, Identifier tex, int s, int ox, int oy, int dx, int dy, int w, int h, int u, int v) {
		g.blit(RenderPipelines.GUI_TEXTURED, tex, ox + dx * s, oy + dy * s, u, v, w * s, h * s, w, h, 64, 64);
	}
}
