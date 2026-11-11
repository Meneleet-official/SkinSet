package dev.skinset.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.function.Supplier;

/**
 * SkinSet's flat widget kit: translucent dark panels, flat buttons with a teal accent, text without shadow
 * (the same family as Sodium's options and Keyset). Colours are ARGB.
 */
final class Ui {
	static final int PANEL = 0x58000000;
	static final int PANEL_STRONG = 0x80000000;
	static final int BORDER = 0x40FFFFFF;
	static final int TEXT = 0xFFFFFFFF;
	static final int MUTED = 0xFFB2B7B5;
	static final int DIM = 0xFF7C8280;
	static final int RED = 0xFFFF8A8A;
	static final int CONTROL = 0x90000000;
	static final int HOVER = 0xE0000000;
	static final int ROW = 0x30000000;
	static final int ROW_ALT = 0x18000000;

	enum Style { ACTION, PRIMARY, TAB, QUIET, DANGER }

	/** Ready-made accents offered in the settings, besides the Locator Bar colour. */
	static final int[] PRESETS = { 0xFF94E4D3, 0xFF7FB8FF, 0xFFB79CFF, 0xFFFF8FC8, 0xFFFF7A7A, 0xFFFFB066, 0xFFFFE070, 0xFF8FE07A };

	private static String cachedSetting;
	private static int cachedAccent = PRESETS[0];

	/**
	 * The accent colour. By default it is the colour the Locator Bar gives this player (derived from the account UUID,
	 * the same formula as vanilla), otherwise the colour chosen in the settings ("#RRGGBB").
	 */
	static int accent() {
		String setting = dev.skinset.core.Settings.get().accent;
		// The Locator Bar colour belongs to the account, so a different account in use means working it out again.
		var user = Minecraft.getInstance().getUser();
		java.util.UUID who = user == null ? null : user.getProfileId();
		if (!java.util.Objects.equals(setting, cachedSetting) || !java.util.Objects.equals(who, cachedFor)) {
			cachedSetting = setting;
			cachedFor = who;
			cachedAccent = resolve(setting);
		}
		return cachedAccent;
	}

	private static java.util.UUID cachedFor;

	static int locatorColor() {
		var user = Minecraft.getInstance().getUser();
		if (user == null || user.getProfileId() == null) {
			return PRESETS[0];
		}
		return net.minecraft.util.ARGB.setBrightness(net.minecraft.util.ARGB.color(255, user.getProfileId().hashCode()), 0.9f);
	}

	static int resolve(String setting) {
		if (setting == null || setting.isEmpty() || "locator".equals(setting)) {
			return locatorColor();
		}
		try {
			return 0xFF000000 | Integer.parseInt(setting.replace("#", ""), 16);
		} catch (NumberFormatException e) {
			return locatorColor();
		}
	}

	/** Dark, translucent version of the accent for selected backgrounds. */
	static int selected() {
		int a = accent();
		int r = ((a >> 16) & 0xFF) / 5;
		int gr = ((a >> 8) & 0xFF) / 5;
		int b = (a & 0xFF) / 5;
		return 0xA0000000 | (r << 16) | (gr << 8) | b;
	}

	/** A row of colour swatches: the Locator Bar colour first, then the presets. Click one to use it. */
	static final class AccentPicker extends AbstractWidget {
		private static final int SIZE = 18;

		AccentPicker(int width) {
			super(0, 0, width, SIZE, Component.translatable("skinset.opt.accent"));
		}

		private int count() {
			return Math.min(PRESETS.length + 1, (getWidth() + 4) / (SIZE + 4));
		}

		private String settingAt(int i) {
			return i == 0 ? "locator" : String.format("#%06X", PRESETS[i - 1] & 0xFFFFFF);
		}

