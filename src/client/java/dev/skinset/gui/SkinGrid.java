package dev.skinset.gui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.skinset.core.PresetStore;
import dev.skinset.core.SkinPreset;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The library: skins as 3D figures, grouped in folders that can hold folders. At each level the cards are the folders
 * (each showing what is inside), the skins that are not in a folder, then "add a skin" and "new folder"; inside a
 * folder there is a way back first. Left click wears a look, right click opens its menu (a folder has its own),
 * Ctrl + right click marks it (several can be marked, to delete or move them together), arrow keys move the selection
 * and Enter wears the selected look. Looks and folders are dragged: onto a folder to put them in it, onto the edge
 * of a card to put them before or after it, onto a name in the path above to move them there. A search looks in
 * every folder.
 */
final class SkinGrid extends CardGrid {
	/** What the screen does for the grid. */
	interface Actions {
		void select(SkinPreset p);

		void apply(SkinPreset p);

		void edit(SkinPreset p);

		/** Right click on a look (or the keyboard): its menu, at a screen point. Without one, the editor opens. */
		default void cardMenu(SkinPreset p, int x, int y) {
			edit(p);
		}

		/** Ctrl + right click: mark or unmark, and show it in the preview without wearing it. */
		void toggleMark(SkinPreset p);

		/** A click on the star of a card: give or take the star. */
		void toggleFavorite(SkinPreset p);

		/** A click on the wheel mark of a card: put the look on the quick-switch wheel, or take it off. */
		void toggleWheel(SkinPreset p);

		boolean marked(SkinPreset p);

		void addSkin();

		/** Makes a folder inside the open one. */
		void newFolder();

		/** Right click on a folder card: its menu (open, rename, delete). */
		void folderMenu(String folder, int x, int y);

		/** The looks marked right now, in library order. */
		List<SkinPreset> markedList();

		/** Dropped on a folder card or a name in the path (a null folder means the top level). */
		void moveTo(List<SkinPreset> looks, String folder);

		/** A folder dropped on another folder (or on the path): it goes inside. */
		void moveFolder(String folder, String into);

		/** Looks or a folder dropped on the side of another card: they go before or after it ("s:id" or "f:path" keys). */
		void reorderItems(List<String> keys, String targetKey, boolean after);

		/** Right click on the empty space of the grid, at a screen point. */
		void emptyMenu(int x, int y);
	}

	/** What the library shows: everything in its folders, or a flat list of the favourites or of what was worn lately. */
	enum View { ALL, FAVORITES, RECENT }

	/** How many looks the "recent" view shows. */
	static final int RECENT_MAX = 24;

	private enum Kind { SKIN, FOLDER, BACK, ADD_SKIN, ADD_FOLDER }

	private record Entry(Kind kind, SkinPreset skin, String folder) {
	}

	/** Dropping on this outer share of a folder card's width puts the folder before or after it instead of inside it. */
	private static final double EDGE = 0.28;

	private final PresetStore store;
	private final SkinTextures textures;
	private final Actions actions;
	private final CardFigure figure = new CardFigure();
	private final List<Entry> entries = new ArrayList<>();
	private Set<String> duplicates = new HashSet<>();
	/** The ids of the looks on the quick-switch wheel, worked out once a frame. */
	private final Set<String> wheelIds = new HashSet<>();
	private SkinPreset selected;
	private SkinPreset applied;
	private String query = "";
	private String folder;
	private View view = View.ALL;
	private Breadcrumbs crumbs;

	SkinGrid(Font font, PresetStore store, SkinTextures textures, Actions actions) {
		super(font);
		this.store = store;
		this.textures = textures;
		this.actions = actions;
		refilter();
	}

	void setCrumbs(Breadcrumbs crumbs) {
		this.crumbs = crumbs;
	}

	void setSelected(SkinPreset p) {
		selected = p;
	}

	void setApplied(SkinPreset p) {
		applied = p;
	}

	void setQuery(String q) {
		query = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
		refilter();
		scrollToTop();
	}

	/** The folder being shown (a path), or null at the top level. */
	String folder() {
		return folder;
	}

	View view() {
		return view;
	}

