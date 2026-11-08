package dev.skinset.gui;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * A small pop-up list opened by a right click. A screen owns one: it forwards clicks and Esc to it first, and draws it
 * last (on its own layer, so nothing is painted over it).
 */
final class ContextMenu {
	record Item(Component label, Runnable action) {
	}

	private static final int ROW = 16;

	private List<Item> items = List.of();
	private int x;
	private int y;
	private int w;

	boolean isOpen() {
		return !items.isEmpty();
	}

	void close() {
		items = List.of();
	}

	/** x, y, width, height of the open menu, or null. */
	int[] bounds() {
		return isOpen() ? new int[] { x, y, w, items.size() * ROW + 4 } : null;
	}

	/** Opens the menu at a point, moved inwards when it would run off the screen. */
	void open(Screen screen, Font font, int atX, int atY, List<Item> list) {
		if (list.isEmpty()) {
			return;
		}
		items = list;
		int widest = 0;
		for (Item item : list) {
			widest = Math.max(widest, font.width(item.label()));
		}
		w = Math.min(screen.width - 8, widest + 20);
		x = Math.max(4, Math.min(atX, screen.width - w - 4));
		y = Math.max(4, Math.min(atY, screen.height - list.size() * ROW - 8));
	}

	private int rowAt(double mx, double my) {
		if (mx < x || mx >= x + w || my < y + 2) {
			return -1;
		}
		int row = (int) ((my - y - 2) / ROW);
		return row < items.size() ? row : -1;
	}

	void render(GuiGraphicsExtractor g, Font font, int mouseX, int mouseY) {
		if (!isOpen()) {
			return;
		}
		g.nextStratum();
		int h = items.size() * ROW + 4;
		Ui.popup(g, x, y, w, h);
		int hover = rowAt(mouseX, mouseY);
		for (int i = 0; i < items.size(); i++) {
			int top = y + 2 + i * ROW;
			Ui.popupRow(g, x + 2, top, w - 4, ROW, i == hover, false);
			Ui.text(g, font, items.get(i).label(), x + 9, top + (ROW - 8) / 2, w - 14, i == hover ? Ui.TEXT : Ui.MUTED);
		}
	}

	/** Runs the clicked item; any click closes the menu. Returns true when the click was used up by the menu. */
	boolean mouseClicked(MouseButtonEvent event) {
		if (!isOpen()) {
			return false;
		}
		int row = rowAt(event.x(), event.y());
		List<Item> was = items;
		close();
		if (row >= 0 && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
			was.get(row).action().run();
		}
		return true;
	}

	boolean keyPressed(KeyEvent event) {
		if (isOpen() && event.key() == InputConstants.KEY_ESCAPE) {
			close();
			return true;
		}
		return false;
	}
}
