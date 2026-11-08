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
		return Math.max(140, Math.min(230, s.width * 32 / 100));
	}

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
		drawTitle(g, net.minecraft.client.Minecraft.getInstance().font);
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
		int y = footerTop(s) + (FOOTER - 20) / 2;
		int count = left.size() + right.size();
		int natural = 0;
		for (Button b : left) {
			natural += buttonWidth(font, b.getMessage());
		}
		for (Button b : right) {
			natural += buttonWidth(font, b.getMessage());
		}
		int available = s.width - 2 * PAD - 4 * Math.max(0, count - 1) - 8;
		int shrink = count > 0 && natural > available ? (natural - available + count - 1) / count : 0;
		int x = PAD;
		for (Button b : left) {
			b.setWidth(Math.max(30, buttonWidth(font, b.getMessage()) - shrink));
			b.setPosition(x, y);
			x += b.getWidth() + 4;
		}
		int rx = s.width - PAD;
		for (int i = right.size() - 1; i >= 0; i--) {
			Button b = right.get(i);
			b.setWidth(Math.max(30, buttonWidth(font, b.getMessage()) - shrink));
			rx -= b.getWidth();
			b.setPosition(rx, y);
			rx -= 4;
		}
	}

	/** The how-to line in the bottom bar: left-aligned between the buttons, on two lines when it does not fit on one. */
	static void hint(GuiGraphicsExtractor g, Font font, Screen s, Component text, int left, int right) {
		var lines = font.split(text, Math.max(20, right - left));
		int n = Math.min(2, lines.size());
		int y = footerTop(s) + (FOOTER - n * 10 + 2) / 2;
		for (int i = 0; i < n; i++) {
			g.text(font, lines.get(i), left, y + i * 10, Ui.DIM, false);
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
}
