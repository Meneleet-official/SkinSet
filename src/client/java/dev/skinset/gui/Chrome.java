package dev.skinset.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.Consumer;

/**
 * Shared frame of every SkinSet screen: a top bar (title and tabs), a bottom bar (hint and buttons), and between them
 * the "stage" card with the big preview on the left and the library card on the right. Flat style, see {@link Ui}.
 */
final class Chrome {
	static final int HEADER = 28;
	static final int FOOTER = 28;
	static final int PAD = 8;
	static final int WHITE = Ui.TEXT;
	static final int MUTED = Ui.MUTED;
	static final int BAD = Ui.RED;

	private Chrome() {
	}

	static int contentTop() {
		return HEADER;
	}

	static int footerTop(Screen s) {
		return s.height - FOOTER;
	}

	/** Width of the left "stage" with the big preview. */
	static int stageWidth(Screen s) {
		return Math.max(140, Math.min(300, s.width * 30 / 100));
	}

	/** The tallest the big preview gets: it grows with the window, to this. */
	static final int PREVIEW_MAX = 280;

	/** Bars and cards. {@code panelX} is where the library card starts; 0 means one full-width card. */
	static void drawFrame(GuiGraphicsExtractor g, Screen s, int panelX) {
		int top = contentTop();
		int bottom = footerTop(s);
		g.fill(0, 0, s.width, HEADER, Ui.PANEL_STRONG);
		g.fill(0, HEADER - 1, s.width, HEADER, Ui.BORDER);
		g.fill(0, bottom, s.width, s.height, Ui.PANEL_STRONG);
		g.fill(0, bottom, s.width, bottom + 1, Ui.BORDER);
		if (panelX > 0) {
			Ui.panel(g, 4, top + 4, panelX - 6, bottom - top - 8);
			Ui.panel(g, panelX + 2, top + 4, s.width - panelX - 6, bottom - top - 8);
		} else {
			Ui.panel(g, 4, top + 4, s.width - 8, bottom - top - 8);
		}
		if (titleHiddenOn != s) {
			drawTitle(g, net.minecraft.client.Minecraft.getInstance().font);
		}
	}

	/** The screen whose top bar is too narrow for the word mark (its tabs start at the edge instead), see TabBar. */
	private static Screen titleHiddenOn;

	static void hideTitle(Screen s, boolean hide) {
		titleHiddenOn = hide ? s : null;
	}

	/** The SkinSet word mark at the left of the top bar; returns the x where tabs may start. */
	/** The action block at the bottom of a left stage panel: a soft strip with a thin line on top, so buttons sit in a place. */
	static void dock(GuiGraphicsExtractor g, int panelWidth, int top, int bottom) {
		g.fill(8, top, panelWidth - 8, bottom, 0x38000000);
		g.fill(8, top, panelWidth - 8, top + 1, 0x30FFFFFF);
	}

	static int drawTitle(GuiGraphicsExtractor g, Font font) {
		g.text(font, "SkinSet", PAD, (HEADER - 8) / 2, Ui.accent(), false);
		return titleEnd(font);
	}

	static int titleEnd(Font font) {
		return PAD + font.width("SkinSet") + 12;
	}

	static int buttonWidth(Font font, Component label) {
		return Math.max(44, font.width(label) + 20);
	}

	/**
	 * Lays out the bottom bar: {@code left} buttons from the left edge, {@code right} buttons flush right, all vertically
	 * centred. On a narrow window every button gives up the same share, so the two groups never overlap.
	 */
	static void footer(Screen s, Font font, List<Button> left, List<Button> right) {
		footer(s, font, left, right, 0);
	}

