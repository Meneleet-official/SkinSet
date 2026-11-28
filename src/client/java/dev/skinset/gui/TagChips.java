package dev.skinset.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.List;

/**
 * Tags as small pixel chips (a box with its corners cut, the "#" in the interface colour), all alike. They stand in one
 * line: when they all fit the line is centred and still; when they do not, the line runs sideways like a ticker, round
 * and round, so that every tag passes by. The ticker first holds still with the first tag in full view, stops while the
 * mouse is over it, and its chips fade out softly at both ends instead of being cut off.
 */
final class TagChips {
	private static final int GAP = 3;
	/** Space between the end of the line and its start coming round again: the same as between two chips, so there is no seam. */
	private static final int LOOP_GAP = GAP;
	private static final int PAD = 3;
	/** How fast the ticker runs, in GUI pixels a second. */
	private static final double SPEED = 22;
	/** How long the ticker holds still with the first tag in view before it starts to run. */
	private static final long HOLD_MS = 1500;
	/** How wide the soft ends of the running ticker are, and the width of each step of the fade inside them. */
	private static final int FADE = 12;
	private static final int BAND = 2;

	// The one ticker on screen: which line it shows and how far it has run (whole runs included, see draw).
	private static List<String> runTags;
	private static int runTotal = -1;
	private static int runWidth = -1;
	private static double runOffset;
	private static long runLast;
	private static long runHoldUntil;

	// Where the chips were drawn last frame, so that a click (and the highlight under the mouse) can tell which one it is on.
	private static final List<String> hitTags = new java.util.ArrayList<>();
	private static final List<int[]> hitSpans = new java.util.ArrayList<>(); // from x, to x (both clipped to the strip)
	private static int hitTop;
	private static int hitBottom;

	private TagChips() {
	}

	/** No chips are on screen (another look, none selected, no room): nothing can be clicked. */
	static void clearHits() {
		hitTags.clear();
		hitSpans.clear();
	}

	/** The tag under the point, or null: the one whose chip was drawn there in the last frame. */
	static String tagAt(double mx, double my) {
		if (my < hitTop || my >= hitBottom) {
			return null;
		}
		for (int i = 0; i < hitTags.size(); i++) {
			int[] span = hitSpans.get(i);
			if (mx >= span[0] && mx < span[1]) {
				return hitTags.get(i);
			}
		}
		return null;
	}

	/** Remembers the chips of a line starting at x, clipped to [from, to). */
	private static void remember(Font font, List<String> tags, int x, int from, int to) {
		for (String t : tags) {
			int w = chipWidth(font, t);
			int a = Math.max(x, from);
			int b = Math.min(x + w, to);
			if (a < b) {
				hitTags.add(t);
				hitSpans.add(new int[] { a, b });
			}
			x += w + GAP;
		}
	}

	/** The strip stands on the same soft ground as the dock under it, closed by the same thin line on top (a copy of the dock's). */
	private static void lid(GuiGraphicsExtractor g, int left, int width, int y, int bottom) {
		g.fill(left, y, left + width, bottom, 0x38000000);
		g.fill(left, y, left + width, y + 1, 0x30FFFFFF);
	}

	static int height(Font font) {
		return font.lineHeight + 3;
	}

	private static int chipWidth(Font font, String tag) {
		return font.width("#" + tag) + 2 * PAD + 2;
	}

	/** The colour with its alpha multiplied by {@code fade} (0 to 1). */
	private static int faded(int argb, float fade) {
		return Ui.alpha(argb, Math.round(((argb >>> 24) & 0xFF) * fade));
	}

	/** One chip with its top-left corner at (x, y), at {@code fade} of its full opacity. */
	private static void chip(GuiGraphicsExtractor g, Font font, String tag, int x, int y, float fade, boolean hover) {
		int w = chipWidth(font, tag);
		int h = height(font);
		int edge = faded(hover ? Ui.accent() | 0xFF000000 : Ui.FAINT, fade); // the chip under the mouse: a border in the interface colour
		g.fill(x + 1, y, x + w - 1, y + 1, edge);
		g.fill(x + 1, y + h - 1, x + w - 1, y + h, edge);
		g.fill(x, y + 1, x + 1, y + h - 1, edge);
		g.fill(x + w - 1, y + 1, x + w, y + h - 1, edge);
		g.fill(x + 1, y + 1, x + w - 1, y + h - 1, faded(0x80000000, fade));
		// Text with an alpha near zero is drawn fully opaque by the font, so a nearly gone chip leaves its words out.
		if (fade * 255 < 8) {
			return;
		}
		int tx = x + PAD + 1;
		int ty = y + 2;
		g.text(font, "#", tx, ty, faded(Ui.accent() | 0xFF000000, fade), false);
		g.text(font, tag, tx + font.width("#"), ty, faded(Ui.TEXT, fade), false);
	}

