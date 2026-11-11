package dev.skinset.gui;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * Scrollable grid of cards. Cards stretch to fill the width (no empty space on big monitors), there is a draggable
 * scrollbar (players asked for one), and double-click / Enter fire {@link #activated}.
 */
abstract class CardGrid extends AbstractWidget {
	static final int GAP = 6;
	static final int BAR = 6;
	static final int CARD = Ui.ROW;
	static final int CARD_HOVER = Ui.CONTROL;
	static final int ACCENT = 0xFFFFFFFF;
	static final int MUTED = Chrome.MUTED;

	protected final Font font;
	/** Where the view is now, and where it is heading: the wheel moves the target and the view eases towards it. */
	private double scroll;
	private double scrollTarget;
	private long scrollAt;
	private boolean draggingBar;
	private int cardW = 64;
	private int cardH = 124;

	CardGrid(Font font) {
		super(0, 0, 10, 10, Component.empty());
		this.font = font;
	}

	abstract int cardCount();

	abstract void drawCard(GuiGraphicsExtractor g, int index, int x, int y, int w, int h, boolean hover);

	/** Single click on a card. */
	abstract void clicked(int index);

	/** Arrow keys moved the selection to a card. */
	void moved(int index) {
		clicked(index);
	}

	/** Right click on a card. */
	void contextClicked(int index) {
	}

	/** Right click with Ctrl possibly held. Falls back to a plain right click. */
	void contextClicked(int index, boolean ctrl) {
		contextClicked(index);
	}

	/** Double click or Enter on a card. */
	void activated(int index) {
	}

	/** Index of the selected card, or -1. Used for keyboard navigation. */
	int selectedIndex() {
		return -1;
	}

	/** Lowest index arrow keys may move to (the "add" card is not selectable by keyboard). */
	int firstSelectable() {
		return 0;
	}

	/**
	 * A click on a card (left or right button; {@code modifier} is Ctrl or Shift). The default: left click selects,
	 * a double click activates, right click is {@link #contextClicked}.
	 */
	boolean cardClicked(int cell, boolean left, boolean modifier, boolean doubleClick) {
		if (!left) {
			contextClicked(cell, modifier);
			return true;
		}
		clicked(cell);
		if (doubleClick) {
			activated(cell);
		}
		return true;
	}

	final void scrollToEnd() {
		scrollTarget = Double.MAX_VALUE;
		clampScroll();
	}

	final void scrollToTop() {
		scroll = 0;
		scrollTarget = 0;
	}

	/** Cards per row chosen by the player; 0 = as many as fit. */
	int fixedColumns() {
		return 0;
	}

	/** Right click on the empty space between or after the cards (screen coordinates). */
	void emptyClicked(double x, double y) {
	}

	/** Where the last click landed, so a context menu can open right there. */
	protected double clickX;
	protected double clickY;
	private int cols = 1;

	private void layoutMetrics() {
		int usable = getWidth() - BAR - 2;
		int fixed = fixedColumns();
		if (fixed > 0) {
			cols = Math.max(1, Math.min(fixed, (usable + GAP) / (24 + GAP))); // never narrower than 24
			cardW = Math.max(24, Math.min(132, (usable - (cols - 1) * GAP) / cols));
			// A whole card must fit the grid's height, whatever the window size.
			int scale = Math.max(1, Math.min(6, Math.min((cardW - 20) / 16, (getHeight() - 28) / 32)));
			cardH = 32 * scale + 28;
			return;
		}
		// Pick the figure scale so at least two rows fit, then size cards around a whole figure plus a name line.
		int scale = Math.max(2, Math.min(4, ((getHeight() - GAP) / 2 - 28) / 32));
		int minW = 16 * scale + 20;
		int fit = Math.max(1, (usable + GAP) / (minW + GAP));
		cardW = Math.min(minW + 16, (usable - (fit - 1) * GAP) / fit);
		cardH = 32 * scale + 28;
		cols = Math.max(1, (getWidth() - BAR - 2 + GAP) / (cardW + GAP));
	}

	final int cardW() {
		return cardW;
	}

	final int cardH() {
		return cardH;
	}

	private int cols() {
		layoutMetrics();
		return cols;
	}

	private int contentHeight() {
		int rows = (cardCount() + cols() - 1) / cols();
		return Math.max(0, rows * (cardH + GAP) - GAP);
	}

	final int cellLeft(int cell) {
		return cellX(cell);
	}

	final int cellTop(int cell) {
		return cellY(cell);
	}

	private int cellX(int cell) {
		return getX() + (cell % cols()) * (cardW + GAP);
	}

	private int cellY(int cell) {
		return getY() - (int) scroll + (cell / cols()) * (cardH + GAP);
	}

	private void clampScroll() {
		layoutMetrics();
		int max = Math.max(0, contentHeight() - getHeight());
		scroll = Math.max(0, Math.min(scroll, max));
		scrollTarget = Math.max(0, Math.min(scrollTarget, max));
	}

	private void ensureVisible(int cell) {
		int top = (cell / cols()) * (cardH + GAP);
		if (top < scrollTarget) {
			scrollTarget = top;
		} else if (top + cardH > scrollTarget + getHeight()) {
			scrollTarget = top + cardH - getHeight();
		}
		clampScroll();
	}

	private boolean barVisible() {
		return contentHeight() > getHeight();
	}

	private int thumbHeight() {
		return Math.max(20, (int) ((long) getHeight() * getHeight() / Math.max(1, contentHeight())));
	}

	private int thumbY() {
		int max = Math.max(1, contentHeight() - getHeight());
		return getY() + (int) (scroll / max * (getHeight() - thumbHeight()));
	}

	@Override
	protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		layoutMetrics();
		long now = System.nanoTime();
		double dt = scrollAt == 0 ? 0 : Math.min(0.1, (now - scrollAt) / 1e9);
		scrollAt = now;
		clampScroll();
		// Ease towards the target: quick at first, settling softly.
		scroll += (scrollTarget - scroll) * (1 - Math.exp(-dt * 14));
		if (Math.abs(scrollTarget - scroll) < 0.4) {
			scroll = scrollTarget;
		}
		g.enableScissor(getX(), getY(), getX() + getWidth(), getY() + getHeight());
		boolean inside = isMouseOver(mouseX, mouseY);
		for (int cell = 0; cell < cardCount(); cell++) {
			int x = cellX(cell);
			int y = cellY(cell);
			if (y + cardH < getY() || y > getY() + getHeight()) {
				continue;
			}
			boolean hover = inside && mouseX >= x && mouseX < x + cardW && mouseY >= y && mouseY < y + cardH;
			g.fill(x, y, x + cardW, y + cardH, hover ? CARD_HOVER : CARD);
			g.outline(x, y, cardW, cardH, hover ? 0x66FFFFFF : 0x18FFFFFF);
			drawCard(g, cell, x, y, cardW, cardH, hover);
		}
		if (barVisible()) {
			int bx = getX() + getWidth() - BAR;
			g.fill(bx, getY(), bx + BAR, getY() + getHeight(), 0x66000000);
			g.fill(bx, thumbY(), bx + BAR, thumbY() + thumbHeight(), draggingBar ? ACCENT : 0xFFC0C0C0);
			g.fill(bx + BAR - 1, thumbY(), bx + BAR, thumbY() + thumbHeight(), 0xFF808080);
		}
		g.disableScissor();
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		boolean left = event.button() == InputConstants.MOUSE_BUTTON_LEFT; // 26.3 uses SDL numbering: left 1, right 3
		boolean right = event.button() == InputConstants.MOUSE_BUTTON_RIGHT;
		if (!(left || right) || !isMouseOver(event.x(), event.y())) {
			return false;
		}
		clickX = event.x();
		clickY = event.y();
		if (left && barVisible() && event.x() >= getX() + getWidth() - BAR - 2) {
			draggingBar = true;
			dragBarTo(event.y());
			return true;
		}
		for (int cell = 0; cell < cardCount(); cell++) {
			int x = cellX(cell);
			int y = cellY(cell);
			if (event.x() >= x && event.x() < x + cardW && event.y() >= y && event.y() < y + cardH) {
				return cardClicked(cell, left, event.hasControlDown() || event.hasShiftDown(), doubleClick);
			}
		}
		if (right) {
			emptyClicked(event.x(), event.y());
			return true;
		}
		return false;
	}

	/** The pile that hangs off the cursor while cards are dragged: a stack of up to three tiles with the count on top. */
	final void drawCarried(GuiGraphicsExtractor g, int mouseX, int mouseY, int count) {
		int size = 22;
		for (int i = Math.min(2, count - 1); i >= 0; i--) {
			g.fill(mouseX + 6 + i * 3, mouseY + 6 + i * 3, mouseX + 6 + i * 3 + size, mouseY + 6 + i * 3 + size, 0xE0202020);
			g.outline(mouseX + 6 + i * 3, mouseY + 6 + i * 3, size, size, Ui.accent());
		}
		String n = String.valueOf(count);
		g.text(font, n, mouseX + 6 + (size - font.width(n)) / 2, mouseY + 6 + 7, Ui.TEXT, false);
	}

	/** A bar at the left edge of a card: where a dragged card will be put. */
	final void drawInsertMark(GuiGraphicsExtractor g, int cell, boolean after) {
		int x = after ? cellLeft(cell) + cardW + 2 : cellLeft(cell) - 4;
		g.fill(x, cellTop(cell), x + 2, cellTop(cell) + cardH, Ui.accent());
	}

	/**
	 * A folder as a card shows it: an open folder with a tab, 4:3 like a real one and centred above the name, in the
	 * glass of the panels. Returns the inside (x, y, width, height) where the card puts what is in the folder, then the whole body
	 * (x, y, width, height) for {@link #folderPocket}.
	 */
	static int[] folderShell(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean hover, int count) {
		int accent = Ui.accent();
		int tab = 11;
		int area = h - 4 - 17; // above the name
		int bw = Math.max(30, Math.min(Math.min(w - 14, 92), (area - tab - 2) * 4 / 3));
		int bh = bw * 3 / 4;
		int bx = x + (w - bw) / 2;
		int top = y + 4 + Math.max(0, (area - tab - bh) / 2);
		int by = top + tab;
		int tabW = Math.max(18, bw * 2 / 5);
		int tint = hover ? (accent & 0xFFFFFF) | 0x50000000 : 0x30FFFFFF;
		int edge = hover ? accent : 0x50FFFFFF;
		g.fill(bx, top, bx + tabW, by, tint);
		g.fill(bx, by, bx + bw, by + bh, tint);
		g.outline(bx, by, bw, bh, edge);
		g.fill(bx, top, bx + tabW, top + 1, edge);
		g.fill(bx, top, bx + 1, by, edge);
		g.fill(bx + tabW - 1, top, bx + tabW, by, edge);
		String n = String.valueOf(count);
		Font font = net.minecraft.client.Minecraft.getInstance().font;
		// The number sits in the tab like a label on a real folder.
		g.text(font, n, bx + (tabW - font.width(n)) / 2 + 1, top + (tab - 8) / 2 + 1, hover ? accent : Ui.TEXT, false);
		return new int[] { bx + 3, by + 3, bw - 6, bh - 6, bx, by, bw, bh };
	}

	/**
	 * The front of the folder, drawn after what is in it: an opaque pocket the contents stand in, so they are cut off
	 * cleanly (nothing is seen through anything). The pocket starts at the returned y.
	 */
	static int folderPocket(GuiGraphicsExtractor g, int[] shell, boolean hover) {
		int top = shell[5] + shell[7] * 62 / 100;
		g.fill(shell[4] + 1, top, shell[4] + shell[6] - 1, shell[5] + shell[7] - 1, 0xFF1F2327);
		g.fill(shell[4] + 1, top, shell[4] + shell[6] - 1, top + 1, hover ? Ui.accent() : 0xFF5A6068);
		return top;
	}

	/**
	 * The three things a card can be, each drawn its own way so none is mistaken for another:
	 * <ul>
	 * <li>selected: the card the preview on the left shows and the buttons act on: accent frame and tint;</li>
	 * <li>marked: picked for doing something with several at once (Ctrl + click): a white frame, a light fill and a ticked
	 * box in the corner;</li>
	 * <li>worn: what is on right now: a thick accent bar along the bottom (and the name in the accent colour, set by the
	 * caller).</li>
	 * </ul>
	 * Under the mouse a card only gets lighter (drawn by the grid itself) and its figure turns to face you.
	 */
	final void drawStates(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean selected, boolean marked, boolean worn,
			boolean anyMarks, boolean hover) {
		int accent = Ui.accent();
		int rgb = accent & 0x00FFFFFF;
		if (marked) {
			// The card sinks into a tint of the interface colour, with a faint edge of the same colour: no white frame.
			g.fill(x, y, x + w, y + h, 0x48000000 | rgb);
			g.outline(x, y, w, h, 0x50000000 | rgb);
		}
		if (selected) {
			g.fill(x, y, x + w, y + h, Ui.selected());
			g.outline(x, y, w, h, accent);
		}
		if (marked || anyMarks || hover) {
			// The tick box: empty on every card while something is marked (and under the mouse), ticked on the marked ones.
			g.fill(x + 4, y + 4, x + 15, y + 15, marked ? 0xFF000000 | rgb : 0x90000000);
			g.outline(x + 4, y + 4, 11, 11, marked ? 0xFFFFFFFF : 0xA0FFFFFF);
			if (marked) {
				g.text(font, "✔", x + 6, y + 5, 0xFFFFFFFF, false);
			}
		}
		if (worn) {
			g.fill(x + 1, y + h - 4, x + w - 1, y + h - 1, accent);
		}
	}

	static void plus(GuiGraphicsExtractor g, int cx, int cy, int arm, int color) {
		g.fill(cx - arm, cy - 1, cx + arm + 1, cy + 2, color);
		g.fill(cx - 1, cy - arm, cx + 2, cy + arm + 1, color);
	}

	/** A folder: a tab on a body; {@code size} is half its width. */
	static void folderIcon(GuiGraphicsExtractor g, int cx, int cy, int size, int color) {
		int hh = size * 3 / 4;
		g.fill(cx - size, cy - hh - 3, cx - size + size, cy - hh, color);
		g.fill(cx - size, cy - hh, cx + size, cy + hh, color);
	}

	private void dragBarTo(double mouseY) {
		int track = Math.max(1, getHeight() - thumbHeight());
		double ratio = (mouseY - getY() - thumbHeight() / 2.0) / track;
		scroll = ratio * Math.max(0, contentHeight() - getHeight());
		scrollTarget = scroll;
		clampScroll();
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
		if (draggingBar) {
			dragBarTo(event.y());
			return true;
		}
		return dragged(event);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		boolean was = draggingBar;
		draggingBar = false;
		return released(event) || was;
	}

	/** The mouse moved with a button held (not on the scrollbar). Return true when a card drag is under way. */
	boolean dragged(MouseButtonEvent event) {
		return false;
	}

	/** A button was released. Return true to say it ended a card drag. */
	boolean released(MouseButtonEvent event) {
		return false;
	}

	/** Index of the card under a point, or -1. */
	final int cellAt(double mx, double my) {
		if (!isMouseOver(mx, my)) {
			return -1;
		}
		for (int cell = 0; cell < cardCount(); cell++) {
			int x = cellX(cell);
			int y = cellY(cell);
			if (mx >= x && mx < x + cardW && my >= y && my < y + cardH) {
				return cell;
			}
		}
		return -1;
	}

	@Override
	public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
		if (!isMouseOver(x, y)) {
			return false;
		}
		scrollTarget -= scrollY * 54;
		clampScroll();
		return true;
	}

	/** Arrow keys move the selection, Enter activates it. */
	@Override
	public boolean keyPressed(KeyEvent event) {
		int sel = selectedIndex();
		if (sel < 0) {
			return false;
		}
		int target = switch (event.key()) {
			case InputConstants.KEY_LEFT -> sel - 1;
			case InputConstants.KEY_RIGHT -> sel + 1;
			case InputConstants.KEY_UP -> sel - cols();
			case InputConstants.KEY_DOWN -> sel + cols();
			case InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
				activated(sel);
				yield sel;
			}
			default -> -1;
		};
		if (target < firstSelectable() || target >= cardCount()) {
			return target == sel;
		}
		if (target != sel) {
			moved(target);
			ensureVisible(target);
		}
		return true;
	}

	/** What a screen reader says for a card; null when it has no name. */
	Component cardName(int index) {
		return null;
	}

	@Override
	protected void updateWidgetNarration(NarrationElementOutput output) {
		int sel = selectedIndex();
		Component name = sel >= 0 && sel < cardCount() ? cardName(sel) : null;
		output.add(net.minecraft.client.gui.narration.NarratedElementType.TITLE, name != null
				? Component.translatable("skinset.narration.card", name, sel + 1, cardCount())
				: Component.translatable("skinset.narration.grid", cardCount()));
	}

	final String fit(String s, int maxWidth) {
		if (font.width(s) <= maxWidth) {
			return s;
		}
		String cut = s;
		while (cut.length() > 1 && font.width(cut + "...") > maxWidth) {
			cut = cut.substring(0, cut.length() - 1);
		}
		return cut + "...";
	}

	/** Draws text word-wrapped and centered, at most {@code maxLines}; returns the y below the last line. */
	final int wrapped(GuiGraphicsExtractor g, Component text, int cx, int y, int width, int color, int maxLines) {
		List<net.minecraft.util.FormattedCharSequence> lines = font.split(text, width);
		for (int i = 0; i < Math.min(maxLines, lines.size()); i++) {
			g.centeredText(font, lines.get(i), cx, y, color);
			y += 10;
		}
		return y;
	}

	final void drawAddCard(GuiGraphicsExtractor g, int x, int y, int w, int h, Component label, Component hint) {
		g.outline(x, y, w, h, 0xFF3A3A44);
		g.centeredText(font, "+", x + w / 2, y + h / 2 - 28, ACCENT);
		int below = wrapped(g, label, x + w / 2, y + h / 2 - 10, w - 10, ACCENT, 2);
		wrapped(g, hint, x + w / 2, below + 2, w - 10, MUTED, 3);
	}
}