	/** Switches the view; the open folder is kept for coming back to "all". */
	void setView(View v) {
		if (view != v) {
			view = v;
			markedFolders.clear();
			refilter();
			scrollToTop();
		}
	}

	/** A flat list (a search or one of the short views): no folders, and nothing can be put in an order. */
	private boolean flat() {
		return !query.isEmpty() || view != View.ALL;
	}

	void openFolder(String path) {
		view = View.ALL; // a folder is a place in the whole library
		folder = path;
		markedFolders.clear();
		refilter();
		scrollToTop();
	}

	/** Call after the underlying list changed (added, deleted, moved, reloaded). */
	void refilter() {
		entries.clear();
		duplicates = store.duplicateIds();
		if (folder != null && store.folders().stream().noneMatch(f -> f.equalsIgnoreCase(folder))) {
			folder = null; // the folder was deleted
		}
		if (!query.isEmpty() || view != View.ALL) {
			// A search looks in the open section: the whole library only in "All", the favourites or the recent ones in theirs.
			List<SkinPreset> list = view == View.ALL ? store.all()
					: view == View.FAVORITES ? dev.skinset.core.LookLists.favorites(store.all())
					: dev.skinset.core.LookLists.recent(store.all(), RECENT_MAX);
			for (SkinPreset p : list) {
				if (query.isEmpty() || p.matches(query)) {
					entries.add(new Entry(Kind.SKIN, p, null));
				}
			}
			return;
		}
		if (folder != null) {
			entries.add(new Entry(Kind.BACK, null, null));
		}
		// Folders and skins in one order, so they can be mixed.
		for (String key : store.levelKeys(folder)) {
			if (key.startsWith("f:")) {
				entries.add(new Entry(Kind.FOLDER, null, key.substring(2)));
			} else {
				SkinPreset p = store.byId(key.substring(2));
				if (p != null) {
					entries.add(new Entry(Kind.SKIN, p, null));
				}
			}
		}
		entries.add(new Entry(Kind.ADD_SKIN, null, null));
		entries.add(new Entry(Kind.ADD_FOLDER, null, null));
		markedFolders.retainAll(store.childFolders(folder)); // folders that went away lose their mark
	}

	/** How many looks the current view shows. */
	int visibleCount() {
		return (int) entries.stream().filter(e -> e.kind == Kind.SKIN).count();
	}

	@Override
	int cardCount() {
		return entries.size();
	}

	@Override
	int selectedIndex() {
		for (int i = 0; i < entries.size(); i++) {
			if (entries.get(i).skin != null && entries.get(i).skin == selected) {
				return i;
			}
		}
		return -1;
	}

	@Override
	Component cardName(int index) {
		return entries.get(index).skin != null ? Component.literal(entries.get(index).skin.name) : null;
	}