		@Override
		protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
			String current = dev.skinset.core.Settings.get().accent;
			Font font = Minecraft.getInstance().font;
			for (int i = 0; i < count(); i++) {
				int x = getX() + i * (SIZE + 4);
				int color = i == 0 ? locatorColor() : PRESETS[i - 1];
				boolean chosen = settingAt(i).equalsIgnoreCase(current == null ? "locator" : current);
				boolean hover = mouseX >= x && mouseX < x + SIZE && mouseY >= getY() && mouseY < getY() + SIZE;
				g.fill(x, getY(), x + SIZE, getY() + SIZE, color);
				g.outline(x, getY(), SIZE, SIZE, chosen ? TEXT : hover ? 0xC0FFFFFF : 0x40000000);
				if (i == 0) {
					// The Locator Bar swatch is marked, so it is clear it follows the account.
					g.text(font, "L", x + (SIZE - font.width("L")) / 2, getY() + 5, 0xFF000000, false);
				}
			}
		}

		@Override
		public void onClick(MouseButtonEvent event, boolean doubleClick) {
			int i = (int) ((event.x() - getX()) / (SIZE + 4));
			if (i >= 0 && i < count()) {
				dev.skinset.core.Settings s = dev.skinset.core.Settings.get();
				s.accent = settingAt(i);
				s.save();
			}
		}

