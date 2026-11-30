package dev.skinset.gui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.skinset.client.AppearanceService;
import dev.skinset.client.ScreenHooks;
import dev.skinset.core.LookLists;
import dev.skinset.core.PresetStore;
import dev.skinset.core.Settings;
import dev.skinset.core.SkinPreset;
import dev.skinset.core.Wheel;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * A small wheel of eight places over the game, filled by the player with their own looks, for changing without opening
 * the library. It is open only while its key is held: point at a look (mouse, wheel or arrows) and let go, and that
 * look is worn. Letting go without having pointed at anything closes it and changes nothing.
 * <ul>
 * <li>while the key is held: a number key wears that place, R a random look, Z the one worn before, a click wears the
 * look under the mouse, a right click (or Delete) empties a place;</li>
 * <li>letting go over a free place ("+") opens a list of the looks to put there (this one stays until a look is
 * chosen or Esc is pressed).</li>
 * </ul>
 */
public final class QuickSwitchScreen extends Screen {
	public static final int SLOTS = Wheel.SIZE;
	/** How far (GUI pixels) the mouse must go before it counts as aiming: a hand resting on it does not. */
	private static final double AIM_DISTANCE = 4;
	private static final int PICK_GAP = 4;

	private final PresetStore store = PresetStore.get();
	private final Settings settings = Settings.get();
	private final SkinTextures textures = new SkinTextures(store);
	private final CardFigure figure = new CardFigure();
	/** False for a wheel that is not tied to a key (the tests, the list of looks): it closes only by itself or on Esc. */
	private boolean held;
	/** Every place of the wheel, page after page (eight to a page); null is a free one. */
	private List<SkinPreset> slots = List.of();
	/** The page shown, from 0. */
	private int page;
	/** The place (0 to 7 on the page shown) the arrow keys and the wheel are on. */
	private int cursor;
	/** How the player last aimed at a place since the wheel opened; letting go of the key wears a look only after one of these. */
	private enum Aim { NONE, KEYS, MOUSE }

	private Aim aim = Aim.NONE;
	/** Where the mouse was first seen: it counts as aiming only after it has really moved from there. */
	private double firstMouseX = Double.NaN;
	private double firstMouseY;
	private double mouseX = Double.NaN;
	private double mouseY;
	/** The key was still down when the last wheel closed: its repeats must not open another one. */
	private static boolean waitForRelease;
	/** The key that opened the wheel has been let go since (or the wheel is not tied to a key). */
	private boolean keyReleased;

	// The wheel: centre, radius of the ring of tiles, side of a tile, radius of the hub in the middle (the dead zone).
	private int cx;
	private int cy;
	private int ring;
	private int tile;
	private int hubR;

	// The list of looks for a free place: the place it is for (-1 = closed), the looks, the grid and where it is scrolled to.
	private int pickSlot = -1;
	private List<SkinPreset> pool = List.of();
	private int pickCursor;
	private int pickScroll;
	private int pkX;
	private int pkY;
	private int pkW;
	private int pkH;
	private int pkCols = 1;
	private int pkCw;
	private int pkCh;
	private int pkRows = 1;

	/** The wheel of a key held down. */
	public QuickSwitchScreen() {
		this(true);
	}

	/** {@code held} false: a wheel with no key behind it, which does not close when nothing is held (tests). */
	public QuickSwitchScreen(boolean held) {
		super(Component.translatable("skinset.quick.title"));
		this.held = held;
		this.keyReleased = !held;
		store.reloadIfChanged();
	}

	private void refreshSlots() {
		slots = Wheel.slots(settings, store.all());
	}

