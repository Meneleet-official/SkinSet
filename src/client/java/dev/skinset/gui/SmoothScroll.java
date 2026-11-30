package dev.skinset.gui;

import net.minecraft.client.gui.components.AbstractScrollArea;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.ScrollableLayout;

import java.util.function.Consumer;

/**
 * Eases the vanilla scroll area of a {@link ScrollableLayout} towards where the wheel pointed, the same way the card
 * grids glide: the wheel moves a target and the view follows it a little each frame. Dragging the scrollbar and
 * keyboard focus still work, because any outside change of the position becomes the new target.
 */
final class SmoothScroll {
	private static final double NOTCH = 54;

	private AbstractScrollArea area;
	private double target;
	private double last;
	private long at;

	/**
	 * Adds the layout's widgets to the screen and remembers the scroll area among them. Attached again (the screen was
	 * built anew: a resize, a dialog closed) the view stays where it was.
	 */
	void attach(ScrollableLayout layout, Consumer<AbstractWidget> add) {
		double keep = area == null ? 0 : target;
		area = null;
		at = 0;
		layout.visitWidgets(w -> {
			if (w instanceof AbstractScrollArea a) {
				area = a;
			}
			add.accept(w);
		});
		if (area != null) {
			area.setScrollAmount(keep);
			target = area.scrollAmount();
		} else {
			target = 0;
		}
		last = target;
	}

	/** The wheel turned over the screen; true when the area took it. */
	boolean wheel(double x, double y, double amount) {
		if (area == null || !area.isMouseOver(x, y)) {
			return false;
		}
		target = Math.max(0, Math.min(target - amount * NOTCH, area.maxScrollAmount()));
		return true;
	}

	/**
	 * A bar like the card grids', over the scroll area's own one (same place and size, so it is what gets dragged): a list
	 * that goes on below the edge says so. Call after the widgets are drawn.
	 */
	void drawBar(net.minecraft.client.gui.GuiGraphicsExtractor g) {
		if (area == null || area.maxScrollAmount() <= 0) {
			return;
		}
		int h = area.getHeight();
		int max = area.maxScrollAmount();
		int x = area.getRight() - CardGrid.BAR;
		int thumb = Math.min(Math.max(32, h * h / (h + max)), h - 8); // vanilla's thumb, which the drag goes by
		int y = area.scrollBarY(); // to the pixel where vanilla's is
		g.fill(x, area.getY(), x + CardGrid.BAR, area.getY() + h, 0x66000000);
		g.fill(x, y, x + CardGrid.BAR, y + thumb, 0xFFC0C0C0);
		g.fill(x + CardGrid.BAR - 1, y, x + CardGrid.BAR, y + thumb, 0xFF808080);
	}

	/** Call once per frame before drawing. */
	void update() {
		if (area == null) {
			return;
		}
		long now = System.nanoTime();
		double dt = at == 0 ? 0 : Math.min(0.1, (now - at) / 1e9);
		at = now;
		double current = area.scrollAmount();
		if (Math.abs(current - last) > 0.001) { // a slow drag moves by less than a pixel
			target = current; // moved by the scrollbar or by focus: follow it
		}
		target = Math.max(0, Math.min(target, area.maxScrollAmount()));
		current += (target - current) * (1 - Math.exp(-dt * 14));
		if (Math.abs(target - current) < 0.4) {
			current = target;
		}
		area.setScrollAmount(current);
		last = area.scrollAmount();
	}
}
