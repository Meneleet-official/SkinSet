package dev.skinset.gui;

import dev.skinset.core.Platform;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * The player on the title screen and pause menu: drawn like in game (cape, layers, resource packs), looks at the
 * mouse with its head and body. The vanilla button under it opens SkinSet.
 */
public final class MenuPreview {
	private MenuPreview() {
	}

	/**
	 * where: "left", "right" or anything else for off. Puts the preview beside the main buttons and the button right
	 * under it, so both live in one place. Returns false when nothing was added (off, or no room).
	 */
	public static boolean add(Minecraft mc, Screen screen, String where, int width, int height) {
		boolean left = "left".equals(where);
		if (!left && !"right".equals(where)) {
			return false;
		}
		int h = Math.max(70, Math.min(130, height / 3));
		int w = h * 3 / 4;
		// Beside the column of main buttons (about 200 wide, centred), not at the screen edge. Narrow windows have no
		// room there; skip rather than overlap the buttons.
		int column = 204;
		int gap = 16;
		int bw = Math.max(w, 98);
		int slot = Math.max(w, bw);
		if (width / 2 - column / 2 - gap - slot < 4) {
			return false;
		}
		int slotX = left ? width / 2 - column / 2 - gap - slot : width / 2 + column / 2 + gap;
		LookPreview p = new LookPreview(w, h, 0f,
				() -> new LookPreview.Look(LookPreview.ownSkin(), LookPreview.currentLayers(), false))
				.followMouse();
		p.setX(slotX + (slot - w) / 2);
		// The button sits level with the lowest main button of the menu (whatever the GUI scale or window size made of
		// the layout), the player stands right above it. Without such a button: a quarter of the way down.
		int buttonY = height / 4 + 24 + h + 4;
		int lowest = -1;
		for (var w0 : Platform.widgets(screen)) {
			if (w0 instanceof Button && w0.getWidth() >= 90 && w0.getHeight() >= 18
					&& Math.abs(w0.getX() + w0.getWidth() / 2 - width / 2) < column + 56) {
				lowest = Math.max(lowest, w0.getY());
			}
		}
		if (lowest >= 0) {
			buttonY = lowest;
		}
		buttonY = Math.max(h + 8, Math.min(height - 24, buttonY));
		p.setY(buttonY - 4 - h);
		// Its own slot only: a pack's oversized player model must not draw over the main buttons or the button below.
		p.clipTo(slotX - gap / 2, Math.max(0, p.getY() - 8), slotX + slot + gap / 2, buttonY);
		Platform.widgets(screen).add(p);
		// A plain vanilla button, so it matches the menu and follows resource packs.
		Button open = Button.builder(Component.translatable("skinset.open"), b -> mc.setScreenAndShow(new SkinSetScreen(screen)))
				.bounds(slotX + (slot - bw) / 2, buttonY, bw, 20).build();
		Platform.widgets(screen).add(open);
		return true;
	}
}
