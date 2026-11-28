package dev.skinset.gui;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/**
 * Small plates that say what just happened: an icon, a short label, a thin edge in the colour of the outcome. A plate
 * slides in, stays a while and fades out; the words that did not fit are in a tooltip, so nothing is lost. A plate that
 * says something is still going on (syncing, a failed save) is {@link #pin pinned} every frame for as long as it is true.
 */
final class Toast {
	enum Kind {
		OK, INFO, WARN, ERROR;

		int color() {
			return switch (this) {
				case OK -> 0xFF8FE07A;
				case INFO -> Ui.accent() | 0xFF000000;
				case WARN -> Ui.WARN;
				case ERROR -> Ui.RED;
			};
		}

		/** Warnings and errors stay longer. */
		long hold() {
			return this == WARN || this == ERROR ? 5000 : 2500;
		}
	}

	static final int IN = 120;
	static final int OUT = 300;
	static final int ROW = 13;
	static final int STEP = 15;
	static final int MAX = 1; // one plate at a time: the newest (a pinned state wins), so nothing piles up over the mannequin

	private record Item(Icon icon, Component label, Component tip, Kind kind, long at) {
	}

	private final List<Item> items = new ArrayList<>();
	private final List<Item> pins = new ArrayList<>();
	/** Where the plates were drawn last frame: x0, y0, x1, y1. */
	private final List<int[]> rects = new ArrayList<>();

	void show(Kind kind, Icon icon, Component label) {
		show(kind, icon, label, null);
	}

	/** Shows a plate; one with the same label is replaced, so a repeated action does not pile up. */
	void show(Kind kind, Icon icon, Component label, Component tip) {
		items.removeIf(i -> i.label.getString().equals(label.getString()));
		items.add(new Item(icon, label, tip, kind, System.currentTimeMillis()));
		while (items.size() > 2 * MAX) {
			items.remove(0);
		}
	}

	/** Says something that is still true: call it every frame; the plate is gone as soon as the calls stop. */
	void pin(Kind kind, Icon icon, Component label, Component tip) {
		pins.add(new Item(icon, label, tip, kind, 0));
	}

	/** Plates drawn in the last frame (for tests). */
	List<int[]> bounds() {
		return rects;
	}

	/** Is there anything to show now? */
	boolean active() {
		long now = System.currentTimeMillis();
		return !pins.isEmpty() || items.stream().anyMatch(i -> now - i.at < IN + i.kind.hold() + OUT);
	}

	/** Draws the newest plate with its bottom row at {@code y}, older ones stacked above it, all centred on {@code cx}. */
	void render(GuiGraphicsExtractor g, Font font, int mouseX, int mouseY, int cx, int y, int maxWidth) {
		long now = System.currentTimeMillis();
		items.removeIf(i -> now - i.at >= IN + i.kind.hold() + OUT);
		rects.clear();
		List<Item> all = new ArrayList<>(items);
		all.addAll(pins);
		pins.clear();
		for (int n = 0; n < Math.min(MAX, all.size()); n++) {
			Item item = all.get(all.size() - 1 - n);
			long age = item.at == 0 ? IN + 1 : now - item.at;
			float a = 1f;
			int slide = 0;
			if (age < IN) {
				a = age / (float) IN;
				slide = Math.round((1f - a) * 5); // comes up from below
			} else if (age > IN + item.kind.hold() && item.at != 0) {
				a = 1f - (age - IN - item.kind.hold()) / (float) OUT;
			}
			int alpha = Math.max(0, Math.min(255, Math.round(a * 255)));
			if (alpha < 6) {
				continue;
			}
			String label = item.label.getString();
			int iconW = item.icon.w;
			int avail = Math.max(20, maxWidth - iconW - 16);
			boolean cut = font.width(label) > avail;
			if (cut) {
				label = font.plainSubstrByWidth(label, avail - font.width("…")).stripTrailing() + "…";
			}
			int w = iconW + 16 + font.width(label);
			int x0 = cx - w / 2;
			int y0 = y - n * STEP + slide;
			int x1 = x0 + w;
			int y1 = y0 + ROW;
			int edge = Ui.alpha(item.kind.color(), alpha);
			g.fill(x0, y0, x1, y1, Ui.alpha(0x101312, alpha * 0xE8 / 255));
			g.fill(x0, y0, x1, y0 + 1, edge);
			g.fill(x0, y1 - 1, x1, y1, edge);
			g.fill(x0, y0, x0 + 1, y1, edge);
			g.fill(x1 - 1, y0, x1, y1, edge);
			item.icon.draw(g, x0 + 5, y0 + (ROW - item.icon.h) / 2, edge);
			g.text(font, label, x0 + 5 + iconW + 5, y0 + (ROW - 8) / 2 + 1, Ui.alpha(Ui.TEXT, alpha), false);
			rects.add(new int[] { x0, y0, x1, y1 });
			Component tip = item.tip != null ? item.tip : cut ? item.label : null;
			if (tip != null && mouseX >= x0 && mouseX < x1 && mouseY >= y0 && mouseY < y1) {
				g.setTooltipForNextFrame(font, font.split(tip, 220), mouseX, mouseY);
			}
		}
	}
}