	private static int lineWidth(Font font, List<String> tags) {
		int total = -GAP;
		for (String t : tags) {
			total += chipWidth(font, t) + GAP;
		}
		return total;
	}

	/** The chips one after another from x that reach into [from, to), at {@code fade}; no clipping of their own. */
	private static void line(GuiGraphicsExtractor g, Font font, List<String> tags, int x, int y, int from, int to, float fade, String hover) {
		for (String t : tags) {
			int w = chipWidth(font, t);
			if (x < to && x + w > from) {
				chip(g, font, t, x, y, fade, t.equals(hover));
			}
			x += w + GAP;
		}
	}

	/**
	 * The tags in one line centred on {@code centerX} that ends at {@code bottom}, at most {@code maxWidth} wide: still
	 * when they fit, a ticker when they do not (held while the mouse is over it).
	 */
	static void drawTicker(GuiGraphicsExtractor g, Font font, List<String> tags, int centerX, int bottom, int maxWidth, int mouseX, int mouseY) {
		if (tags == null || tags.isEmpty()) {
			hitTags.clear();
			hitSpans.clear();
			return;
		}
		int h = height(font);
		int y = bottom - h;
		int total = lineWidth(font, tags);
		int left = centerX - maxWidth / 2;
		int right = left + maxWidth;
		String hover = tagAt(mouseX, mouseY); // from the last frame's chips: the one under the mouse is lit
		hitTags.clear();
		hitSpans.clear();
		hitTop = y;
		hitBottom = bottom;
		lid(g, left, maxWidth, y - 3, bottom + 1);
		if (total <= maxWidth) {
			int x = centerX - total / 2;
			line(g, font, tags, x, y, Integer.MIN_VALUE, Integer.MAX_VALUE, 1f, hover);
			remember(font, tags, x, left, right);
			return;
		}
		int loop = total + LOOP_GAP;

		long now = System.nanoTime() / 1_000_000L;
		if (tags != runTags || total != runTotal || maxWidth != runWidth) {
			// Another line (another look, edited tags, another width): start again from the first tag, held still.
			runTags = tags;
			runTotal = total;
			runWidth = maxWidth;
			runOffset = 0;
			runHoldUntil = now + HOLD_MS;
		} else {
			boolean over = mouseX >= left && mouseX < right && mouseY >= y && mouseY < bottom;
			long dt = Math.min(100, Math.max(0, now - runLast)); // a long gap (the screen was away) is not a jump
			if (!over && now >= runHoldUntil) {
				runOffset += dt * SPEED / 1000.0;
			}
		}
		runLast = now;

		// Whole pixels only, so the pixel art never shimmers.
		int travelled = (int) runOffset;
		int shift = travelled % loop;
		int x0 = left - shift;
		int x1 = x0 + loop; // the start coming round again
		// The left end is crisp while the first tag stands at the edge, and softens over the first pixels it travels.
		float leftSoft = Math.min(1f, travelled / (float) FADE);

		// The middle at full strength, then each end in narrow bands of rising transparency. The panel behind is
		// translucent over the blurred world, so no colour painted over the ends could match it: the chips themselves fade.
		g.enableScissor(left + FADE, y, right - FADE, bottom);
		line(g, font, tags, x0, y, left + FADE, right - FADE, 1f, hover);
		line(g, font, tags, x1, y, left + FADE, right - FADE, 1f, hover);
		g.disableScissor();
		for (int b = 0; b < FADE; b += BAND) {
			float edge = (b + BAND / 2f) / FADE; // 0 at the very end, 1 where the middle begins
			band(g, font, tags, x0, x1, y, bottom, left + b, left + b + BAND, 1f - (1f - edge) * leftSoft, hover);
			band(g, font, tags, x0, x1, y, bottom, right - b - BAND, right - b, edge, hover);
		}
		remember(font, tags, x0, left, right);
		remember(font, tags, x1, left, right);
	}

	/** Both copies of the line clipped to the columns [from, to), at {@code fade}. */
	private static void band(GuiGraphicsExtractor g, Font font, List<String> tags, int x0, int x1, int y, int bottom, int from, int to, float fade, String hover) {
		g.enableScissor(from, y, to, bottom);
		line(g, font, tags, x0, y, from, to, fade, hover);
		line(g, font, tags, x1, y, from, to, fade, hover);
		g.disableScissor();
	}
}