		@Override
		protected void updateWidgetNarration(NarrationElementOutput output) {
			defaultButtonNarrationText(output);
		}
	}

	private Ui() {
	}

	/** A panel: translucent fill with a thin light line on top. */
	static void panel(GuiGraphicsExtractor g, int x, int y, int w, int h) {
		if (w <= 0 || h <= 0) {
			return;
		}
		g.fill(x, y, x + w, y + h, PANEL);
		g.fill(x, y, x + w, y + 1, BORDER);
	}

	/** The box (x, y, width, height) around two boxes, either of which may be null. */
	static int[] union(int[] a, int[] b) {
		if (a == null || b == null) {
			return a == null ? b : a;
		}
		int x0 = Math.min(a[0], b[0]);
		int y0 = Math.min(a[1], b[1]);
		int x1 = Math.max(a[0] + a[2], b[0] + b[2]);
		int y1 = Math.max(a[1] + a[3], b[1] + b[3]);
		return new int[] { x0, y0, x1 - x0, y1 - y0 };
	}

	/**
	 * Draws a screen's contents everywhere except inside {@code hole} (x, y, width, height; null = no hole), by drawing
	 * them four times, each clipped to one strip around it. A pop-up put in the hole then sees only the blurred
	 * background behind its glass, never the text and cards that were there. The game's own blur can only be applied
	 * once per frame, so it cannot be used for this.
	 */
	static void around(GuiGraphicsExtractor g, net.minecraft.client.gui.screens.Screen screen, int[] hole, Runnable draw) {
		if (hole == null) {
			draw.run();
			return;
		}
		int x0 = Math.max(0, hole[0]);
		int y0 = Math.max(0, hole[1]);
		int x1 = Math.min(screen.width, hole[0] + hole[2]);
		int y1 = Math.min(screen.height, hole[1] + hole[3]);
		int[][] strips = { { 0, 0, screen.width, y0 }, { 0, y1, screen.width, screen.height }, { 0, y0, x0, y1 }, { x1, y0, screen.width, y1 } };
		for (int[] r : strips) {
			if (r[2] > r[0] && r[3] > r[1]) {
				g.enableScissor(r[0], r[1], r[2], r[3]);
				draw.run();
				g.disableScissor();
			}
		}
	}

	/** The pop-up panel (context menu, drop-downs, tag suggestions): the same dark glass as the library cards, a light line on top. */
	static void popup(GuiGraphicsExtractor g, int x, int y, int w, int h) {
		g.fill(x, y, x + w, y + h, CONTROL); // the same glass as the buttons and the search box
		g.fill(x, y, x + w, y + 1, BORDER);
	}

	/** One row of a pop-up: hover lightens it, the chosen one gets the selected fill and the accent underline, like a tab. */
	static void popupRow(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean hover, boolean chosen) {
		if (chosen) {
			g.fill(x, y, x + w, y + h, selected());
			g.fill(x, y + h - 2, x + w, y + h, accent());
		} else {
			if (hover) {
				g.fill(x, y, x + w, y + h, HOVER);
			}
		}
	}

	/** A settings row with a slider: name on the left, the track in the middle, the value on the right. */
	static final class Slider extends AbstractWidget {
		private final int min;
		private final int max;
		private final java.util.function.IntSupplier get;
		private final java.util.function.IntConsumer set;
		private final java.util.function.IntFunction<Component> label;
		private final boolean alternate;
		private boolean dragging;

		Slider(int width, Component name, int min, int max, java.util.function.IntSupplier get, java.util.function.IntConsumer set,
				java.util.function.IntFunction<Component> label, boolean alternate) {
			super(0, 0, width, 20, name);
			this.min = min;
			this.max = max;
			this.get = get;
			this.set = set;
			this.label = label;
			this.alternate = alternate;
		}

		private int trackLeft() {
			return getX() + getWidth() / 2 - 8;
		}

		private int trackRight() {
			return getRight() - 62;
		}

		private void setFrom(double mouseX) {
			double ratio = (mouseX - trackLeft()) / Math.max(1, trackRight() - trackLeft());
			int value = min + (int) Math.round(Math.max(0, Math.min(1, ratio)) * (max - min));
			if (value != get.getAsInt()) {
				set.accept(value);
			}
		}

		@Override
		protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
			boolean hover = (isHoveredOrFocused() || dragging) && active;
			g.fill(getX(), getY(), getRight(), getBottom(), hover ? CONTROL : alternate ? ROW_ALT : ROW);
			Font font = Minecraft.getInstance().font;
			int textY = getY() + (getHeight() - 8) / 2;
			text(g, font, getMessage(), getX() + 6, textY, trackLeft() - getX() - 14, hover ? TEXT : MUTED);
			int left = trackLeft();
			int right = trackRight();
			int mid = getY() + getHeight() / 2;
			int value = get.getAsInt();
			int at = left + (right - left) * (value - min) / Math.max(1, max - min);
			g.fill(left, mid - 1, right, mid + 1, 0x60000000);
			g.fill(left, mid - 1, at, mid + 1, accent());
			for (int v = min; v <= max; v++) { // a small tick for every step
				int tx = left + (right - left) * (v - min) / Math.max(1, max - min);
				g.fill(tx, mid + 4, tx + 1, mid + 6, DIM);
			}
			g.fill(at - 2, mid - 6, at + 3, mid + 6, hover ? TEXT : accent());
			Component v = label.apply(value);
			g.text(font, v, getRight() - 6 - font.width(v), textY, accent(), false);
		}

		@Override
		public void onClick(MouseButtonEvent event, boolean doubleClick) {
			dragging = true;
			setFrom(event.x());
		}

		@Override
		public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
			if (dragging) {
				setFrom(event.x());
				return true;
			}
			return false;
		}

		@Override
		public boolean mouseReleased(MouseButtonEvent event) {
			boolean was = dragging;
			dragging = false;
			return was;
		}

		@Override
		protected void updateWidgetNarration(NarrationElementOutput output) {
			defaultButtonNarrationText(output);
		}
	}

	static String ellipsize(Font font, String s, int maxWidth) {
		if (font.width(s) <= maxWidth) {
			return s;
		}
		return font.plainSubstrByWidth(s, Math.max(1, maxWidth - font.width("…"))) + "…";
	}

	static void text(GuiGraphicsExtractor g, Font font, Component text, int x, int y, int maxWidth, int color) {
		g.text(font, ellipsize(font, text.getString(), maxWidth), x, y, color, false);
	}

	static void centered(GuiGraphicsExtractor g, Font font, Component text, int cx, int y, int maxWidth, int color) {
		String s = ellipsize(font, text.getString(), maxWidth);
		g.text(font, s, cx - font.width(s) / 2, y, color, false);
	}

	/** Word-wrapped, centred, no shadow; returns the y below the last line. */
	static int wrapped(GuiGraphicsExtractor g, Font font, Component text, int cx, int y, int width, int color, int maxLines) {
		var lines = font.split(text, width);
		for (int i = 0; i < Math.min(maxLines, lines.size()); i++) {
			g.text(font, lines.get(i), cx - font.width(lines.get(i)) / 2, y, color, false);
			y += 10;
		}
		return y;
	}

	/** A status: wrapped and centred, and when it does not fit it shows in full under the mouse ("..." says so where there is room). Returns the y below it. */
	static int status(GuiGraphicsExtractor g, Font font, Component text, int cx, int y, int width, int color, int maxLines, int mouseX, int mouseY) {
		if (font.split(text, width).size() <= maxLines) {
			return wrapped(g, font, text, cx, y, width, color, maxLines);
		}
		int below = wrapped(g, font, text, cx, y, width, color, maxLines >= 3 ? maxLines - 1 : maxLines);
		if (maxLines >= 3) {
			centered(g, font, Component.literal("..."), cx, below, width, color);
			below += 10;
		}
		if (mouseX >= cx - width / 2 && mouseX < cx + width / 2 && mouseY >= y && mouseY < below) {
			g.setTooltipForNextFrame(font, font.split(text, 220), mouseX, mouseY);
		}
		return below;
	}

	static FlatButton button(Component label, Style style, Button.OnPress onPress) {
		return new FlatButton(label, style, onPress);
	}

	/** Drop-in for {@code Button.builder} that makes flat buttons. */
	static Builder builder(Component label, Button.OnPress onPress) {
		return new Builder(label, onPress);
	}

	static final class Builder {
		private final FlatButton button;

		private Builder(Component label, Button.OnPress onPress) {
			button = new FlatButton(label, Style.ACTION, onPress);
		}

		Builder width(int w) {
			button.setWidth(w);
			return this;
		}

		Builder bounds(int x, int y, int w, int h) {
			button.setRectangle(w, h, x, y);
			return this;
		}

		FlatButton build() {
			return button;
		}
	}

	/** Flat button. PRIMARY carries an accent underline, TAB shows it only when selected. */
	static final class FlatButton extends Button {
		private final Style style;
		private boolean selected;

		FlatButton(Component label, Style style, OnPress onPress) {
			super(0, 0, 60, 20, label, onPress, DEFAULT_NARRATION);
			this.style = style;
		}

		void setSelected(boolean selected) {
			this.selected = selected;
		}

		@Override
		protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
			boolean hover = isHoveredOrFocused() && active;
			int x = getX();
			int y = getY();
			int w = getWidth();
			int h = getHeight();
			int fill = selected ? selected() : hover ? HOVER : CONTROL;
			if (!active) {
				fill = 0x40000000;
			}
			if (style != Style.QUIET || hover || selected) {
				g.fill(x, y, x + w, y + h, fill);
			}
			if (active && (selected || style == Style.PRIMARY)) {
				g.fill(x, y + h - 2, x + w, y + h, accent());
			}
			if (active && style == Style.DANGER && hover) {
				g.fill(x, y + h - 2, x + w, y + h, RED);
			}
			if (active && isFocused() && !isHovered()) {
				g.outline(x, y, w, h, 0x80FFFFFF);
			}
			Font font = Minecraft.getInstance().font;
			int color = !active ? 0x70FFFFFF : selected ? accent() : style == Style.TAB && !hover ? MUTED : TEXT;
			String label = ellipsize(font, getMessage().getString(), w - 8);
			g.text(font, label, x + (w - font.width(label)) / 2, y + (h - 8) / 2, color, false);
		}
	}

	/**
	 * One settings row in the Sodium manner: name on the left, current value on the right, click to change.
	 * Toggles show their state in the accent colour when on.
	 */
	static final class OptionRow extends AbstractWidget {
		private final Supplier<Component> value;
		private final Supplier<Boolean> on;
		private final Runnable onClick;
		private final boolean alternate;

		OptionRow(int width, Component name, Supplier<Component> value, Supplier<Boolean> on, Runnable onClick, boolean alternate) {
			super(0, 0, width, 20, name);
			this.value = value;
			this.on = on;
			this.onClick = onClick;
			this.alternate = alternate;
		}

		@Override
		protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
			boolean hover = isHoveredOrFocused() && active;
			g.fill(getX(), getY(), getRight(), getBottom(), hover ? CONTROL : alternate ? ROW_ALT : ROW);
			Font font = Minecraft.getInstance().font;
			int textY = getY() + (getHeight() - 8) / 2;
			Component v = value.get();
			int valueW = font.width(v) + 12;
			text(g, font, getMessage(), getX() + 6, textY, getWidth() - valueW - 12, !active ? DIM : hover ? TEXT : MUTED);
			Boolean state = active ? on.get() : null;
			int vx = getRight() - valueW - 4;
			if (state != null) {
				g.fill(vx, getY() + 4, vx + valueW, getBottom() - 4, state ? selected() : 0x60000000);
				g.fill(vx, getBottom() - 5, vx + valueW, getBottom() - 4, state ? accent() : DIM);
			}
			g.text(font, v, vx + 6, textY, !active ? DIM : state == null ? TEXT : state ? accent() : MUTED, false);
		}

		@Override
		public void onClick(MouseButtonEvent event, boolean doubleClick) {
			onClick.run();
		}

		@Override
		protected void updateWidgetNarration(NarrationElementOutput output) {
			defaultButtonNarrationText(output);
		}
	}

	/** Text field without the vanilla bevel: dark fill, a line underneath that turns teal while typing. */
	static final class FlatEditBox extends net.minecraft.client.gui.components.EditBox {
		FlatEditBox(Font font, int width, int height, Component message) {
			super(font, width, height, message);
			setBordered(false);
		}

		FlatEditBox(Font font, int x, int y, int width, int height, Component message) {
			super(font, x, y, width, height, message);
			setBordered(false);
		}

		@Override
		public void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
			g.fill(getX(), getY(), getRight(), getBottom(), CONTROL);
			g.fill(getX(), getBottom() - 1, getRight(), getBottom(), isFocused() ? accent() : BORDER);
			// Unbordered text sits at the top-left corner; nudge it to the middle of the field.
			g.pose().pushMatrix();
			g.pose().translate(4, (getHeight() - 8) / 2f);
			super.extractWidgetRenderState(g, mouseX, mouseY, partialTick);
			g.pose().popMatrix();
		}
	}

	/**
	 * A block of word-wrapped text with a fixed height of {@code rows} lines, so whatever follows it never moves or
	 * gets covered when the text changes length (a status that goes from one line to three).
	 */
	static final class TextBlock extends AbstractWidget {
		private final java.util.function.Supplier<Component> text;
		private final int rows;

		TextBlock(int width, int rows, java.util.function.Supplier<Component> text) {
			super(0, 0, width, rows * 10 + 2, Component.empty());
			this.text = text;
			this.rows = rows;
			active = false;
		}

		@Override
		protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
			Font font = Minecraft.getInstance().font;
			var lines = font.split(text.get(), getWidth() - 4);
			for (int i = 0; i < Math.min(rows, lines.size()); i++) {
				g.text(font, lines.get(i), getX() + 2, getY() + 1 + i * 10, MUTED, false);
			}
		}

		@Override
		protected void updateWidgetNarration(NarrationElementOutput output) {
		}
	}

	/** A dashed box that says where files can be dropped (the whole window takes them; this only shows it). */
	static final class DropZone extends AbstractWidget {
		DropZone(int width, int height, Component text) {
			super(0, 0, width, height, text);
			active = false;
		}

		@Override
		protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
			Font font = Minecraft.getInstance().font;
			g.fill(getX(), getY(), getRight(), getBottom(), ROW_ALT);
			int dash = 4;
			for (int x = getX(); x < getRight(); x += 2 * dash) {
				int end = Math.min(x + dash, getRight());
				g.fill(x, getY(), end, getY() + 1, BORDER);
				g.fill(x, getBottom() - 1, end, getBottom(), BORDER);
			}
			for (int y = getY(); y < getBottom(); y += 2 * dash) {
				int end = Math.min(y + dash, getBottom());
				g.fill(getX(), y, getX() + 1, end, BORDER);
				g.fill(getRight() - 1, y, getRight(), end, BORDER);
			}
			g.text(font, getMessage(), getX() + (getWidth() - font.width(getMessage())) / 2, getY() + (getHeight() - 8) / 2, MUTED, false);
		}

		@Override
		protected void updateWidgetNarration(NarrationElementOutput output) {
		}
	}

	/** A small accent heading for a group of settings. */
	static final class Heading extends AbstractWidget {
		Heading(int width, Component text) {
			super(0, 0, width, 16, text);
			active = false;
		}

		@Override
		protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
			Font font = Minecraft.getInstance().font;
			g.text(font, getMessage(), getX() + 2, getY() + 6, accent(), false);
		}

		@Override
		protected void updateWidgetNarration(NarrationElementOutput output) {
			defaultButtonNarrationText(output);
		}
	}
}
