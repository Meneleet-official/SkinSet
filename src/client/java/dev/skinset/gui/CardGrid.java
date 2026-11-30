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
	/**
	 * How far the fade at the top and bottom of the list reaches, and how much it darkens at the very edge: no more than a
	 * card's own background, so the cut cards sink softly into the glass of the panel instead of under a dark band.
	 */
	private static final int FADE = 12;
	private static final int FADE_ALPHA = 0x48;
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

	/** Whether the card under the mouse rises a little. */
	boolean liftEnabled() {
		return true;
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

	/** The card size chosen by the player: 0 = Auto, 1 to 4 = small to huge. */
	int cardSize() {
		return dev.skinset.core.Settings.get().cardSize();
	}

	/** Right click on the empty space between or after the cards (screen coordinates). */
	void emptyClicked(double x, double y) {
	}

	/** Where the last click landed, so a context menu can open right there. */
	protected double clickX;
	protected double clickY;
	private int cols = 1;
	/** How far each card has risen under the mouse, 0 to 1. */
	private float[] lift = new float[0];

	/** What the metrics were worked out for: they are redone only when the grid's size or the card size setting changes. */
	private int metricsW = -1;
	private int metricsH = -1;
	private int metricsSize = -1;

	private void layoutMetrics() {
		int size = cardSize();
		if (metricsW == getWidth() && metricsH == getHeight() && metricsSize == size) {
			return;
		}
		metricsW = getWidth();
		metricsH = getHeight();
		metricsSize = size;
		int usable = getWidth() - BAR - 2;
		if (size > 0) {
			// A size is a width the cards start from: as many as fit, then stretched so that the row ends where the panel does.
			cols = dev.skinset.core.CardSizes.columns(size, usable, GAP);
			cardW = Math.max(24, (usable - (cols - 1) * GAP) / cols);
			// A whole card must fit the grid's height, whatever the window size.
			int scale = Math.max(1, Math.min(6, Math.min((cardW - 20) / 16, (getHeight() - 28) / 32)));
			cardH = fitHeight(32 * scale + 28);
			return;
		}
		// Pick the figure scale so at least two rows fit, then size cards around a whole figure plus a name line.
		int scale = Math.max(1, Math.min(4, ((getHeight() - GAP) / 2 - 28) / 32));
		int minW = 16 * scale + 20;
		int fit = Math.max(1, (usable + GAP) / (minW + GAP));
		// The cards share the whole width, so the row ends where the panel does at every window size.
		int share = (usable - (fit - 1) * GAP) / fit;
		cardW = fit >= 2 ? share : Math.min(minW + 16, share);
		cardH = fitHeight(32 * scale + 28);
		cols = Math.max(1, (getWidth() - BAR - 2 + GAP) / (cardW + GAP));
	}

	/** A card is never taller than the grid (a very low window): the whole card stays visible. */
	private int fitHeight(int h) {
		return getHeight() > 0 ? Math.min(h, getHeight()) : h;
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

	/** Scrolls to a card at once, so that its place on screen can be used right away. */
	final void revealNow(int cell) {
		ensureVisible(cell);
		scroll = scrollTarget;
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
		if (lift.length != cardCount()) {
			lift = new float[cardCount()];
		}
		float ease = (float) (1 - Math.exp(-dt * 14));
		for (int cell = 0; cell < cardCount(); cell++) {
			int x = cellX(cell);
			int y = cellY(cell);
			boolean hover = inside && mouseX >= x && mouseX < x + cardW && mouseY >= y && mouseY < y + cardH;
			lift[cell] += ((hover && liftEnabled() ? 1 : 0) - lift[cell]) * ease;
			if (y + cardH < getY() || y > getY() + getHeight()) {
				continue;
			}
			// Only the drawing rises: clicks and drops keep using the card's resting place.
			int drawnY = y - (lift[cell] > 0.5f ? 1 : 0);
			drawCardBase(g, x, drawnY, cardW, cardH, hover);
			int glow = Math.round(0x66 * lift[cell]);
			if (glow > 0) {
				g.outline(x, drawnY, cardW, cardH, Ui.alpha(Ui.accent(), glow));
			}
			drawCard(g, cell, x, drawnY, cardW, cardH, hover);
		}
		if (barVisible()) {
			int bx = getX() + getWidth() - BAR;
			g.fill(bx, getY(), bx + BAR, getY() + getHeight(), 0x66000000);
			g.fill(bx, thumbY(), bx + BAR, thumbY() + thumbHeight(), draggingBar ? ACCENT : 0xFFC0C0C0);
			g.fill(bx + BAR - 1, thumbY(), bx + BAR, thumbY() + thumbHeight(), 0xFF808080);
		}
		g.disableScissor();
		fadeEdges(g);
	}

	/** Cards that run past the top or the bottom melt into the panel instead of being cut off by a hard line. */
	private void fadeEdges(GuiGraphicsExtractor g) {
		int max = contentHeight() - getHeight();
		if (max <= 0) {
			return;
		}
		int fade = Math.min(FADE, getHeight() / 6);
		int right = getX() + getWidth() - BAR - 2; // the scrollbar stays clear
		g.nextStratum(); // above whatever the cards drew, the figures included
		// The veil comes in over the first pixels of scrolling, so it does not pop in, and is gone at the very top and bottom.
		double topCut = Math.min(1, scroll / fade);
		double bottomCut = Math.min(1, (max - scroll) / fade);
		// One line at a time with an eased curve: the veil starts imperceptibly and only thickens right at the edge.
		for (int i = 0; i < fade; i++) {
			double t = 1 - (i + 0.5) / fade; // 1 at the edge, 0 where the fade ends
			int alpha = (int) Math.round(FADE_ALPHA * t * t);
			if (alpha <= 0) {
				continue;
			}
			if (topCut > 0) {
				g.fill(getX(), getY() + i, right, getY() + i + 1, (int) Math.round(alpha * topCut) << 24);
			}
			if (bottomCut > 0) {
				g.fill(getX(), getY() + getHeight() - 1 - i, right, getY() + getHeight() - i, (int) Math.round(alpha * bottomCut) << 24);
			}
		}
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
				boolean modifier = event.hasControlDown() || event.hasShiftDown();
				if (left && !modifier && iconsClickable() && markClicked(cell, event.x() - x, event.y() - y)) {
					return true; // an icon took the click: no selecting, no wearing, no opening
				}
				return cardClicked(cell, left, modifier, doubleClick);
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
	 * <li>marked: picked for doing something with several at once (Ctrl + click): a tint of the accent with a faint accent
	 * edge, and the tick of {@link #drawMarks} in the corner (the same tick as in multi-choice pop-up lists);</li>
	 * <li>worn: what is on right now: a thick accent bar along the bottom, a green tick top right on cards wide enough
	 * (and the name in the accent colour, set by the caller).</li>
	 * </ul>
	 * Under the mouse a card gets lighter and rises a little (drawn by the grid itself) and its figure turns to face you.
	 */
	static void drawStates(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean selected, boolean marked, boolean worn,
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
		if (worn) {
			g.fill(x + 1, y + h - 4, x + w - 1, y + h - 1, accent);
			if (w >= 40) {
				// Green, because an accent tick top left already means "marked".
				g.fill(x + w - 12, y + 3, x + w - 3, y + 12, 0xA0101312);
				Icon.CHECK.draw(g, x + w - 11, y + 4, 0xFF8FE07A);
			}
		}
	}

	/**
	 * The plain card every card starts from, in every list of cards (the grids, the editor's capes, the quick switch):
	 * the glass of a row, lighter with a brighter edge under the mouse. {@link #drawStates} goes on top of it.
	 */
	static void drawCardBase(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean hover) {
		g.fill(x, y, x + w, y + h, hover ? CARD_HOVER : CARD);
		g.outline(x, y, w, h, hover ? 0x66FFFFFF : 0x18FFFFFF);
	}

	/** The colour of a card's name: the accent only for what is worn; white when selected, marked or under the mouse; dim otherwise. */
	static int nameColor(boolean worn, boolean selected, boolean marked, boolean hover) {
		return worn ? Ui.accent() : selected || marked || hover ? Ui.TEXT : Ui.MUTED;
	}

	/**
	 * A plain left click on one of the icons of a card ({@code mark}); inX and inY are measured from the card's corner.
	 * Return true when the click did something; false lets it through to the card.
	 */
	boolean markClicked(int cell, double inX, double inY) {
		return false;
	}

	/** On very narrow cards the icons cover too much of the card to be buttons of their own. */
	final boolean iconsClickable() {
		return cardW >= 40;
	}

	/** The icons a card can carry, in the order they stand in a column down its left edge. */
	enum Mark { SELECT, FAVORITE, FOLLOWS, DUPLICATE, WHEEL }

	static final int MARK_X = 4;
	static final int MARK_Y = 4;
	/** Distance between the tops of two icons of the column. */
	static final int MARK_STEP = 10;

	/** Which icons a card shows, top to bottom: only those that apply, so that none leaves a gap. */
	static java.util.List<Mark> marksShown(boolean select, boolean favorite, boolean wheel, boolean follows, boolean duplicate) {
		java.util.List<Mark> out = new java.util.ArrayList<>(5);
		if (select) {
			out.add(Mark.SELECT);
		}
		if (favorite) {
			out.add(Mark.FAVORITE);
		}
		if (follows) {
			out.add(Mark.FOLLOWS);
		}
		if (duplicate) {
			out.add(Mark.DUPLICATE);
		}
		if (wheel) {
			out.add(Mark.WHEEL); // last, so that its faint form never moves the others
		}
		return out;
	}

	/** Which of the shown icons a point of a card (from its corner) is on, or null. A little more than the icon, to be easy to hit. */
	static Mark markAt(java.util.List<Mark> shown, double x, double y) {
		if (x < MARK_X - 2 || x >= MARK_X + 7 + 2) {
			return null;
		}
		for (int i = 0; i < shown.size(); i++) {
			int top = MARK_Y + i * MARK_STEP;
			if (y >= top - 1 && y < top + MARK_STEP - 1) {
				return shown.get(i);
			}
		}
		return null;
	}

	/**
	 * The icons of a card, all in the interface colour: a tick when marked (and a faint one on every card while looks
	 * are being marked, so that more can be clicked), a star for a favourite, an eye for a look that follows a file,
	 * two squares for a picture that is in the library twice, and last a wheel for a look on the quick-switch wheel.
	 */
	static void drawMarks(GuiGraphicsExtractor g, int x, int y, boolean select, boolean marked, boolean favorite, boolean wheel, boolean follows, boolean duplicate) {
		drawMarks(g, x, y, select, marked, favorite, wheel, follows, duplicate, true);
	}

	/** As above; the wheel is in the interface colour when {@code lit} (a hovered or selected card) and faint otherwise. */
	static void drawMarks(GuiGraphicsExtractor g, int x, int y, boolean select, boolean marked, boolean favorite, boolean wheel, boolean follows, boolean duplicate,
			boolean lit) {
		int accent = Ui.accent() | 0xFF000000;
		int row = 0;
		for (Mark mark : marksShown(select, favorite, wheel, follows, duplicate)) {
			int ix = x + MARK_X;
			int iy = y + MARK_Y + row++ * MARK_STEP;
			switch (mark) {
				// Quiet marks in the interface colour; the duplicate keeps its own yellow so it stands out.
				case SELECT -> Icon.CHECK.draw(g, ix, iy, marked ? accent : Ui.alpha(accent, 0x50));
				case FAVORITE -> Icon.STAR.draw(g, ix, iy, accent);
				case WHEEL -> Icon.WHEEL.draw(g, ix, iy, lit ? accent : Ui.alpha(0xFFFFFFFF, 0x40)); // on the quick-switch wheel
				case FOLLOWS -> Icon.EYE.draw(g, ix, iy, Ui.alpha(accent, 0xC0));
				case DUPLICATE -> Icon.DUPLICATE.draw(g, ix, iy, 0xFFFFFFFF);
			}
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
		return Ui.ellipsize(font, s, maxWidth);
	}

	/** Draws text word-wrapped and centered, at most {@code maxLines}; returns the y below the last line. */
	final int wrapped(GuiGraphicsExtractor g, Component text, int cx, int y, int width, int color, int maxLines) {
		List<net.minecraft.util.FormattedCharSequence> lines = font.split(text, width);
		for (int i = 0; i < Math.min(maxLines, lines.size()); i++) {
			Ui.centeredText(g, font, lines.get(i), cx, y, color);
			y += 10;
		}
		return y;
	}

	final void drawAddCard(GuiGraphicsExtractor g, int x, int y, int w, int h, Component label, Component hint) {
		g.outline(x, y, w, h, 0xFF3A3A44);
		Ui.centeredText(g, font, "+", x + w / 2, y + h / 2 - 28, ACCENT);
		int below = wrapped(g, label, x + w / 2, y + h / 2 - 10, w - 10, ACCENT, 2);
		wrapped(g, hint, x + w / 2, below + 2, w - 10, MUTED, 3);
	}
}