	@Override
	protected void init() {
		refreshSlots();
		SkinPreset worn = AppearanceService.worn();
		if (!placed) {
			int at = Math.max(0, slots.indexOf(worn));
			page = at / SLOTS; // the wheel opens on the page of the look worn
			cursor = at % SLOTS;
			placed = true;
		}
		page = Math.min(page, Wheel.MAX_PAGES - 1);
		if (aim == Aim.MOUSE) {
			aim = Aim.NONE; // the window was resized: the tiles moved from under the mouse
		}
		firstMouseX = Double.NaN;

		// A wheel in the middle of the view: about half of the window's short side across, so it never covers the game.
		int shortSide = Math.min(width, height);
		ring = Math.max(36, Math.min(84, Math.round(shortSide * 0.20f)));
		tile = Math.round(ring * 0.62f);
		hubR = Math.max(18, Math.round(ring * 0.50f)); // room for the two page arrows and the page number
		cx = width / 2;
		cy = height / 2;

		// The list of looks for a free place takes the whole window but its title line and the line of keys.
		pkX = 8;
		pkY = 24;
		pkW = width - 16;
		pkH = height - 24 - 24;
		pkCols = Math.max(2, (pkW + PICK_GAP) / (54 + PICK_GAP));
		pkCw = (pkW - (pkCols - 1) * PICK_GAP) / pkCols;
		pkCh = Math.max(46, Math.min(90, pkCw * 2));
		pkRows = Math.max(1, (pkH + PICK_GAP) / (pkCh + PICK_GAP));
		pool = LookLists.quick(store.all(), Integer.MAX_VALUE);
		pickCursor = Math.max(0, Math.min(pickCursor, pool.size() - 1));
		keepPickCursorVisible();
	}

	/** Set once the first init has put the cursor on the worn look (a resize keeps where it is). */
	private boolean placed;

	/** Half the width of the plate behind the tiles. */
	private int plateR() {
		return ring + (int) (tile * 0.72) + 3;
	}

	// ---------------------------------------------------------------- places and pages

	/** The look in place {@code i} (0 to 7) of the page shown, or null for a free place. */
	private SkinPreset slotAt(int i) {
		int g = page * SLOTS + i;
		return g >= 0 && g < slots.size() ? slots.get(g) : null;
	}

	/** The number of the place on the whole wheel, for {@link Wheel#set}. */
	private int globalSlot(int i) {
		return page * SLOTS + i;
	}

	/** Pages the player can turn to: the ones with places in use, and one more after a page that has a look on it. */
	private int pageCount() {
		int used = Wheel.pages(slots);
		boolean lastHasLook = false;
		for (int i = (used - 1) * SLOTS; i < slots.size(); i++) {
			lastHasLook |= slots.get(i) != null;
		}
		return Math.min(Wheel.MAX_PAGES, Math.max(page + 1, lastHasLook ? used + 1 : used));
	}

	/** Turns to another page (the places are not aimed at any more: they are other places now). */
	private void turn(int by) {
		int to = Math.max(0, Math.min(pageCount() - 1, page + by));
		if (to != page) {
			page = to;
			if (aim == Aim.MOUSE) {
				aim = Aim.NONE;
				firstMouseX = mouseX; // the mouse must move again to aim at the new page
				firstMouseY = mouseY;
			}
		}
	}

	/** Left (-1) and right (1) page arrows sit in the hub, either side of the page number. */
	private int arrowX(int dir) {
		return cx + dir * (hubR - 8);
	}

	private boolean overArrow(int dir, double mx, double my) {
		return Math.abs(mx - arrowX(dir)) <= 6 && Math.abs(my - cy) <= 8;
	}

	private int tileX(int i) {
		return cx + (int) Math.round(ring * Math.cos(-Math.PI / 2 + i * Math.PI / 4)) - tile / 2;
	}

	private int tileY(int i) {
		return cy + (int) Math.round(ring * Math.sin(-Math.PI / 2 + i * Math.PI / 4)) - tile / 2;
	}

	/** The place a point is in by its direction from the centre: -1 inside the hub (the dead zone). 0 is the top, going clockwise. */
	private int sectorAt(double mx, double my) {
		if (Double.isNaN(mx)) {
			return -1;
		}
		double dx = mx - cx;
		double dy = my - cy;
		if (Math.hypot(dx, dy) < hubR) {
			return -1;
		}
		double a = Math.atan2(dy, dx) + Math.PI / 2;
		return Math.floorMod((int) Math.round(a / (Math.PI / 4)), SLOTS);
	}

	/** The place under a click: like {@link #sectorAt}, but not far outside the ring. */
	private int sectorHit(double mx, double my) {
		return Math.hypot(mx - cx, my - cy) <= ring + tile ? sectorAt(mx, my) : -1;
	}

	/** The place the player is on right now: the cursor of the keys, or the mouse's direction. -1 when neither. */
	private int target() {
		return aim == Aim.KEYS ? cursor : aim == Aim.MOUSE ? sectorAt(mouseX, mouseY) : sectorHit(mouseX, mouseY);
	}