	private SkinPreset pressed;
	private String pressedFolder;
	private double pressX;
	private double pressY;
	private List<SkinPreset> carried = List.of();
	/** The folders being dragged (one, or all the marked ones). */
	private List<String> carriedFolders = List.of();
	/** Folders marked with Ctrl + click, to be dragged together (like the marked looks). */
	private final Set<String> markedFolders = new java.util.LinkedHashSet<>();
	private boolean dragging;
	private int lastCell = -1;
	private boolean lastLeft;
	private long lastClickAt;
	private boolean menuFromKeys;

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		int cell = cellAt(event.x(), event.y());
		boolean left = event.button() == InputConstants.MOUSE_BUTTON_LEFT;
		pressed = cell >= 0 && entries.get(cell).kind == Kind.SKIN && left ? entries.get(cell).skin : null;
		boolean modifier = event.hasControlDown() || event.hasShiftDown();
		pressedFolder = cell >= 0 && entries.get(cell).kind == Kind.FOLDER && left && !flat() && !modifier ? entries.get(cell).folder : null;
		pressX = event.x();
		pressY = event.y();
		dragging = false;
		return super.mouseClicked(event, doubleClick);
	}

	/** Is anything marked (looks or folders)? Worked out once a frame, because every card asks. */
	private boolean anyMarks;

	private void setDropping(boolean on) {
		if (crumbs != null) {
			crumbs.setDropping(on);
		}
	}

	/** A look (or all the marked ones, when it is one of them) or a folder is being dragged. */
	@Override
	boolean dragged(MouseButtonEvent event) {
		if (pressed == null && pressedFolder == null) {
			return false;
		}
		if (!dragging && Math.hypot(event.x() - pressX, event.y() - pressY) > 5) {
			// Pressing one of the marked cards takes every marked card, looks and folders together.
			List<SkinPreset> marked = actions.markedList();
			boolean group = pressed != null ? marked.contains(pressed) : markedFolders.contains(pressedFolder);
			if (group) {
				carried = marked;
				carriedFolders = new ArrayList<>(markedFolders);
			} else if (pressed != null) {
				carried = List.of(pressed);
				carriedFolders = List.of();
			} else {
				carried = List.of();
				carriedFolders = List.of(pressedFolder);
			}
			dragging = true;
			setDropping(true);
		}
		return dragging;
	}

	@Override
	boolean released(MouseButtonEvent event) {
		if (!dragging) {
			String folderPressed = pressedFolder;
			pressed = null;
			pressedFolder = null;
			if (folderPressed != null) {
				// A folder opens on release, so it can still be dragged instead.
				int cell = cellAt(event.x(), event.y());
				if (cell >= 0 && entries.get(cell).kind == Kind.FOLDER && folderPressed.equals(entries.get(cell).folder)) {
					openFolder(folderPressed);
				}
				return true;
			}
			return false;
		}
		dragging = false;
		pressed = null;
		pressedFolder = null;
		setDropping(false);
		List<SkinPreset> looks = carried;
		List<String> moving = carriedFolders;
		int cell = cellAt(event.x(), event.y());
		Drop drop = dropAt(cell, event.x());
		carried = List.of();
		carriedFolders = List.of();
		String crumb = crumbs == null || !crumbs.visible ? null : crumbs.pathAt(event.x(), event.y());
		if (crumb != null) { // dropped on a name in the path above
			putInto(looks, moving, crumb.isEmpty() ? null : crumb);
			return true;
		}
		if (drop == Drop.NONE) {
			return true;
		}
		Entry e = entries.get(cell);
		if (drop == Drop.INTO) {
			putInto(looks, moving, e.kind == Kind.BACK ? PresetStore.parentOf(folder) : e.folder);
			return true;
		}
		List<String> keys = new ArrayList<>();
		moving.forEach(f -> keys.add(PresetStore.folderKey(f)));
		looks.forEach(p -> keys.add(PresetStore.skinKey(p)));
		actions.reorderItems(keys, e.kind == Kind.FOLDER ? PresetStore.folderKey(e.folder) : PresetStore.skinKey(e.skin), drop == Drop.AFTER);
		return true;
	}

	/** Moves everything that was dragged into a folder (null = the top level). */
	private void putInto(List<SkinPreset> looks, List<String> folders, String into) {
		for (String f : folders) {
			actions.moveFolder(f, into);
		}
		markedFolders.clear();
		if (!looks.isEmpty()) {
			actions.moveTo(looks, into);
		}
	}

	boolean hasFolderMarks() {
		return !markedFolders.isEmpty();
	}

	void clearFolderMarks() {
		markedFolders.clear();
	}

	private enum Drop { NONE, INTO, BEFORE, AFTER }

	/**
	 * What a drop at this point means: on the middle of a folder it goes inside, on its sides (or on a skin's left or
	 * right half) it goes before or after that card, on "Back" it goes up a level.
	 */
	private Drop dropAt(int cell, double mouseX) {
		if (cell < 0) {
			return Drop.NONE;
		}
		Entry e = entries.get(cell);
		double at = (mouseX - cellLeft(cell)) / (double) cardW();
		switch (e.kind) {
			case BACK:
				return Drop.INTO;
			case FOLDER:
				if (carriedFolders.stream().anyMatch(e.folder::equalsIgnoreCase)) {
					return Drop.NONE;
				}
				if (flat()) {
					return Drop.INTO;
				}
				return at < EDGE ? Drop.BEFORE : at > 1 - EDGE ? Drop.AFTER : Drop.INTO;
			case SKIN:
				if (flat() || carried.contains(e.skin)) {
					return Drop.NONE;
				}
				return at < 0.5 ? Drop.BEFORE : Drop.AFTER;
			default:
				return Drop.NONE;
		}
	}

	@Override
	void emptyClicked(double x, double y) {
		actions.emptyMenu((int) x, (int) y);
	}

	@Override
	protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		anyMarks = !markedFolders.isEmpty() || !actions.markedList().isEmpty();
		// Which looks are on the wheel, once a frame (not once a card): they carry the wheel mark.
		wheelIds.clear();
		for (SkinPreset p : dev.skinset.core.Wheel.slots(dev.skinset.core.Settings.get(), store.all())) {
			if (p != null) {
				wheelIds.add(p.id);
			}
		}
		super.extractWidgetRenderState(g, mouseX, mouseY, partialTick);
		if (!dragging) {
			return;
		}
		// The drop target lights up: a bar on the side where it will land, or an outline when it goes inside.
		int cell = cellAt(mouseX, mouseY);
		switch (dropAt(cell, mouseX)) {
			case INTO -> g.outline(cellLeft(cell), cellTop(cell), cardW(), cardH(), Ui.accent());
			case BEFORE -> drawInsertMark(g, cell, false);
			case AFTER -> drawInsertMark(g, cell, true);
			default -> { }
		}
		drawCarried(g, mouseX, mouseY, carriedFolders.size() + carried.size());
	}

	/**
	 * Skins: left click selects, two in a row apply, right click opens the card's menu, Ctrl/Shift + click (either button)
	 * marks. Folders open on release (so they can be dragged); a right click on one opens its menu.
	 */
	@Override
	boolean cardClicked(int cell, boolean left, boolean modifier, boolean ignoredDoubleClick) {
		long now = System.currentTimeMillis();
		boolean twice = cell == lastCell && left == lastLeft && now - lastClickAt < 450;
		lastCell = twice ? -1 : cell;
		lastLeft = left;
		lastClickAt = now;
		Entry e = entries.get(cell);
		if (e.kind == Kind.FOLDER && modifier && !flat()) {
			if (!markedFolders.remove(e.folder)) { // Ctrl/Shift + click marks a folder, to drag it with the others
				markedFolders.add(e.folder);
			}
			return true;
		}
		if (e.kind != Kind.SKIN) {
			if (e.kind == Kind.FOLDER && left && !flat()) {
				return true; // opened by released()
			}
			if (left) {
				clicked(cell);
			} else {
				contextClicked(cell, modifier);
			}
			return true;
		}
		if (modifier) {
			actions.toggleMark(e.skin);
		} else if (!left) {
			openCardMenu(e.skin, (int) clickX, (int) clickY);
		} else if (twice) {
			actions.apply(e.skin);
		} else {
			actions.select(e.skin);
		}
		return true;
	}

	private void openCardMenu(SkinPreset p, int x, int y) {
		actions.select(p);
		actions.cardMenu(p, x, y);
	}

	/** Opens the menu of the selected look at the middle of its card, for the keyboard; false when no card shows it. */
	public boolean openMenuForSelected() {
		int cell = selectedIndex();
		if (cell < 0) {
			return false;
		}
		revealNow(cell);
		menuFromKeys = true;
		try {
			openCardMenu(selected, cellLeft(cell) + cardW() / 2, cellTop(cell) + cardH() / 2);
		} finally {
			menuFromKeys = false;
		}
		return true;
	}

	/** True only during a {@link Actions#cardMenu} call made by {@link #openMenuForSelected}. */
	boolean menuFromKeys() {
		return menuFromKeys;
	}

	@Override
	boolean liftEnabled() {
		return !dragging;
	}

	/** The icons a card of the library shows now, top to bottom. */
	private java.util.List<Mark> marksOf(Entry e) {
		if (e.kind == Kind.SKIN) {
			return marksShown(actions.marked(e.skin) || anyMarks, e.skin.favorite, wheelIds.contains(e.skin.id), e.skin.watchPath != null, duplicates.contains(e.skin.id));
		}
		if (e.kind == Kind.FOLDER && !flat()) {
			return marksShown(markedFolders.contains(e.folder) || anyMarks, false, false, false, false);
		}
		return java.util.List.of();
	}

	/** The tick marks a look or a folder (which a plain click would open); the star gives or takes the favourite. */
	@Override
	boolean markClicked(int cell, double inX, double inY) {
		Entry e = entries.get(cell);
		Mark mark = markAt(marksOf(e), inX, inY);
		if (mark == Mark.SELECT && e.kind == Kind.SKIN) {
			actions.toggleMark(e.skin);
		} else if (mark == Mark.SELECT) {
			if (!markedFolders.remove(e.folder)) {
				markedFolders.add(e.folder);
			}
		} else if (mark == Mark.FAVORITE && e.kind == Kind.SKIN) {
			actions.toggleFavorite(e.skin);
		} else if (mark == Mark.WHEEL && e.kind == Kind.SKIN) {
			actions.toggleWheel(e.skin);
		} else {
			return false;
		}
		lastCell = -1; // two clicks on an icon are not a double click on the card
		pressed = null; // nor the start of a drag
		pressedFolder = null; // nor a click that opens the folder
		return true;
	}

	@Override
	void clicked(int index) {
		Entry e = entries.get(index);
		switch (e.kind) {
			case SKIN -> actions.select(e.skin);
			case FOLDER -> openFolder(e.folder);
			case BACK -> openFolder(PresetStore.parentOf(folder));
			case ADD_SKIN -> actions.addSkin();
			case ADD_FOLDER -> actions.newFolder();
		}
	}

	@Override
	void moved(int index) {
		Entry e = entries.get(index);
		if (e.kind == Kind.SKIN) {
			actions.select(e.skin);
		}
	}

	@Override
	void contextClicked(int index, boolean ctrl) {
		Entry e = entries.get(index);
		if (e.kind == Kind.SKIN) {
			openCardMenu(e.skin, (int) clickX, (int) clickY);
		} else if (e.kind == Kind.FOLDER) {
			actions.folderMenu(e.folder, (int) clickX, (int) clickY);
		}
	}

	@Override
	void activated(int index) {
		Entry e = entries.get(index);
		if (e.kind == Kind.SKIN) {
			actions.apply(e.skin);
		}
	}

	@Override
	void drawCard(GuiGraphicsExtractor g, int index, int x, int y, int w, int h, boolean hover) {
		Entry e = entries.get(index);
		int accent = Ui.accent();
		int color = hover ? accent : Ui.MUTED;
		switch (e.kind) {
			case ADD_SKIN -> {
				plus(g, x + w / 2, y + (h - 16) / 2, Math.max(6, w / 6), color);
				label(g, Component.translatable("skinset.add"), x, y, w, h, color);
			}
			case ADD_FOLDER -> {
				int scale = Math.max(3, w / 19); // a little bigger than the plus beside it
				Icon.FOLDER.draw(g, x + (w - Icon.FOLDER.w * scale) / 2, y + (h - 16) / 2 - Icon.FOLDER.h * scale / 2, scale, color | 0xFF000000);
				label(g, Component.translatable("skinset.folder.new"), x, y, w, h, color);
			}
			case BACK -> {
				Ui.centeredText(g, font, "←", x + w / 2, y + (h - 16) / 2 - 4, color);
				label(g, Component.translatable("skinset.folder.back"), x, y, w, h, color);
			}
			case FOLDER -> {
				boolean folderMarked = markedFolders.contains(e.folder);
				drawStates(g, x, y, w, h, false, folderMarked, false, anyMarks, hover);
				drawMarks(g, x, y, folderMarked || anyMarks, folderMarked, false, false, false, false);
				int[] shell = folderShell(g, x, y, w, h, hover, store.countIn(e.folder));
				drawPreview(g, e.folder, shell, hover);
				label(g, Component.literal(PresetStore.leafOf(e.folder)), x, y, w, h, color);
			}
			case SKIN -> drawSkin(g, e.skin, x, y, w, h, hover);
		}
	}

	/**
	 * What is in a folder: up to four skins as the same little 3D figures as on the skin cards, standing straight, each
	 * one overlapping the one before it by half, the first in front. Each figure that stands in front of another casts a
	 * shadow on it from its arms: the figure itself in black at half opacity, moved one pixel to the right, drawn under the figure and
	 * only over the skin behind it. The number in the tab says how many skins there are in all.
	 */
	private void drawPreview(GuiGraphicsExtractor g, String path, int[] shell, boolean hover) {
		List<SkinPreset> looks = store.previewLooks(path, 4);
		int n = looks.size();
		if (n == 0) {
			return;
		}
		int ix = shell[0];
		int iy = shell[1];
		int iw = shell[2];
		int ih = shell[3];
		// Standing straight, a figure is about half its height wide, and each one is moved over by half of that. The
		// height is the largest that lets all of them fit the width of the folder (the box a figure is drawn in is wide,
		// so the figure is scaled by its height and not squeezed by the box).
		double bodyWidth = 0.5;
		double stepOf = bodyWidth / 2;
		int gap = 2; // the skins are moved apart by two pixels more than half
		int height = (int) Math.min(ih, (iw - gap * (n - 1)) / (bodyWidth + stepOf * (n - 1)));
		int step = n == 1 ? 0 : (int) (height * stepOf) + gap;
		int slot = height + 4;
		int top = iy + (ih - height) / 2;
		int visible = (int) (height * bodyWidth);
		int total = visible + step * (n - 1);
		int firstCentre = ix + (iw - total) / 2 + visible / 2;
		int pixel = Math.max(1, height / 32); // how far the shadow is moved: one pixel of the skin
		for (int i = n - 1; i >= 0; i--) { // the first skin is drawn last, so it stands in front
			net.minecraft.resources.Identifier tex = textures.textureOf(looks.get(i));
			if (tex == null) {
				continue;
			}
			int centre = firstCentre + step * i;
			int x = centre - slot / 2;
			if (i < n - 1) {
				// Only over the skin behind, and only from the arms: the width of that skin, the height from shoulders to hands.
				int behindLeft = centre + step - visible / 2;
				g.enableScissor(behindLeft, top + height * 27 / 100, centre + visible / 2 + pixel + 1, top + height * 62 / 100);
				figure.outline(g, tex, looks.get(i).slim(), x, slot, top, top + height, pixel);
				g.disableScissor();
			}
			figure.drawStraight(g, tex, looks.get(i).slim(), x, slot, top, top + height);
		}
	}

	private void drawSkin(GuiGraphicsExtractor g, SkinPreset p, int x, int y, int w, int h, boolean hover) {
		boolean isSelected = p == selected;
		boolean isApplied = p == applied;
		boolean isMarked = actions.marked(p);
		drawStates(g, x, y, w, h, isSelected, isMarked, isApplied, anyMarks, hover);
		net.minecraft.resources.Identifier tex = textures.textureOf(p);
		if (tex != null) {
			if (p.cape != null && !dev.skinset.core.SkinPreset.NO_CAPE.equals(p.cape)) {
				// A cape set for this skin alone hangs behind the figure.
				var cape = dev.skinset.client.CapeChoices.texture(p.cape);
				if (cape != null) {
					figure.drawCape(g, cape.id(), x, w, y + 4, y + h - 16, hover);
				}
			}
			figure.draw(g, tex, p.slim(), x, w, y + 4, y + h - 16, hover);
		}
		// One column down the left edge: the tick (when marking), the star, the eye, the double square; whichever apply.
		drawMarks(g, x, y, isMarked || anyMarks, isMarked, p.favorite, wheelIds.contains(p.id), p.watchPath != null, duplicates.contains(p.id),
				hover || isSelected);
		Ui.centered(g, font, Component.literal(p.name), x + w / 2, y + h - 13, w - 6,
				nameColor(isApplied, isSelected, isMarked, hover));
	}

	private void label(GuiGraphicsExtractor g, Component text, int x, int y, int w, int h, int color) {
		Ui.centered(g, font, text, x + w / 2, y + h - 13, w - 6, color);
	}
}