	/** The same, keeping {@code reserve} pixels free left of the right group (for a small button the screen puts there itself). */
	static void footer(Screen s, Font font, List<Button> left, List<Button> right, int reserve) {
		int y = footerTop(s) + (FOOTER - 20) / 2;
		List<Button> all = new java.util.ArrayList<>(left);
		all.addAll(right);
		int count = all.size();
		int[] width = new int[count];
		int sum = 0;
		for (int i = 0; i < count; i++) {
			width[i] = buttonWidth(font, all.get(i).getMessage());
			sum += width[i];
		}
		// A narrow window (320 px with five buttons): the widest buttons give up pixels first, so a short "Save" keeps its
		// whole word while a long label is cut; a cut label is still said in full under the mouse.
		int available = s.width - 2 * PAD - 4 * Math.max(0, count - 1) - 8 - reserve;
		while (count > 0 && sum > available) {
			int widest = 0;
			for (int i = 1; i < count; i++) {
				if (width[i] > width[widest]) {
					widest = i;
				}
			}
			if (width[widest] <= 30) {
				break;
			}
			int next = 30; // down to the next widest at most, so the buttons end up the same width before any is cut further
			for (int i = 0; i < count; i++) {
				if (i != widest && width[i] < width[widest]) {
					next = Math.max(next, width[i]);
				}
			}
			int cut = Math.max(1, Math.min(width[widest] - next, sum - available));
			width[widest] -= cut;
			sum -= cut;
		}
		for (int i = 0; i < count; i++) {
			Button b = all.get(i);
			b.setWidth(width[i]);
			if (width[i] < font.width(b.getMessage()) + 8) {
				b.setTooltip(net.minecraft.client.gui.components.Tooltip.create(b.getMessage()));
			}
		}
		int x = PAD;
		for (Button b : left) {
			b.setPosition(x, y);
			x += b.getWidth() + 4;
		}
		int rx = s.width - PAD;
		for (int i = right.size() - 1; i >= 0; i--) {
			Button b = right.get(i);
			rx -= b.getWidth();
			b.setPosition(rx, y);
			rx -= 4;
		}
	}

	/** The how-to line in the bottom bar: left-aligned between the buttons, on two lines when it does not fit on one. */
	static void hint(GuiGraphicsExtractor g, Font font, Screen s, Component text, int left, int right) {
		hint(g, font, s, text, left, right, Ui.DIM);
	}

	/** The same in another colour (a message that should be read, not a how-to). A colour in the text itself wins. */
	static void hint(GuiGraphicsExtractor g, Font font, Screen s, Component text, int left, int right, int color) {
		if (right - left < 40) {
			return; // no room between the buttons: a word or two would only be noise
		}
		var lines = font.split(text, Math.max(20, right - left));
		int n = Math.min(2, lines.size());
		int y = footerTop(s) + (FOOTER - n * 10 + 2) / 2;
		for (int i = 0; i < n; i++) {
			g.text(font, lines.get(i), left, y + i * 10, color, false);
		}
	}

	static Ui.FlatButton button(String key, Button.OnPress onPress, Consumer<Button> add) {
		return button(key, Ui.Style.ACTION, onPress, add);
	}

	static Ui.FlatButton button(String key, Ui.Style style, Button.OnPress onPress, Consumer<Button> add) {
		Ui.FlatButton b = Ui.button(Component.translatable(key), style, onPress);
		add.accept(b);
		return b;
	}

	/** Word-wrapped, centred text; returns the y below the last line. */
	static int centeredWrapped(GuiGraphicsExtractor g, Font font, Component text, int cx, int y, int width, int color, int maxLines) {
		return Ui.wrapped(g, font, text, cx, y, width, color, maxLines);
	}

	/** Width of the search box in the top bar. */
	private static final int SEARCH_W = 150;
	/** The narrowest the search box gets: the tabs give up their names (see TabBar) before it goes below this. */
	static final int SEARCH_MIN = 60;

	/**
	 * The search box every screen with a list has in the top bar: right of the tabs, one fixed size wide enough to read
	 * its hint (the short one when the long one does not fit), clear of the tabs and of the edge, with the glass in front.
	 */
	static Ui.FlatEditBox searchBox(Screen screen, Font font, int tabsEnd, Component fullHint, int maxLength) {
		int right = screen.width - PAD;
		int room = right - tabsEnd - 12;
		// Never wider than the room right of the tabs, so it never lies over them; with no room at all it is not shown.
		int w = Math.max(0, Math.min(Math.max(SEARCH_W, font.width(fullHint) + 24), room));
		Ui.FlatEditBox box = new Ui.FlatEditBox(font, right - w, 5, w, 18, fullHint).searchIcon();
		box.visible = w >= 24;
		Component hint = font.width(fullHint) <= w - 22 ? fullHint : Component.translatable("gui.recipebook.search_hint"); // vanilla's "Search...", translated everywhere
		box.setHint(hint.copy().withStyle(net.minecraft.ChatFormatting.DARK_GRAY));
		box.setMaxLength(maxLength);
		return box;
	}
}