	/** Moves the cursor one place round the wheel. */
	private void step(int by) {
		jump(Math.floorMod(cursor + by, SLOTS));
	}

	/** Moves the cursor to a place and tells the narrator which one: "Name, 3 of 6". */
	private void jump(int slot) {
		aim = Aim.KEYS;
		cursor = slot;
		SkinPreset p = slotAt(slot);
		Ui.say(Ui.itemNarration(p != null ? Component.literal(p.name) : Component.translatable("skinset.quick.free_hint"), slot, SLOTS));
	}

	/** A place was chosen: a look in it is worn, a free one opens the list of looks to put there. */
	private void activate(int slot) {
		if (slot < 0 || slot >= SLOTS) {
			return;
		}
		SkinPreset p = slotAt(slot);
		if (p != null) {
			wear(p);
		} else {
			openPicker(slot);
		}
	}

	private void empty(int slot) {
		if (slot >= 0 && slot < SLOTS && slotAt(slot) != null) {
			Wheel.set(settings, store.all(), globalSlot(slot), null);
			refreshSlots();
		}
	}

	// ---------------------------------------------------------------- wearing

	/** Puts the look on (here at once, the account in the background) and goes back to the game. */
	private void wear(SkinPreset p) {
		if (p == null) {
			return;
		}
		if (p == AppearanceService.worn()) {
			onClose(); // already on: nothing to send to the account again
			return;
		}
		AppearanceService.apply(p);
		minecraft.gui.hud.setOverlayMessage(Component.translatable("skinset.quick.worn", p.name), false);
		onClose();
	}

	private void wearRandom() {
		wear(LookLists.random(store.all(), AppearanceService.worn(), new java.util.Random()));
	}

	/**
	 * The place that letting go of the key would use: the one the keys or the wheel stopped on, or the one the mouse is
	 * pointing at right now (moving it into the hub takes the choice back). -1 when the player has not aimed at anything.
	 */
	private int aimedSlot() {
		if (pickSlot >= 0) {
			return -1;
		}
		return aim == Aim.KEYS ? cursor : aim == Aim.MOUSE ? sectorAt(mouseX, mouseY) : -1;
	}

	/** The look at {@link #aimedSlot}, or null (nothing aimed at, or a free place). */
	private SkinPreset aimed() {
		int s = aimedSlot();
		return s >= 0 ? slotAt(s) : null;
	}

	/** The key was let go (or the window lost the focus): wear what is aimed at, or just close. */
	private void finishHold() {
		if (!held) {
			return;
		}
		if (minecraft == null || !minecraft.isWindowActive() || pickSlot >= 0) {
			if (pickSlot < 0) {
				onClose(); // a release the system made up because the window lost the focus: wear nothing
			}
			return;
		}
		int slot = aimedSlot();
		if (slot < 0) {
			onClose(); // a tap, or a hold that aimed at nothing: nothing changes
			return;
		}
		SkinPreset p = slotAt(slot);
		if (p != null) {
			wear(p);
		} else {
			held = false; // the list of looks stays open until one is chosen
			openPicker(slot);
		}
	}

	// ---------------------------------------------------------------- the list of looks for a free place

	private void openPicker(int slot) {
		pickSlot = slot;
		pool = LookLists.quick(store.all(), Integer.MAX_VALUE);
		SkinPreset here = slotAt(slot);
		pickCursor = Math.max(0, pool.indexOf(here));
		pickScroll = 0;
		keepPickCursorVisible();
	}

	private void closePicker() {
		pickSlot = -1;
		if (!held) {
			onClose(); // the wheel was only there for this list
		}
	}

	private void keepPickCursorVisible() {
		int row = pickCursor / pkCols;
		int rows = (pool.size() + pkCols - 1) / pkCols;
		pickScroll = Math.max(0, Math.min(pickScroll, Math.max(0, rows - pkRows)));
		if (row < pickScroll) {
			pickScroll = row;
		} else if (row >= pickScroll + pkRows) {
			pickScroll = row - pkRows + 1;
		}
	}

	private void movePick(int by) {
		if (pool.isEmpty()) {
			return;
		}
		moveCursorTo(pickCursor + by);
	}

