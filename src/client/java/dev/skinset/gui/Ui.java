package dev.skinset.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.KeyEvent;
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
	/** A notice that wants attention without being an error (a skin that may be wrong, a file that is in the library twice). */
	static final int WARN = 0xFFFFC857;

	/**
	 * Button looks. ACTION is a plain action, PRIMARY the main action of a place (accent underline), DANGER deletes (red
	 * underline under the mouse), QUIET has no fill until hovered, TAB is one choice of several: dim until it is the chosen
	 * one, then lit (selected fill, accent underline, accent text). That lit look is the one way the whole interface says
	 * "this is the one chosen": tabs, sections, segmented choices ({@link Choice}), pop-up rows and switched-on rows.
	 */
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
		private static final int STEP = SIZE + 4;
		/** The width that holds every swatch in one row. */
		static final int ONE_ROW = (PRESETS.length + 1) * STEP - 4;

		/** Every swatch is always there: a narrow picker wraps them onto more rows. */
		AccentPicker(int width) {
			super(0, 0, width, rows(width) * STEP - 4, Component.translatable("skinset.opt.accent"));
		}

		private static int perRow(int width) {
			return Math.max(1, Math.min(PRESETS.length + 1, (width + 4) / STEP));
		}

		private static int rows(int width) {
			return (PRESETS.length + perRow(width)) / perRow(width);
		}

		private int count() {
			return PRESETS.length + 1;
		}

		/** The swatch under a point, or -1. */
		private int swatchAt(double mouseX, double mouseY) {
			double dx = mouseX - getX();
			double dy = mouseY - getY();
			int perRow = perRow(getWidth());
			if (dx < 0 || dy < 0 || dx >= perRow * STEP || dx % STEP >= SIZE || dy % STEP >= SIZE) {
				return -1;
			}
			int i = (int) (dy / STEP) * perRow + (int) (dx / STEP);
			return i < count() ? i : -1;
		}

		/** The swatch the keys are on. */
		private int cursor = -1;

		private int chosenIndex() {
			String current = dev.skinset.core.Settings.get().accent;
			for (int i = 0; i < count(); i++) {
				if (settingAt(i).equalsIgnoreCase(current == null ? "locator" : current)) {
					return i;
				}
			}
			return 0;
		}

		private void choose(int i) {
			dev.skinset.core.Settings s = dev.skinset.core.Settings.get();
			s.accent = settingAt(i);
			s.save();
			cursor = i;
		}

		private String nameAt(int i) {
			return String.format("#%06X", (i == 0 ? locatorColor() : PRESETS[i - 1]) & 0xFFFFFF);
		}

		private String settingAt(int i) {
			return i == 0 ? "locator" : String.format("#%06X", PRESETS[i - 1] & 0xFFFFFF);
		}

		@Override
		protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
			String current = dev.skinset.core.Settings.get().accent;
			Font font = Minecraft.getInstance().font;
			int perRow = perRow(getWidth());
			int under = isHovered() ? swatchAt(mouseX, mouseY) : -1;
			for (int i = 0; i < count(); i++) {
				int x = getX() + i % perRow * STEP;
				int y = getY() + i / perRow * STEP;
				int color = i == 0 ? locatorColor() : PRESETS[i - 1];
				boolean chosen = settingAt(i).equalsIgnoreCase(current == null ? "locator" : current);
				g.fill(x, y, x + SIZE, y + SIZE, color);
				g.outline(x, y, SIZE, SIZE, chosen ? TEXT : i == under ? 0xC0FFFFFF : 0x40000000);
				if (i == 0) {
					// The Locator Bar swatch is marked, so it is clear it follows the account.
					g.text(font, "L", x + (SIZE - font.width("L")) / 2, y + 5, 0xFF000000, false);
				}
			}
			if (under == 0) {
				g.setTooltipForNextFrame(font, font.split(Component.translatable("skinset.accent.locator"), 220), mouseX, mouseY);
			}
		}

		@Override
		public void onClick(MouseButtonEvent event, boolean doubleClick) {
			int i = swatchAt(event.x(), event.y());
			if (i >= 0) {
				choose(i);
			}
		}

		/** Left and Right move to the next swatch and use it; Home and End jump to the ends. */
		@Override
		public boolean keyPressed(KeyEvent event) {
			if (!active || !visible) {
				return false;
			}
			int at = cursor >= 0 ? cursor : chosenIndex();
			if (event.isLeft()) {
				choose(Math.max(0, at - 1));
			} else if (event.isRight()) {
				choose(Math.min(count() - 1, at + 1));
			} else if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_HOME) {
				choose(0);
			} else if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_END) {
				choose(count() - 1);
			} else if (activates(event)) {
				choose(at);
			} else {
				return false;
			}
			return true;
		}

		@Override
		protected void updateWidgetNarration(NarrationElementOutput output) {
			output.add(NarratedElementType.TITLE, Component.translatable("skinset.narration.accent", nameAt(chosenIndex())));
			if (active) {
				output.add(NarratedElementType.USAGE, Component.translatable("skinset.narration.keys"));
			}
		}
	}

	private Ui() {
	}

	/** Says something now through the narrator (pop-ups and wheels are not widgets, so nothing else would). A no-op while it is off. */
	static void say(Component text) {
		Minecraft.getInstance().getNarrator().saySystemNow(text);
	}

	/** "Name, 3 of 7": an entry of a list for the narrator; {@code index} counts from 0. */
	static Component itemNarration(Component name, int index, int count) {
		return Component.translatable("skinset.narration.item", name, index + 1, count);
	}

	/** Enter, numpad Enter or Space: what activates a focused row. */
	static boolean activates(KeyEvent event) {
		return event.isSelection() || event.isConfirmation();
	}

	/** A key's name as the game shows it (translated, follows the layout). */
	static Component keyName(int keyCode) {
		return com.mojang.blaze3d.platform.InputConstants.Type.KEYBOARD.getOrCreate(keyCode).getDisplayName();
	}

	/** A mark that is there but off (the empty tick shown while looks are being marked). */
	static final int FAINT = 0x58FFFFFF;

	/** The colour with its brightness scaled (0 to 1), alpha kept. */
	static int dim(int argb, double factor) {
		int r = (int) (((argb >> 16) & 0xFF) * factor);
		int g = (int) (((argb >> 8) & 0xFF) * factor);
		int b = (int) ((argb & 0xFF) * factor);
		return (argb & 0xFF000000) | (r << 16) | (g << 8) | b;
	}

	/** The colour with another alpha (0 to 255). */
	static int alpha(int argb, int alpha) {
		return (alpha << 24) | (argb & 0x00FFFFFF);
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

		/** Ends before the widest value label, but always leaves the track 20 pixels to slide in. */
		private int trackRight() {
			Font font = Minecraft.getInstance().font;
			int valueW = Math.max(font.width(label.apply(min)), Math.max(font.width(label.apply(max)), font.width(label.apply(get.getAsInt()))));
			return Math.max(trackLeft() + 20, getRight() - 6 - valueW - 12);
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

		/** Left and Right change the value by one step, Home and End jump to the ends. */
		@Override
		public boolean keyPressed(KeyEvent event) {
			if (!active || !visible) {
				return false;
			}
			int value = get.getAsInt();
			int to;
			if (event.isLeft()) {
				to = value - 1;
			} else if (event.isRight()) {
				to = value + 1;
			} else if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_HOME) {
				to = min;
			} else if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_END) {
				to = max;
			} else {
				return false;
			}
			to = Math.max(min, Math.min(max, to));
			if (to != value) {
				set.accept(to);
			}
			return true;
		}

		@Override
		protected void updateWidgetNarration(NarrationElementOutput output) {
			output.add(NarratedElementType.TITLE, Component.translatable("skinset.narration.value", getMessage(), label.apply(get.getAsInt())));
			if (active) {
				output.add(NarratedElementType.USAGE, Component.translatable("narration.slider.usage.focused"));
			}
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

	/** Centred text without the shadow vanilla's {@code centeredText} adds (the whole kit draws text flat). */
	static void centeredText(GuiGraphicsExtractor g, Font font, Component text, int cx, int y, int color) {
		g.text(font, text, cx - font.width(text) / 2, y, color, false);
	}

	static void centeredText(GuiGraphicsExtractor g, Font font, String text, int cx, int y, int color) {
		g.text(font, text, cx - font.width(text) / 2, y, color, false);
	}

	static void centeredText(GuiGraphicsExtractor g, Font font, net.minecraft.util.FormattedCharSequence text, int cx, int y, int color) {
		g.text(font, text, cx - font.width(text) / 2, y, color, false);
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
		private Icon icon;
		private int iconColor;
		/** An icon in front of the label (the tabs): in the interface colour, brighter on the tab that is open. */
		private Icon lead;

		FlatButton(Component label, Style style, OnPress onPress) {
			super(0, 0, 60, 20, label, onPress, DEFAULT_NARRATION);
			this.style = style;
		}

		/** Shows an icon in place of the label (the label is still what a screen reader says). */
		void setIcon(Icon icon, int color) {
			this.icon = icon;
			iconColor = color;
		}

		private Icon badge;
		private int badgeColor;

		/** A small coloured icon before the label, drawn only when both fit; the button keeps its width. null takes it off. */
		void setBadge(Icon icon, int color) {
			badge = icon;
			badgeColor = color;
		}

		/** Puts an icon in front of the label; the button is made wide enough for both. */
		void setLead(Icon icon, Font font) {
			lead = icon;
			setWidth(font.width(getMessage()) + 16 + (icon == null ? 0 : icon.w + 5));
		}

		/** Only the lead icon, the label under the mouse (tabs in a narrow top bar). Call after {@link #setLead}. */
		private boolean leadOnly;

		void leadOnly() {
			if (lead == null) {
				return;
			}
			leadOnly = true;
			setWidth(lead.w + 12);
			setTooltip(net.minecraft.client.gui.components.Tooltip.create(getMessage()));
		}

		void setSelected(boolean selected) {
			this.selected = selected;
		}

		/** Whether it is lit is asked every frame, so it can never fall out of step with what it shows. */
		private java.util.function.BooleanSupplier selectedWhen;

		/** Lights the button whenever {@code when} says so (a choice that follows a setting); replaces {@link #setSelected}. */
		FlatButton selectedWhen(java.util.function.BooleanSupplier when) {
			selectedWhen = when;
			return this;
		}

		boolean isSelected() {
			return selectedWhen != null ? selectedWhen.getAsBoolean() : selected;
		}

		@Override
		protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
			boolean selected = isSelected();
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
			if (icon != null) {
				icon.draw(g, x + (w - icon.w) / 2, y + (h - icon.h) / 2, iconColor);
				return;
			}
			if (leadOnly) {
				lead.draw(g, x + (w - lead.w) / 2, y + (h - lead.h) / 2, !active ? 0x50FFFFFF : selected || hover ? accent() : dim(accent() | 0xFF000000, 0.7));
				return;
			}
			int color = !active ? 0x70FFFFFF : selected ? accent() : style == Style.TAB && !hover ? MUTED : TEXT;
			if (badge != null && lead == null) {
				int both = badge.w + 5 + font.width(getMessage());
				if (both <= w - 8) {
					int start = x + (w - both) / 2;
					badge.draw(g, start, y + (h - badge.h) / 2, badgeColor);
					g.text(font, getMessage().getString(), start + badge.w + 5, y + (h - 8) / 2, color, false);
					return;
				}
			}
			int room = w - 8 - (lead == null ? 0 : lead.w + 5);
			String label = ellipsize(font, getMessage().getString(), room);
			int textW = font.width(label);
			int total = textW + (lead == null ? 0 : lead.w + 5);
			int left = x + (w - total) / 2;
			if (lead != null) {
				lead.draw(g, left, y + (h - lead.h) / 2, !active ? 0x50FFFFFF : selected ? accent() : hover ? accent() : dim(accent() | 0xFF000000, 0.7));
				left += lead.w + 5;
			}
			g.text(font, label, left, y + (h - 8) / 2, color, false);
		}
	}

	/**
	 * One choice of a few, side by side (arm model, main hand, the catalog's model filter): TAB buttons {@link #GAP}
	 * apart that ask the setting which one is lit, so exactly one always is (unless the whole choice is switched off).
	 * Real buttons, so Tab, Enter and screen readers work as everywhere else.
	 */
	static final class Choice<T> {
		/** The same gap as between section tabs: the options read as one control, apart from action pairs (4). */
		static final int GAP = 2;

		private final java.util.List<T> values;
		private final java.util.List<FlatButton> buttons = new java.util.ArrayList<>();

		Choice(java.util.List<T> values, java.util.function.Function<T, Component> label, Supplier<T> current, java.util.function.Consumer<T> pick) {
			this.values = java.util.List.copyOf(values);
			for (T v : this.values) {
				buttons.add(new FlatButton(label.apply(v), Style.TAB, b -> pick.accept(v)).selectedWhen(() -> java.util.Objects.equals(current.get(), v)));
			}
		}

		java.util.List<FlatButton> buttons() {
			return buttons;
		}

		/** The button of one value. */
		FlatButton button(T value) {
			return buttons.get(values.indexOf(value));
		}

		void setActive(boolean active) {
			buttons.forEach(b -> b.active = active);
		}

		/** The narrowest width at which every label still fits: all options as wide as the widest. */
		int naturalWidth(Font font) {
			int widest = 0;
			for (FlatButton b : buttons) {
				widest = Math.max(widest, font.width(b.getMessage()) + 16);
			}
			return widest * buttons.size() + GAP * (buttons.size() - 1);
		}

		/** Places the options in the box (x, y, w, h), sharing its width equally (the last one takes what is left over). */
		Choice<T> layout(int x, int y, int w, int h) {
			int n = buttons.size();
			int each = (w - GAP * (n - 1)) / n;
			int bx = x;
			for (int i = 0; i < n; i++) {
				int bw = i == n - 1 ? x + w - bx : each;
				buttons.get(i).setRectangle(bw, h, bx, y);
				bx += bw + GAP;
			}
			return this;
		}

		/** Adds the options to a screen (after {@link #layout}). */
		Choice<T> addTo(java.util.function.Consumer<? super FlatButton> add) {
			buttons.forEach(add);
			return this;
		}

		/** The options in a row for a layout, {@code w} by {@code h} in all. */
		net.minecraft.client.gui.layouts.LinearLayout row(int w, int h) {
			layout(0, 0, w, h);
			net.minecraft.client.gui.layouts.LinearLayout row = net.minecraft.client.gui.layouts.LinearLayout.horizontal().spacing(GAP);
			buttons.forEach(row::addChild);
			return row;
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
			int nameRoom = getWidth() - valueW - 12;
			text(g, font, getMessage(), getX() + 6, textY, nameRoom, !active ? DIM : hover ? TEXT : MUTED);
			if (isHovered() && font.width(getMessage()) > nameRoom) {
				g.setTooltipForNextFrame(font, font.split(getMessage(), 220), mouseX, mouseY);
			}
			Boolean state = active ? on.get() : null;
			int vx = getRight() - valueW - 4;
			if (state != null) {
				// On is lit the way a chosen tab is (selected fill, accent underline, accent text); off is a plain dark pill.
				g.fill(vx, getY() + 3, vx + valueW, getBottom() - 3, state ? selected() : 0x60000000);
				if (state) {
					g.fill(vx, getBottom() - 5, vx + valueW, getBottom() - 3, accent());
				}
			}
			g.text(font, v, vx + 6, textY, !active ? DIM : state == null ? TEXT : state ? accent() : MUTED, false);
		}

		@Override
		public void onClick(MouseButtonEvent event, boolean doubleClick) {
			onClick.run();
		}

		/** Enter or Space does what a click does. */
		@Override
		public boolean keyPressed(KeyEvent event) {
			if (active && visible && activates(event)) {
				playDownSound(Minecraft.getInstance().getSoundManager());
				onClick.run();
				return true;
			}
			return false;
		}

		@Override
		protected void updateWidgetNarration(NarrationElementOutput output) {
			output.add(NarratedElementType.TITLE, Component.translatable("skinset.narration.value", getMessage(), value.get()));
			if (active) {
				output.add(NarratedElementType.USAGE, Component.translatable("narration.button.usage.focused"));
			}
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

		/** Where the text starts inside the field: a little padding, more when a search glass stands in front of it. */
		private int textLeft = 4;
		private boolean searchIcon;

		/** A small magnifying glass at the start of the field, so it reads as a search box even when empty. */
		FlatEditBox searchIcon() {
			searchIcon = true;
			textLeft = 18;
			return this;
		}

		/** The text keeps clear of both edges (vanilla lets unbordered text run to the very right edge). */
		@Override
		public int getInnerWidth() {
			return Math.max(1, getWidth() - textLeft - 4);
		}

		// The text is drawn shifted by textLeft, so clicks are shifted back before vanilla finds the letter under them.
		@Override
		public void onClick(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
			super.onClick(new net.minecraft.client.input.MouseButtonEvent(event.x() - textLeft, event.y(), event.buttonInfo()), doubleClick);
		}

		@Override
		protected void onDrag(net.minecraft.client.input.MouseButtonEvent event, double dragX, double dragY) {
			super.onDrag(new net.minecraft.client.input.MouseButtonEvent(event.x() - textLeft, event.y(), event.buttonInfo()), dragX, dragY);
		}

		@Override
		public void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
			g.fill(getX(), getY(), getRight(), getBottom(), CONTROL);
			g.fill(getX(), getBottom() - 1, getRight(), getBottom(), isFocused() ? accent() : BORDER);
			if (searchIcon) {
				drawGlass(g, getX() + 5, getY() + (getHeight() - 9) / 2, isFocused() ? accent() | 0xFF000000 : DIM);
			}
			// Unbordered text sits at the top-left corner; nudge it to the middle of the field.
			g.pose().pushMatrix();
			g.pose().translate(textLeft, (getHeight() - 8) / 2f);
			super.extractWidgetRenderState(g, mouseX, mouseY, partialTick);
			g.pose().popMatrix();
		}

		/** A 9x9 magnifying glass: a round lens and a handle towards the bottom right. */
		private static void drawGlass(GuiGraphicsExtractor g, int x, int y, int color) {
			g.fill(x + 1, y, x + 5, y + 1, color);
			g.fill(x + 1, y + 5, x + 5, y + 6, color);
			g.fill(x, y + 1, x + 1, y + 5, color);
			g.fill(x + 5, y + 1, x + 6, y + 5, color);
			for (int i = 0; i < 3; i++) {
				g.fill(x + 5 + i, y + 5 + i, x + 7 + i, y + 6 + i, color);
			}
		}
	}

	/**
	 * A block of word-wrapped text with a fixed height of {@code rows} lines, so whatever follows it never moves or
	 * gets covered when the text changes length (a status that goes from one line to three).
	 */
	static final class TextBlock extends AbstractWidget {
		private final java.util.function.Supplier<Component> text;
		private final int rows;

		/** How many lines a text takes at a width, at most {@code max}. */
		static int rows(Font font, Component text, int width, int max) {
			return Math.max(1, Math.min(max, font.split(text, width - 4).size()));
		}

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
			centered(g, font, getMessage(), getX() + getWidth() / 2, getY() + (getHeight() - 8) / 2, getWidth() - 8, MUTED); // cut short in a narrow box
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
			text(g, font, getMessage(), getX() + 2, getY() + 6, getWidth() - 2, accent()); // cut short in a narrow column
		}

		@Override
		protected void updateWidgetNarration(NarrationElementOutput output) {
			defaultButtonNarrationText(output);
		}
	}
}
