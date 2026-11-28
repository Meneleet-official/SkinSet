package dev.skinset.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * The row of sections above a list, one look on every screen that has one (looks, capes, catalog): flat tabs of the
 * same height and spacing, the open one lit, starting at the left edge of the list, with the list
 * {@link #BELOW} under the row. A choice that narrows the list further (the arm model in the catalog) stands at the
 * right end of the same row as a {@link Ui.Choice}, behind a divider, with one option always lit.
 */
final class SectionBar {
	/** Height of a tab. */
	static final int HEIGHT = 18;
	/** Space between two tabs, and between two rows when the tabs wrap. */
	private static final int GAP = 2;
	/** Space between the row and the list under it. */
	static final int BELOW = 6;
	/** The widest a tab gets (a long section name is cut). */
	private static final int MAX_WIDTH = 150;

	/** One section: its name, an optional icon in front of it, whether it is open, and what choosing it does. */
	record Item(Component label, Icon icon, boolean selected, Runnable pick) {
		Item(Component label, boolean selected, Runnable pick) {
			this(label, null, selected, pick);
		}
	}

	/** The tabs made, and where they ended: the left edge of the first, the right edge of the last, the bottom of the last row. */
	record Row(List<Ui.FlatButton> buttons, int left, int right, int bottom) {
	}

	private SectionBar() {
	}

	private static Ui.FlatButton tab(Item item, Font font) {
		Ui.FlatButton b = Ui.button(item.label(), Ui.Style.TAB, btn -> item.pick().run());
		b.setLead(item.icon(), font); // also the width: the name, the icon and the padding
		b.setWidth(Math.min(MAX_WIDTH, b.getWidth()));
		b.setSelected(item.selected());
		return b;
	}

	/** Tabs from {@code x} rightwards; when they reach {@code maxRight} they go on in a row below. */
	static Row add(Consumer<AbstractWidget> add, int x, int y, int maxRight, List<Item> items) {
		Font font = Minecraft.getInstance().font;
		List<Ui.FlatButton> made = new ArrayList<>();
		int tx = x;
		int ty = y;
		int right = x;
		for (Item item : items) {
			Ui.FlatButton b = tab(item, font);
			if (tx + b.getWidth() > maxRight && tx > x) {
				tx = x;
				ty += HEIGHT + GAP;
			}
			b.setRectangle(b.getWidth(), HEIGHT, tx, ty);
			add.accept(b);
			made.add(b);
			tx += b.getWidth() + GAP;
			right = Math.max(right, tx - GAP);
		}
		return new Row(made, x, right, ty + HEIGHT);
	}

	/** How wide the tabs are in one row, without wrapping (to know whether something else still fits beside them). */
	static int naturalWidth(List<Item> items) {
		Font font = Minecraft.getInstance().font;
		int w = 0;
		for (Item item : items) {
			w += tab(item, font).getWidth() + GAP;
		}
		return Math.max(0, w - GAP);
	}
}