	private void moveCursorTo(int to) {
		pickCursor = Math.max(0, Math.min(pool.size() - 1, to));
		keepPickCursorVisible();
		Ui.say(Ui.itemNarration(Component.literal(pool.get(pickCursor).name), pickCursor, pool.size()));
	}

	private int pickCellAt(double mx, double my) {
		if (mx < pkX || my < pkY || mx >= pkX + pkW || my >= pkY + pkH) {
			return -1;
		}
		int col = (int) ((mx - pkX) / (pkCw + PICK_GAP));
		int row = (int) ((my - pkY) / (pkCh + PICK_GAP));
		if (col >= pkCols || row >= pkRows || mx >= pkX + col * (pkCw + PICK_GAP) + pkCw || my >= pkY + row * (pkCh + PICK_GAP) + pkCh) {
			return -1;
		}
		int i = (pickScroll + row) * pkCols + col;
		return i < pool.size() ? i : -1;
	}

	/** The look is put in the place the list was opened for, and the wheel closes. */
	private void choose(SkinPreset p) {
		if (p != null) {
			Wheel.set(settings, store.all(), globalSlot(pickSlot), p);
			refreshSlots();
			cursor = pickSlot;
			minecraft.gui.hud.setOverlayMessage(Component.translatable("skinset.wheel.added", p.name), false);
		}
		pickSlot = -1;
		onClose();
	}

	// ---------------------------------------------------------------- input

	@Override
	public void mouseMoved(double x, double y) {
		mouseX = x;
		mouseY = y;
		if (Double.isNaN(firstMouseX)) {
			firstMouseX = x;
			firstMouseY = y;
		}
		// The game puts the mouse in the middle of a new screen (the hub, where nothing is aimed at); a nudge is not a choice.
		if (aim == Aim.MOUSE || Math.hypot(x - firstMouseX, y - firstMouseY) >= AIM_DISTANCE) {
			int s = sectorAt(x, y);
			if (s >= 0) {
				cursor = s; // the mouse and the keys move one and the same cursor
				aim = Aim.MOUSE;
			}
		}
		super.mouseMoved(x, y);
	}

	/** Is the key that opens the wheel a key of the keyboard, and down right now? False for a mouse button or an unreadable binding. */
	private static boolean keyDown() {
		try {
			InputConstants.Key bound = InputConstants.getKey(ScreenHooks.QUICK.saveString());
			return bound.getType() == InputConstants.Type.KEYBOARD && InputConstants.isKeyDown(bound.getValue());
		} catch (RuntimeException e) {
			return false;
		}
	}

	/** Is the key that opens the wheel on the keyboard (so that asking the keyboard tells whether it is still down)? */
	private static boolean boundToKeyboard() {
		try {
			return InputConstants.getKey(ScreenHooks.QUICK.saveString()).getType() == InputConstants.Type.KEYBOARD;
		} catch (RuntimeException e) {
			return false;
		}
	}

	/**
	 * True while the key that opened the last wheel has not been let go since that wheel closed (a look was clicked
	 * with the key still held): its repeats are then not a new press.
	 */
	public static boolean waitingForRelease() {
		if (waitForRelease && !keyDown()) {
			waitForRelease = false;
		}
		return waitForRelease;
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (pickSlot >= 0) {
			int cell = pickCellAt(event.x(), event.y());
			if (cell >= 0 && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
				choose(pool.get(cell));
			} else {
				closePicker(); // a click beside the looks, or a right click: away
			}
			return true;
		}
		if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
			for (int dir = -1; dir <= 1; dir += 2) {
				if (overArrow(dir, event.x(), event.y())) {
					turn(dir); // the page arrows in the hub
					return true;
				}
			}
		}
		int slot = sectorHit(event.x(), event.y());
		if (slot >= 0 && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
			activate(slot);
			return true;
		}
		if (slot >= 0 && event.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
			empty(slot);
			return true;
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		// A wheel opened by a mouse button: letting that button go is the release.
		if (held && !keyReleased && !boundToKeyboard() && ScreenHooks.QUICK.matchesMouse(event)) {
			keyReleased = true;
			finishHold();
			return true;
		}
		return super.mouseReleased(event);
	}

