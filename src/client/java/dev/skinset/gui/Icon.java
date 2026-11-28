package dev.skinset.gui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

/**
 * The mod's small pixel icons (textures/gui/icons). They are drawn in a colour of the caller's choosing, so the tabs
 * take the interface colour and the marks on a card all share one.
 */
enum Icon {
	/** Marked (picked for moving or deleting together). */
	CHECK("check", 7, 7),
	/** A favourite. */
	STAR("star", 7, 7),
	/** A look that follows a file. */
	EYE("eye", 7, 7),
	/** The same picture is in the library more than once. */
	DUPLICATE("duplicate", 7, 7),
	/** "Nothing here" (no cape). */
	CROSS("cross", 9, 9),
	LOOKS("looks", 9, 9),
	CAPE("cape", 9, 9),
	OUTFIT("outfit", 9, 9),
	OPTIONS("options", 9, 9),
	/** Everything (the first section of a list). */
	ALL("all", 7, 7),
	/** The quick-switch wheel (put a look on it, take it off). */
	WHEEL("wheel", 7, 7),
	/** What was worn lately. */
	RECENT("recent", 7, 7),
	/** Capes of the game itself. */
	MINECRAFT("minecraft", 7, 7),
	/** Capes from OptiFine. */
	OPTIFINE("optifine", 7, 7),
	/** A folder (the path inside one, the card that makes one). */
	FOLDER("folder", 9, 9),
	/** Everything else ("and more"). */
	MORE("more", 7, 7);

	final Identifier id;
	final int w;
	final int h;

	Icon(String name, int w, int h) {
		this.id = Identifier.fromNamespaceAndPath("skinset", "textures/gui/icons/" + name + ".png");
		this.w = w;
		this.h = h;
	}

	/** One pixel of the icon is one GUI pixel. {@code color} is ARGB. */
	void draw(GuiGraphicsExtractor g, int x, int y, int color) {
		draw(g, x, y, 1, color);
	}

	/** Each pixel of the icon is {@code scale} GUI pixels. */
	void draw(GuiGraphicsExtractor g, int x, int y, int scale, int color) {
		g.blit(RenderPipelines.GUI_TEXTURED, id, x, y, 0f, 0f, w * scale, h * scale, w, h, w, h, color);
	}
}