	@Override
	public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
		if (scrollY != 0) {
			if (pickSlot >= 0) {
				int rows = (pool.size() + pkCols - 1) / pkCols;
				pickScroll = Math.max(0, Math.min(Math.max(0, rows - pkRows), pickScroll + (scrollY > 0 ? -1 : 1)));
			} else {
				step(scrollY > 0 ? -1 : 1);
			}
			return true;
		}
		return super.mouseScrolled(x, y, scrollX, scrollY);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		int key = event.key();
		if (ScreenHooks.OPEN.matches(event)) { // first, so that it works even when bound to a number
			minecraft.setScreenAndShow(new SkinSetScreen(null));
			return true;
		}
		if (ScreenHooks.QUICK.matches(event)) {
			if (keyReleased) {
				onClose(); // a second press closes; while the key is still held these are only its repeats
			}
			return true;
		}
		if (pickSlot >= 0) {
			switch (key) {
				case InputConstants.KEY_ESCAPE -> closePicker();
				case InputConstants.KEY_LEFT -> movePick(-1);
				case InputConstants.KEY_RIGHT -> movePick(1);
				case InputConstants.KEY_UP -> movePick(-pkCols);
				case InputConstants.KEY_DOWN -> movePick(pkCols);
				case InputConstants.KEY_HOME -> moveCursorTo(0);
				case InputConstants.KEY_END -> moveCursorTo(pool.size() - 1);
				default -> {
					if (Ui.activates(event)) {
						choose(pickCursor < pool.size() ? pool.get(pickCursor) : null);
					}
				}
			}
			return true;
		}
		if (key >= InputConstants.KEY_1 && key <= InputConstants.KEY_1 + SLOTS - 1) {
			activate(key - InputConstants.KEY_1);
			return true;
		}
		switch (key) {
			case InputConstants.KEY_LEFT, InputConstants.KEY_UP -> step(-1);
			case InputConstants.KEY_RIGHT, InputConstants.KEY_DOWN, InputConstants.KEY_TAB -> step(1);
			case InputConstants.KEY_HOME -> jump(0);
			case InputConstants.KEY_END -> jump(SLOTS - 1);
			case InputConstants.KEY_DELETE -> empty(aim == Aim.NONE ? -1 : aim == Aim.MOUSE ? target() : cursor);
			case InputConstants.KEY_Q, InputConstants.KEY_PAGEUP -> turn(-1);
			case InputConstants.KEY_E, InputConstants.KEY_PAGEDOWN -> turn(1);
			case InputConstants.KEY_R -> wearRandom();
			case InputConstants.KEY_Z, InputConstants.KEY_BACKSPACE -> wear(AppearanceService.previous());
			default -> {
				if (Ui.activates(event)) { // Enter, numpad Enter or Space
					activate(aim == Aim.MOUSE ? target() : cursor);
					return true;
				}
				return super.keyPressed(event);
			}
		}
		return true;
	}

	@Override
	public boolean keyReleased(KeyEvent event) {
		if (!keyReleased && ScreenHooks.QUICK.matches(event)) {
			keyReleased = true;
			finishHold();
			return true;
		}
		return super.keyReleased(event);
	}

	@Override
	public void tick() {
		if (keyReleased || !held) {
			return;
		}
		// A tap can end before the wheel is on screen, and then its release never arrives here: ask the keyboard itself.
		// A window that lost focus ends the hold too, without wearing anything.
		if ((boundToKeyboard() && !keyDown()) || !minecraft.isWindowActive()) {
			keyReleased = true;
			finishHold();
		}
	}

	// ---------------------------------------------------------------- drawing

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		if (pickSlot >= 0 || minecraft.level == null) {
			super.extractBackground(g, mouseX, mouseY, partialTick); // in the game the wheel leaves the view as it is: no dimming
		}
		if (pickSlot >= 0) {
			Ui.panel(g, pkX - 4, pkY - 4, pkW + 8, pkH + 8);
		} else {
			// The plate, the track the tiles sit on, and the hub: all round, but drawn in square pixels like the rest of the game.
			int plate = plateR();
			pixelDisc(g, cx, cy, plate, Ui.PANEL);
			pixelRing(g, cx, cy, plate, 1, Ui.BORDER);
			pixelRing(g, cx, cy, ring + 1, 2, 0x28FFFFFF);
			pixelDisc(g, cx, cy, hubR, Ui.CONTROL);
			pixelRing(g, cx, cy, hubR, 1, Ui.BORDER);
		}
	}

	/** A filled disc in square pixels: one row at a time, no smoothing. */
	private static void pixelDisc(GuiGraphicsExtractor g, int cx, int cy, int r, int color) {
		for (int dy = -r; dy <= r; dy++) {
			int half = (int) Math.round(Math.sqrt((double) r * r - (double) dy * dy));
			g.fill(cx - half, cy + dy, cx + half + 1, cy + dy + 1, color);
		}
	}

	/** A ring in square pixels, {@code thick} pixels wide, its outside edge at radius {@code r}. */
	private static void pixelRing(GuiGraphicsExtractor g, int cx, int cy, int r, int thick, int color) {
		int inner = r - thick;
		for (int dy = -r; dy <= r; dy++) {
			int outerHalf = (int) Math.round(Math.sqrt((double) r * r - (double) dy * dy));
			if (Math.abs(dy) >= inner) {
				g.fill(cx - outerHalf, cy + dy, cx + outerHalf + 1, cy + dy + 1, color);
				continue;
			}
			int innerHalf = (int) Math.round(Math.sqrt((double) inner * inner - (double) dy * dy));
			g.fill(cx - outerHalf, cy + dy, cx - innerHalf, cy + dy + 1, color);
			g.fill(cx + innerHalf + 1, cy + dy, cx + outerHalf + 1, cy + dy + 1, color);
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(g, mouseX, mouseY, partialTick);
		SkinPreset worn = AppearanceService.worn();
		if (pickSlot >= 0) {
			Ui.text(g, font, Component.translatable("skinset.quick.pick", pickSlot + 1), 8, 9, width - 16, Ui.accent());
			drawPicker(g, mouseX, mouseY, worn);
			Ui.centered(g, font, Component.translatable("skinset.quick.pick_hint"), width / 2, height - 16, width - 12, Ui.DIM);
			return;
		}
		int lit = target();
		for (int i = 0; i < SLOTS; i++) {
			drawTile(g, i, slotAt(i), i == lit, worn);
		}
		drawHub(g, lit);
		drawCaption(g, lit, worn);
	}

	/** One line under the plate: what letting go will do, or what the keys are. */
	private void drawCaption(GuiGraphicsExtractor g, int lit, SkinPreset worn) {
		int y = Math.min(cy + plateR() + 4, height - 12);
		int w = Math.min(width - 12, 2 * plateR() + 80);
		if (store.all().isEmpty()) {
			Ui.centered(g, font, Component.translatable("skinset.quick.empty"), cx, y, w, Ui.MUTED);
			return;
		}
		int slot = aimedSlot();
		if (slot < 0 && lit >= 0 && slotAt(lit) != null) {
			slot = lit; // the look under the mouse before the mouse has really moved
		}
		if (slot >= 0 && slotAt(slot) == null) {
			Ui.centered(g, font, Component.translatable("skinset.quick.free_hint"), cx, y, w, Ui.MUTED);
		} else if (slot >= 0) {
			SkinPreset p = slotAt(slot);
			Ui.centered(g, font, Component.literal(p.name), cx, y, w, p == worn ? Ui.accent() : Ui.TEXT);
		} else {
			Ui.centered(g, font, Component.translatable("skinset.quick.hint"), cx, y, w, Ui.DIM);
		}
	}

	private void drawTile(GuiGraphicsExtractor g, int i, SkinPreset p, boolean lit, SkinPreset worn) {
		int x = tileX(i);
		int y = tileY(i);
		CardGrid.drawCardBase(g, x, y, tile, tile, lit);
		if (lit) {
			g.fill(x, y, x + tile, y + tile, Ui.selected());
			g.outline(x, y, tile, tile, Ui.accent());
			g.outline(x + 1, y + 1, tile - 2, tile - 2, Ui.accent()); // two pixels of accent
		}
		if (tile >= 28) {
			g.text(font, String.valueOf(i + 1), x + 2, y + 2, lit ? Ui.TEXT : Ui.DIM, false);
		}
		if (p == null) {
			int arm = Math.max(2, tile / 6);
			int mx = x + tile / 2;
			int my = y + tile / 2;
			int color = lit ? Ui.MUTED : Ui.DIM;
			g.fill(mx - arm, my - 1, mx + arm + 1, my + 1, color);
			g.fill(mx - 1, my - arm, mx + 1, my + arm + 1, color);
			return;
		}
		if (p == worn) {
			g.fill(x + 1, y + tile - 3, x + tile - 1, y + tile - 1, Ui.accent()); // the worn bar of the cards
		}
		var tex = textures.textureOf(p);
		if (tex != null) {
			figure.draw(g, tex, p.slim(), x, tile, y + 2, y + tile - 3, lit);
		}
	}

	/** The middle of the wheel: the page arrows with the page number between them, and a short line to the place aimed at. */
	private void drawHub(GuiGraphicsExtractor g, int lit) {
		int pages = pageCount();
		drawArrow(g, -1, page > 0);
		drawArrow(g, 1, page < pages - 1);
		String number = (page + 1) + "/" + pages;
		if (pages > 1 && font.width(number) <= 2 * (hubR - 11)) {
			g.text(font, number, cx - font.width(number) / 2, cy - font.lineHeight / 2, Ui.TEXT, false);
		}
		if (lit < 0) {
			return;
		}
		double a = lit * Math.PI / 4;
		int color = Ui.accent() | 0xFF000000;
		for (double r = hubR * 0.2; r <= hubR * 0.5; r += 2) {
			int px = cx + (int) Math.round(Math.sin(a) * r);
			int py = cy - (int) Math.round(Math.cos(a) * r);
			g.fill(px - 1, py - 1, px + 1, py + 1, color);
		}
	}

	/** A page arrow in square pixels (7 high, 4 wide), pointing left (dir -1) or right (1); dim when there is no page that way. */
	private void drawArrow(GuiGraphicsExtractor g, int dir, boolean enabled) {
		boolean hover = overArrow(dir, mouseX, mouseY);
		int color = !enabled ? Ui.DIM : hover ? Ui.accent() | 0xFF000000 : Ui.TEXT;
		int x = arrowX(dir);
		for (int k = 0; k < 4; k++) { // from the tip: 1, 3, 5, 7 pixels high
			int col = dir < 0 ? x - 2 + k : x + 1 - k;
			g.fill(col, cy - k, col + 1, cy + k + 1, color);
		}
	}

	private void drawPicker(GuiGraphicsExtractor g, int mouseX, int mouseY, SkinPreset worn) {
		if (pool.isEmpty()) {
			Ui.centered(g, font, Component.translatable("skinset.quick.empty"), width / 2, pkY + pkH / 2 - 4, pkW, Ui.MUTED);
			return;
		}
		int hover = pickCellAt(mouseX, mouseY);
		SkinPreset here = slotAt(pickSlot);
		for (int row = 0; row < pkRows; row++) {
			for (int col = 0; col < pkCols; col++) {
				int i = (pickScroll + row) * pkCols + col;
				if (i >= pool.size()) {
					return;
				}
				SkinPreset p = pool.get(i);
				int x = pkX + col * (pkCw + PICK_GAP);
				int y = pkY + row * (pkCh + PICK_GAP);
				boolean lit = i == hover || (hover < 0 && i == pickCursor);
				CardGrid.drawCardBase(g, x, y, pkCw, pkCh, lit);
				CardGrid.drawStates(g, x, y, pkCw, pkCh, p == here || i == pickCursor && hover < 0, false, p == worn, false, lit);
				var tex = textures.textureOf(p);
				if (tex != null) {
					figure.draw(g, tex, p.slim(), x, pkCw, y + 3, y + pkCh - 14, lit);
				}
				if (p.favorite) {
					// On the worn card the green check has the corner (see CardGrid.drawStates): the star stands left of it.
					int right = p == worn && pkCw >= 40 ? 14 : 3;
					Icon.STAR.draw(g, x + pkCw - right - Icon.STAR.w, y + 3, Ui.accent() | 0xFF000000);
				}
				Ui.centered(g, font, Component.literal(p.name), x + pkCw / 2, y + pkCh - 12, pkCw - 4, CardGrid.nameColor(p == worn, lit, false, lit));
			}
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false; // a glance at the wheel must not stop a single-player world
	}

	@Override
	public void removed() {
		waitForRelease = keyDown();
		textures.releaseAll();
	}
}
