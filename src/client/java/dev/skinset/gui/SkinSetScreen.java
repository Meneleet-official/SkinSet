package dev.skinset.gui;

import dev.skinset.client.AppearanceService;
import dev.skinset.client.Audience;
import dev.skinset.client.LibraryTransfer;
import dev.skinset.client.LocalAppearance;
import dev.skinset.core.LibraryBackup;
import dev.skinset.core.PresetStore;
import dev.skinset.core.SafeFiles;
import dev.skinset.core.Settings;
import dev.skinset.core.SkinException;
import dev.skinset.core.SkinPreset;
import dev.skinset.core.SkinSources;
import dev.skinset.core.SkinUploader;
import net.minecraft.util.Util;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.PlayerSkin;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletionException;

/**
 * Left: name, rotatable preview, status and actions. Right: tabs, search and a grid of saved skins.
 * Nothing is ever applied to the account except by an explicit Apply (button, double-click or Enter).
 */
public final class SkinSetScreen extends Screen {
	private static final int MARGIN = 12;
	private static final int ROW = 24;
	private static final long UNDO_MS = 10_000;
	/** SDL scancodes of the two "context menu" keys; InputConstants names neither. */
	private static final int SCANCODE_APPLICATION = 101;
	private static final int SCANCODE_MENU = 118;

	/** The last deleted skin, kept in memory so Delete can be undone. */
	private record Deleted(SkinPreset preset, byte[] png, int index, long at) {
	}

	private final Screen parent;
	private final PresetStore store = PresetStore.get();
	private final SkinTextures textures = new SkinTextures(store);
	private final Settings settings = Settings.get();
	private SkinPreset selected;
	/** Looks removed by the last delete (one or many), so Undo can bring them all back. */
	private final List<Deleted> deleted = new ArrayList<>();
	/** Looks marked with Ctrl + right click, for deleting or moving together. */
	private final Set<SkinPreset> marked = new LinkedHashSet<>();
	private SkinGrid grid;
	private EditBox search;
	private LookPreview preview;
	/** The most spare room left between the status block and the name on a tall stage. */
	private static final int STAGE_GAP = 16;
	/** What just happened, as small icon plates (see Toast). */
	private final Toast toasts = new Toast();
	/** When Wear was pressed: the mannequin flashes and the button shows a tick for a moment. */
	private long pulseAt;
	private String syncSeen = "";
	private Button apply;
	private Button edit;
	private Button undo;
	private Button bulkDelete;
	private Button bulkPack;
	/** Stars the selected look; sits at the end of its name line. */
	private Button star;
	private Button wheelBtn;
	/** The views of the library (all, favourites, recent), right of the path. */
	private final java.util.Map<SkinGrid.View, Ui.FlatButton> viewChips = new java.util.EnumMap<>(SkinGrid.View.class);
	private int leftWidth;
	private int statusTop;
	private int toastY;
	private int jobs;
	/** Who will see the selected look when Wear is pressed (see {@link Audience}), or null when there is nothing to say. */
	private String audienceKey;
	/** Where the caption saying that was drawn (x0, y0, x1, y1), or null when it is not shown. */
	private int[] audienceRect;
	/** A library restore was running at the last tick. */
	private boolean restoring;
	/** How far the restore started here has come, or null. */
	private Component restoreProgress;

	/** What to open on top of the gallery straight away (used by the keyboard shortcuts). */
	public enum Start { NONE, EDIT_ACTIVE, CATALOG, IMPORT }

	private Start start;

	public SkinSetScreen(Screen parent) {
		this(parent, Start.NONE);
	}

	public SkinSetScreen(Screen parent, Start start) {
		super(Component.translatable("skinset.title"));
		this.parent = parent;
		this.start = start;
		store.reloadIfChanged(); // skins added from another game folder show up; another account has its own library
		reportRecovery();
		dev.skinset.client.AccountSkin.check(false, this::accountSkinFound);
		syncSeen = AppearanceService.status() == null ? "" : AppearanceService.status().getString();
		// Opens on the look that is worn, not on the one that was clicked last time (that one is only a preview).
		selected = store.byId(store.appliedId());
		if (selected == null) {
			selected = store.byId(store.selectedId());
		}
		if (selected == null && !store.all().isEmpty()) {
			selected = store.all().get(0);
		}
	}

	@Override
	protected void init() {
		childOpen = false;
		dev.skinset.client.SyncNotice.suppressWhileScreen(true);
		leftWidth = Chrome.stageWidth(this);
		int top = Chrome.contentTop();
		int bottom = Chrome.footerTop(this);
		int tabsEnd = TabBar.add(this, parent, TabBar.Tab.SKINS, true, this::addRenderableWidget);

		// Search lives in the top bar, right of the tabs: one fixed size, wide enough to read its hint, clear of the tabs and the edge.
		String oldQuery = search == null ? "" : search.getValue();
		String keepFolder = grid == null ? null : grid.folder(); // a dialog or a resize must not throw you out of the folder
		SkinGrid.View keepView = grid == null ? SkinGrid.View.ALL : grid.view();
		search = addRenderableWidget(Chrome.searchBox(this, font, tabsEnd, Component.translatable("skinset.search"), 64));
		search.setValue(oldQuery);

		// Bottom bar: Add always in reach (the "+" card is at the end of the grid), a short how-to, every key behind "?", Done.
		Button done = Chrome.button("gui.done", b -> onClose(), this::addRenderableWidget);
		Button add = Chrome.button("skinset.import.short", Ui.Style.PRIMARY,
				b -> openChild(new AddSkinScreen(SkinSetScreen.this, importer())), this::addRenderableWidget);
		Chrome.footer(this, font, List.of(add), List.of(done), 20 + 4); // room for "?" left of Done
		Button help = addRenderableWidget(Ui.button(Component.literal("?"), Ui.Style.ACTION, b -> openHelp()));
		help.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("skinset.help.tooltip")));
		help.setRectangle(20, 20, done.getX() - 4 - 20, done.getY());
		hintLeft = add.getX() + add.getWidth() + Chrome.PAD;
		hintRight = help.getX() - Chrome.PAD;

		// Stage: preview, name, Wear, Edit | Copy | Delete, status. The whole block is centred vertically.
		int inner = leftWidth - 2 * 12;
		// The buttons live in a dock fixed to the bottom of the panel; the preview takes what is left above.
		// On a small screen (a big interface scale) the mannequin gets the room: one row of buttons in the dock (the buttons that
		// belong to marking and to Undo take that row while they are there) and a shorter place for the status.
		tight = (bottom - 8 - 44) - 15 - top - 8 - 26 - 4 < 100;
		dockTop = bottom - 8 - (tight ? 20 : 44);
		int statusBlock = tight ? 0 : 26; // a line of tags and a plate; when tight the plates stand on the bottom of the mannequin
		// Wear and Edit share what the two small buttons (star, wheel) leave; Edit never gets less than its own name needs.
		int smallW = 2 * 20 + 2 * 4;
		int editNeed = Chrome.buttonWidth(font, Component.translatable("skinset.edit"));
		// Everything in one row only while the row is wide enough for all four; on a narrow stage (a big interface scale) the two
		// small buttons go to the row below instead of pushing out of the panel, or, when tight (no row below), to the
		// top right corner of the stage, beside the mannequin.
		smallInRow = inner >= 44 + editNeed + 4 + smallW;
		boolean smallOnStage = tight && !smallInRow;
		int previewHeight = Math.max(60, Math.min(Chrome.PREVIEW_MAX, dockTop - 15 - top - 8 - statusBlock - 4));
		previewHeight = Math.min(previewHeight, (leftWidth - 2 * Chrome.PAD) * 4 / 3); // never wider than the stage
		// Where the small buttons stand in the corner of the stage, the mannequin takes what is left of them (off centre), so it
		// stays clear of them without giving up height for an equally wide strip on the other side.
		int previewRoom = leftWidth - Chrome.PAD - (12 + 20 + 2);
		if (smallOnStage) {
			previewHeight = Math.min(previewHeight, previewRoom * 4 / 3);
		}
		int previewWidth = previewHeight * 3 / 4;
		// Centred, but on a tall stage the mannequin stays near the dock: no more than STAGE_GAP of the spare room goes under it.
		int spare = dockTop - 15 - top - statusBlock - previewHeight;
		int blockTop = top + Math.max(8, spare - Math.min(spare / 2, STAGE_GAP));
		// The line that says who will see the look stands above the mannequin, where there is room for it clear of the glow.
		captionY = !tight && blockTop - 4 >= top + 4 + font.lineHeight ? top + 4 : -1;
		preview = addRenderableWidget(new LookPreview(previewWidth, previewHeight, -35f, this::selectedLook).playful().followHead());
		preview.setX(smallOnStage ? Chrome.PAD + (previewRoom - previewWidth) / 2 : (leftWidth - previewWidth) / 2);
		preview.setY(blockTop);
		nameY = dockTop - 14;
		int rowY = dockTop;
		int half = (inner - 4) / 2;
		apply = Chrome.button("skinset.apply", Ui.Style.PRIMARY, b -> applySelected(), this::addRenderableWidget);
		int avail = smallInRow ? inner - smallW - 4 : inner - 4;
		int editW = smallInRow ? Math.max(editNeed, avail / 2) : avail / 2;
		int applyW = avail - editW;
		apply.setRectangle(applyW, 20, 12, rowY);
		edit = Chrome.button("skinset.edit", b -> openEditor(selected, false), this::addRenderableWidget);
		// Edit, then the star and the wheel button in the same row: small square buttons at its end.
		edit.setRectangle(editW, 20, 12 + applyW + 4, rowY);
		// Undo appears under them for a few seconds after a delete.
		undo = Chrome.button("skinset.undo", b -> undoDelete(), this::addRenderableWidget);
		undo.setRectangle(inner, 20, 12, rowY + (tight ? 0 : 24));
		undo.visible = false;
		int bulkHalf = (inner - 4) / 2;
		bulkDelete = Chrome.button("skinset.delete", Ui.Style.DANGER, b -> confirmDeleteMarked(), this::addRenderableWidget);
		bulkDelete.setRectangle(bulkHalf, 20, 12, rowY + (tight ? 0 : 24));
		bulkPack = Chrome.button("skinset.pack.short", b -> makePack(new ArrayList<>(marked), null, null), this::addRenderableWidget);
		bulkPack.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("skinset.pack.title")));
		bulkPack.setRectangle(inner - bulkHalf - 4, 20, 12 + bulkHalf + 4, rowY + (tight ? 0 : 24));
		star = addRenderableWidget(Ui.button(Component.translatable("skinset.favorite.add"), Ui.Style.ACTION, b -> {
			if (selected != null) {
				toggleFavorite(List.of(selected));
			}
		}));
		int smallX = smallInRow ? 12 + applyW + 4 + editW + 4 : 12 + inner - smallW + 4;
		int smallY = smallInRow ? rowY : rowY + (tight ? 0 : 24);
		star.setRectangle(20, 20, smallX, smallY);
		// Next to it: put the look on the quick-switch wheel, or take it off.
		wheelBtn = addRenderableWidget(Ui.button(Component.translatable("skinset.wheel.put"), Ui.Style.ACTION, b -> toggleWheel(selected)));
		wheelBtn.setRectangle(20, 20, smallX + 24, smallY);
		if (smallOnStage) { // one under the other in the top right corner of the stage
			star.setPosition(leftWidth - 12 - 20, top + 8);
			wheelBtn.setPosition(leftWidth - 12 - 20, top + 8 + 24);
		}
		statusTop = blockTop + previewHeight + 3;
		// On the foot of the stage: never over the dock line (drawn at dockTop - 19) or the tags.
		toastY = tight ? dockTop - 19 - Toast.ROW - 2 : statusTop - 16;

		// Library: just the cards.
		int panelX = leftWidth + Chrome.PAD;
		grid = addRenderableWidget(new SkinGrid(font, store, textures, new SkinGrid.Actions() {
			@Override
			public void select(SkinPreset p) {
				SkinSetScreen.this.select(p);
			}

			@Override
			public void apply(SkinPreset p) {
				applyPreset(p);
			}

			@Override
			public void edit(SkinPreset p) {
				openEditor(p, false);
			}

			@Override
			public void cardMenu(SkinPreset p, int x, int y) {
				List<ContextMenu.Item> items = cardItems(p);
				if (grid.menuFromKeys()) {
					menu.openFromKeys(SkinSetScreen.this, font, x, y, items);
				} else {
					menu.open(SkinSetScreen.this, font, x, y, items);
				}
			}

			@Override
			public void toggleMark(SkinPreset p) {
				if (!marked.remove(p)) {
					marked.add(p);
				}
				SkinSetScreen.this.select(p);
			}

			@Override
			public void toggleFavorite(SkinPreset p) {
				SkinSetScreen.this.select(p);
				SkinSetScreen.this.toggleFavorite(List.of(p));
			}

			@Override
			public void toggleWheel(SkinPreset p) {
				SkinSetScreen.this.select(p);
				SkinSetScreen.this.toggleWheel(p);
			}

			@Override
			public boolean marked(SkinPreset p) {
				return marked.contains(p);
			}

			@Override
			public void addSkin() {
				openChild(new AddSkinScreen(SkinSetScreen.this, importer()));
			}

			@Override
			public void newFolder() {
				openChild(new PromptScreen(SkinSetScreen.this, Component.translatable("skinset.folder.new"),
						Component.translatable("skinset.folder.name"), "", name -> {
							String made = store.createFolder(grid.folder() == null ? name : grid.folder() + "/" + name);
							grid.refilter();
							if (made != null) {
								grid.openFolder(made);
							}
						}));
			}

			@Override
			public List<SkinPreset> markedList() {
				List<SkinPreset> out = new ArrayList<>();
				for (SkinPreset p : store.all()) {
					if (marked.contains(p)) {
						out.add(p);
					}
				}
				return out;
			}

			@Override
			public void moveTo(List<SkinPreset> looks, String folder) {
				store.move(looks, folder);
				marked.clear();
				grid.refilter();
				toast(Toast.Kind.OK, Icon.FOLDER, Component.translatable("skinset.toast.moved", looks.size()),
						Component.translatable("skinset.moved", looks.size(), folder == null ? Component.translatable("skinset.folder.root").getString() : PresetStore.leafOf(folder)));
			}

			@Override
			public void emptyMenu(int x, int y) {
				List<ContextMenu.Item> items = new ArrayList<>();
				items.add(new ContextMenu.Item(Component.translatable("skinset.menu.add_skin"), this::addSkin));
				items.add(new ContextMenu.Item(Component.translatable("skinset.menu.new_folder"), this::newFolder));
				if (!marked.isEmpty()) {
					items.add(new ContextMenu.Item(Component.translatable("skinset.pack.from_marked", marked.size()), () -> makePack(new ArrayList<>(marked), null, null)));
				}
				menu.open(SkinSetScreen.this, font, x, y, items);
			}

			@Override
			public void folderMenu(String folder, int x, int y) {
				openFolderMenu(folder, x, y);
			}

			@Override
			public void moveFolder(String folder, String into) {
				if (store.moveFolder(folder, into)) {
					String leaf = PresetStore.leafOf(folder);
					folderChanged(folder, into == null ? leaf : into + "/" + leaf);
					toast(Toast.Kind.OK, Icon.FOLDER, Component.literal(leaf), Component.translatable("skinset.folder.moved", leaf,
							into == null ? Component.translatable("skinset.folder.root").getString() : into));
				}
			}

			@Override
			public void reorderItems(List<String> keys, String targetKey, boolean after) {
				store.moveInLevel(grid.folder(), keys, targetKey, after);
				grid.refilter();
				toast(Toast.Kind.OK, Icon.MORE, Component.translatable("skinset.toast.moved", keys.size()), Component.translatable("skinset.reordered", keys.size()));
			}
		}));
		// The sections, as on every screen with a list: everything, the favourites, what was worn lately.
		int sectionsY = top + Chrome.PAD;
		List<SectionBar.Item> items = new ArrayList<>();
		for (SkinGrid.View v : SkinGrid.View.values()) {
			Component label = Component.translatable(switch (v) {
				case ALL -> "skinset.filter.all";
				case FAVORITES -> "skinset.view.favorites";
				case RECENT -> "skinset.view.recent";
			});
			items.add(new SectionBar.Item(label, switch (v) {
				case ALL -> Icon.ALL;
				case FAVORITES -> Icon.STAR;
				case RECENT -> Icon.RECENT;
			}, v == keepView, () -> setView(v)));
		}
		SectionBar.Row bar = SectionBar.add(this::addRenderableWidget, panelX, sectionsY, width - Chrome.PAD - 4, items);
		viewChips.clear();
		for (int i = 0; i < items.size(); i++) {
			SkinGrid.View v = SkinGrid.View.values()[i];
			viewChips.put(v, bar.buttons().get(i).selectedWhen(() -> v == grid.view()));
		}
		// Inside a folder, the path to it follows the sections on the same row (its names take dropped looks too).
		crumbs = addRenderableWidget(new Breadcrumbs(() -> Component.translatable("skinset.crumb.root"),
				() -> grid.view() == SkinGrid.View.ALL ? grid.folder() : null, path -> grid.openFolder(path)));
		int crumbX = bar.right() + 14;
		// Too little room after the sections (a narrow window): the path gets a row of its own under them, and the grid
		// moves down while it shows (see refreshButtons).
		crumbsOwnRow = width - Chrome.PAD - 4 - crumbX < 100;
		gridTop = bar.bottom() + SectionBar.BELOW;
		gridBottom = bottom - Chrome.PAD;
		if (crumbsOwnRow) {
			crumbs.setRectangle(width - Chrome.PAD - 4 - panelX, SectionBar.HEIGHT, panelX, gridTop);
		} else {
			crumbs.setRectangle(Math.max(20, width - Chrome.PAD - 4 - crumbX), SectionBar.HEIGHT, crumbX, sectionsY);
		}
		grid.setCrumbs(crumbs);
		grid.setX(panelX);
		grid.setY(gridTop);
		grid.setWidth(width - panelX - Chrome.PAD);
		grid.setHeight(gridBottom - grid.getY());
		grid.openFolder(keepFolder);
		grid.setView(keepView);
		search.setResponder(v -> {
			tagSel = -1;
			grid.setQuery(v);
		});
		grid.setQuery(oldQuery);
		grid.setSelected(selected);
		refreshButtons();
		runStart();
		if (!settings.otherCapesAsked) {
			minecraft.execute(this::askAboutOtherCapes);
		}
	}

	/** Once: looking up other players' capes tells OptiFine whom you meet, so nothing is looked up before a yes. */
	private void askAboutOtherCapes() {
		if (minecraft.gui.screen() != this) {
			return;
		}
		openChild(new ConfirmScreen(yes -> {
			settings.otherCapesAsked = true;
			settings.otherPlayersOptifineCapes = yes;
			settings.save();
			minecraft.setScreenAndShow(this);
		}, Component.translatable("skinset.capes_consent.title"), Component.translatable("skinset.capes_consent.text")));
	}

	private boolean reportRecovery() {
		int recovered = store.takeRecovered();
		if (recovered > 0) {
			toast(Toast.Kind.WARN, Icon.MORE, Component.translatable("skinset.toast.recovered"), Component.translatable("skinset.recovered", recovered));
		}
		return recovered > 0;
	}

	private Breadcrumbs crumbs;
	private boolean crumbsOwnRow;
	private int gridTop;
	private int gridBottom;

	/** The menu of a look; on one of several marked looks, what can be done with all of them. */
	private List<ContextMenu.Item> cardItems(SkinPreset p) {
		List<ContextMenu.Item> items = new ArrayList<>();
		if (marked.contains(p) && marked.size() >= 2) {
			List<SkinPreset> looks = new ArrayList<>(marked);
			boolean star = looks.stream().anyMatch(l -> !l.favorite); // the same rule as toggleFavorite
			items.add(new ContextMenu.Item(Component.translatable(star ? "skinset.menu.favorite_many" : "skinset.menu.unfavorite_many", looks.size()),
					() -> toggleFavorite(looks)));
			items.add(new ContextMenu.Item(Component.translatable("skinset.pack.from_marked", looks.size()), () -> makePack(looks, null, null)));
			items.add(new ContextMenu.Item(Component.translatable("skinset.menu.delete_many", looks.size()), this::confirmDeleteMarked));
			return items;
		}
		if (p != appliedLook() || AppearanceService.stale(p)) {
			items.add(new ContextMenu.Item(Component.translatable("skinset.apply"), () -> applyPreset(p)));
		}
		items.add(new ContextMenu.Item(Component.translatable("skinset.edit"), () -> openEditor(p, false)));
		items.add(new ContextMenu.Item(Component.translatable(p.favorite ? "skinset.favorite.remove" : "skinset.favorite.add"),
				() -> toggleFavorite(List.of(p))));
		boolean onWheel = dev.skinset.core.Wheel.slotOf(settings, store.all(), p) >= 0;
		items.add(new ContextMenu.Item(Component.translatable(onWheel ? "skinset.wheel.take" : "skinset.wheel.put"), () -> toggleWheel(p)));
		items.add(new ContextMenu.Item(Component.translatable("skinset.duplicate"), () -> duplicate(p)));
		items.add(new ContextMenu.Item(Component.translatable("skinset.menu.save_png"), () -> savePng(p)));
		items.add(new ContextMenu.Item(Component.translatable("skinset.menu.delete"), () -> confirmDelete(p, this)));
		return items;
	}

	/** Writes the look's picture to a file the player picks. */
	private void savePng(SkinPreset p) {
		String name = p.name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").strip();
		FilePicker.pickSave((name.isEmpty() ? "skin" : name) + ".png", "PNG", "png", target -> {
			if (target == null) {
				return;
			}
			run(() -> {
				SafeFiles.writeBytes(target, store.read(p));
				return target.getFileName().toString();
			}, file -> toast(Toast.Kind.OK, Icon.CHECK, Component.translatable("skinset.menu.png_saved", file), null));
		});
	}

	/** The menu of a folder card: open it, rename it, delete it. */
	private void openFolderMenu(String folder, int x, int y) {
		List<ContextMenu.Item> items = new ArrayList<>();
		items.add(new ContextMenu.Item(Component.translatable("skinset.folder.open"), () -> grid.openFolder(folder)));
		items.add(new ContextMenu.Item(Component.translatable("skinset.folder.rename"), () -> renameFolder(folder)));
		items.add(new ContextMenu.Item(Component.translatable("skinset.pack.from_folder"), () -> makePack(looksIn(folder), PresetStore.leafOf(folder), folder)));
		items.add(new ContextMenu.Item(Component.translatable("skinset.folder.delete"), () -> deleteFolder(folder)));
		menu.open(this, font, x, y, items);
	}

	/** After a folder was renamed, moved or deleted: the open folder follows it, and the grid is built again. */
	private void folderChanged(String from, String to) {
		String open = grid.folder();
		grid.openFolder(open == null ? null : PresetStore.relocated(open, from, to));
	}

	private void renameFolder(String folder) {
		openChild(new PromptScreen(this, Component.translatable("skinset.folder.rename"),
				Component.translatable("skinset.folder.name"), PresetStore.leafOf(folder), name -> {
					String renamed = store.renameFolder(folder, name);
					if (renamed != null) {
						folderChanged(folder, renamed);
					}
				}));
	}

	private void deleteFolder(String folder) {
		openChild(new ConfirmScreen(yes -> {
			minecraft.setScreenAndShow(this);
			if (yes) {
				store.deleteFolder(folder);
				folderChanged(folder, PresetStore.parentOf(folder));
			}
		}, Component.translatable("skinset.folder.delete.title"),
				Component.translatable("skinset.folder.delete.text", PresetStore.leafOf(folder))));
	}

	/** The star and the wheel button stand in the row of Wear and Edit (there is room), or in the row below (there is not). */
	private boolean smallInRow = true;
	private int nameY;
	private int dockTop;
	/** The top of the audience caption, or -1 when the stage has no room for it. */
	private int captionY = -1;
	/** A small screen: see init. */
	private boolean tight;
	private int hintLeft;
	private int hintRight;
	private final ContextMenu menu = new ContextMenu();

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractBackground(g, mouseX, mouseY, partialTick);
		Chrome.drawFrame(g, this, leftWidth);
		Chrome.dock(g, leftWidth, dockTop - 19, Chrome.footerTop(this) - 4);
	}

	private AddSkinScreen.Importer importer() {
		return f -> added(store.add(f.name(), f.model(), f.png()));
	}

	private void runStart() {
		Start what = start;
		start = Start.NONE;
		if (what == Start.NONE) {
			return;
		}
		minecraft.execute(() -> {
			switch (what) {
				case EDIT_ACTIVE -> openEditor(appliedLook() != null ? appliedLook() : selected, false);
				case CATALOG -> openChild(new CatalogScreen(this, importer()));
				case IMPORT -> openChild(new AddSkinScreen(this, importer()));
				default -> { }
			}
		});
	}

	private void drawContent(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		grid.setSelected(selected);
		grid.setApplied(appliedLook());
		placeGrid(); // a folder opened since the last tick: no frame with the cards under its path
		super.extractRenderState(g, mouseX, mouseY, partialTick);
		int centerX = leftWidth / 2;
		int textWidth = leftWidth - 2 * 12;
		if (selected != null) {
			Ui.centered(g, font, Component.literal(selected.name), centerX, nameY, textWidth, Ui.TEXT); // the star and the wheel buttons are on the mannequin now
		}
		// What happened is shown by icon plates (see Toast); what is still going on is pinned for as long as it is true.
		Component howTo = marked.isEmpty() ? Component.translatable("skinset.hint.cards")
				: leadingParts(Component.translatable("skinset.hint.marked", marked.size()), hintRight - hintLeft);
		if (store.writeFailed()) {
			toasts.pin(Toast.Kind.ERROR, Icon.CROSS, Component.translatable("skinset.toast.not_saved"), Component.translatable("skinset.error.save"));
		}
		if (AppearanceService.syncing()) {
			toasts.pin(Toast.Kind.INFO, Icon.RECENT, Component.translatable("skinset.toast.syncing"), AppearanceService.status());
		}
		if (jobs > 0) {
			toasts.pin(Toast.Kind.INFO, Icon.RECENT, Component.translatable("skinset.add.loading"), null);
		}
		if (LibraryTransfer.busy()) {
			toasts.pin(Toast.Kind.INFO, Icon.RECENT, restoreProgress != null ? restoreProgress : Component.translatable("skinset.backup.working"), null);
		}
		if (!tight && selected != null) {
			// Right above the dock's top line (at nameY - 5) with a pixel of air, not sitting on it; runs when they do not fit.
			TagChips.drawTicker(g, font, selected.tags, centerX, nameY - 6, leftWidth - 16, mouseX, mouseY); // as wide as the dock under it
		} else {
			TagChips.clearHits();
		}
		// Until a first look has been worn, how to wear one: a plate over the mannequin, or the footer line on a narrow stage.
		boolean coach = !settings.coachDone && !store.all().isEmpty() && store.all().stream().allMatch(p -> p.lastWorn == 0);
		Component coachText = Component.translatable("skinset.coach");
		boolean coachFits = font.width(coachText) <= textWidth - Icon.MORE.w - 16; // the room a plate has for its words
		if (coach && coachFits && !toasts.active()) {
			toasts.pin(Toast.Kind.INFO, Icon.MORE, coachText, null);
		}
		if (coach && !coachFits && marked.isEmpty()) {
			Chrome.hint(g, font, this, coachText, hintLeft, hintRight, Ui.accent() | 0xFF000000);
		} else {
			Chrome.hint(g, font, this, howTo, hintLeft, hintRight);
		}
		drawAudience(g);
		drawPulse(g);
		toasts.render(g, font, mouseX, mouseY, centerX, toastY, textWidth);
		int emptyY = grid.getY() + grid.getHeight() / 2 - 10;
		if (store.all().isEmpty()) {
			// Below the "+" cards, but never under the bottom of the grid (a low screen: three lines of text still fit).
			emptyY = Math.max(grid.getY(), Math.min(grid.getY() + grid.cardH() * 2 + 20, grid.getY() + grid.getHeight() - 30));
			Ui.wrapped(g, font, Component.translatable("skinset.empty"), grid.getX() + grid.getWidth() / 2, emptyY,
					grid.getWidth() - 20, Ui.MUTED, 3);
		} else if (!search.getValue().isBlank() && grid.visibleCount() == 0) {
			Ui.centered(g, font, Component.translatable("skinset.no_match"), grid.getX() + grid.getWidth() / 2, emptyY, grid.getWidth(), Ui.MUTED);
		} else if (grid.view() != SkinGrid.View.ALL && grid.visibleCount() == 0) {
			Ui.wrapped(g, font, Component.translatable(grid.view() == SkinGrid.View.FAVORITES ? "skinset.empty.favorites" : "skinset.empty.recent"),
					grid.getX() + grid.getWidth() / 2, emptyY, grid.getWidth() - 20, Ui.MUTED, 3);
		}
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		// Whatever lies under a pop-up is not drawn, so the pop-up shows the blurred background only.
		int[] tags = tagBox(tagSuggestions());
		int[] tagBounds = tags == null ? null : new int[] { tags[0], tags[1], tags[2], tags[3] * TAG_ROW + 4 };
		Ui.around(g, this, Ui.union(menu.bounds(), tagBounds), () -> drawContent(g, mouseX, mouseY, partialTick));
		drawTagSuggestions(g, mouseX, mouseY);
		menu.render(g, font, mouseX, mouseY);
	}

	/** The width the search box gets when the top bar has room for it (a long hint makes it a little wider). */
	private int tagSel = -1;

	private static final int TAG_ROW = 14;
	private static final int TAG_ROWS = 8;

	/** The tags that fit what is typed after the "#" in the search box (nothing unless it starts with "#"). */
	private List<java.util.Map.Entry<String, Integer>> tagSuggestions() {
		if (!search.isFocused() || !typingTag()) {
			return List.of();
		}
		String value = search.getValue().toLowerCase(java.util.Locale.ROOT);
		int space = value.lastIndexOf(' ');
		String last = value.substring(space + 1);
		String prefix = last.isEmpty() ? "" : last.substring(1);
		java.util.Set<String> used = new java.util.HashSet<>();
		for (String word : value.substring(0, space + 1).split("\\s+")) {
			if (word.startsWith("#")) {
				used.add(word.substring(1)); // a tag already typed is not offered twice
			}
		}
		List<java.util.Map.Entry<String, Integer>> out = new ArrayList<>();
		for (java.util.Map.Entry<String, Integer> e : store.allTags().entrySet()) {
			if (e.getKey().startsWith(prefix) && !used.contains(e.getKey())) {
				out.add(e);
			}
		}
		if (out.size() == 1 && out.get(0).getKey().equals(prefix)) {
			return List.of(); // already typed in full
		}
		return out;
	}

	/** Whether the word being typed is a tag ("#..."), or a space after a tag, where the next one can follow. */
	private boolean typingTag() {
		String value = search.getValue();
		int space = value.lastIndexOf(' ');
		String last = value.substring(space + 1);
		return last.startsWith("#") || last.isEmpty() && value.substring(0, space + 1).contains("#");
	}

	private void acceptTag(String tag) {
		String value = search.getValue();
		search.setValue(value.substring(0, value.lastIndexOf(' ') + 1) + "#" + tag + " "); // the responder filters the grid
		setFocused(search);
	}

	/** x, y, width and row count of the tag list under the search box, or null when it is not shown. */
	private int[] tagBox(List<java.util.Map.Entry<String, Integer>> list) {
		boolean none = list.isEmpty() && search.isFocused() && search.getValue().trim().startsWith("#") && store.allTags().isEmpty();
		if (list.isEmpty() && !none) {
			return null;
		}
		int shown = Math.min(list.size(), TAG_ROWS);
		int rows = none ? 1 : shown + (list.size() > shown ? 1 : 0);
		int w = Math.max(search.getWidth(), 140);
		return new int[] { Math.max(4, Math.min(search.getX(), width - w - 4)), search.getY() + search.getHeight() + 2, w, rows };
	}

	private void drawTagSuggestions(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		List<java.util.Map.Entry<String, Integer>> list = tagSuggestions();
		int[] box = tagBox(list);
		if (box == null) {
			return;
		}
		g.nextStratum();
		Ui.popup(g, box[0], box[1], box[2], box[3] * TAG_ROW + 4);
		if (list.isEmpty()) {
			Ui.text(g, font, Component.translatable("skinset.tag.none"), box[0] + 6, box[1] + 4, box[2] - 12, Ui.DIM);
			return;
		}
		int hover = tagRowAt(list, mouseX, mouseY);
		if (hover < 0) {
			hover = tagSel < list.size() ? tagSel : -1; // the arrow keys
		}
		int shown = Math.min(list.size(), TAG_ROWS);
		for (int i = 0; i < shown; i++) {
			int y = box[1] + 2 + i * TAG_ROW;
			Ui.popupRow(g, box[0] + 2, y, box[2] - 4, TAG_ROW, i == hover, false);
			String count = String.valueOf(list.get(i).getValue());
			g.text(font, count, box[0] + box[2] - 6 - font.width(count), y + 3, Ui.DIM, false);
			Ui.text(g, font, Component.literal("#" + list.get(i).getKey()), box[0] + 8, y + 3, box[2] - 22 - font.width(count),
					i == hover ? Ui.TEXT : Ui.accent());
		}
		if (list.size() > shown) {
			Ui.text(g, font, Component.translatable("skinset.tag.more", list.size() - shown), box[0] + 8,
					box[1] + 2 + shown * TAG_ROW + 3, box[2] - 16, Ui.DIM);
		}
	}

	private int tagRowAt(List<java.util.Map.Entry<String, Integer>> list, double mx, double my) {
		int[] box = tagBox(list);
		if (box == null || list.isEmpty() || mx < box[0] || mx >= box[0] + box[2] || my < box[1] + 2) {
			return -1;
		}
		int row = (int) ((my - box[1] - 2) / TAG_ROW);
		return row < Math.min(list.size(), TAG_ROWS) ? row : -1;
	}

	@Override
	public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
		if (menu.mouseClicked(event)) {
			return true;
		}
		List<java.util.Map.Entry<String, Integer>> tags = tagSuggestions();
		int row = tagRowAt(tags, event.x(), event.y());
		if (row >= 0) {
			acceptTag(tags.get(row).getKey());
			return true;
		}
		// A click on a tag of the strip above the name puts it in the search box (or takes it out again).
		if (event.button() == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT) {
			String tag = TagChips.tagAt(event.x(), event.y());
			if (tag != null) {
				toggleSearchTag(tag);
				return true;
			}
		}
		return super.mouseClicked(event, doubleClick);
	}

	/** Adds "#tag" to the search box, or removes it when it is there already; the box's responder filters the grid. */
	private void toggleSearchTag(String tag) {
		String want = "#" + tag;
		List<String> words = new ArrayList<>();
		boolean had = false;
		for (String word : search.getValue().trim().split("\\s+")) {
			if (word.isEmpty()) {
				continue;
			}
			if (word.equalsIgnoreCase(want)) {
				had = true; // dropped: a second click takes the tag back out
			} else {
				words.add(word);
			}
		}
		if (!had) {
			words.add(want);
		}
		String value = String.join(" ", words);
		search.setValue(value.isEmpty() || had ? value : value + " "); // the trailing space starts the next word, like picking from the list
		search.moveCursorToEnd(false);
		setFocused(search);
	}

	private int watchSeen = dev.skinset.client.SkinWatcher.version;

	@Override
	public void tick() {
		if (watchSeen != dev.skinset.client.SkinWatcher.version) {
			watchSeen = dev.skinset.client.SkinWatcher.version;
			grid.refilter(); // a followed file was saved: its card (and a duplicate mark) may have changed
			boolean toAccount = dev.skinset.client.SkinWatcher.lastWasWorn && !dev.skinset.client.OfflineMode.active();
			toast(toAccount ? Toast.Kind.WARN : Toast.Kind.OK, Icon.EYE, Component.literal(dev.skinset.client.SkinWatcher.lastName),
					Component.translatable(toAccount ? "skinset.watch.updated_account" : "skinset.watch.updated", dev.skinset.client.SkinWatcher.lastName));
		}
		if (!deleted.isEmpty() && System.currentTimeMillis() - deleted.get(0).at > UNDO_MS) {
			deleted.clear();
		}
		if (restoring && !LibraryTransfer.busy()) {
			restoreProgress = null;
			showRestored(); // started on another tab, or dropped here: the cards it brought show now
		}
		restoring = LibraryTransfer.busy();
		marked.removeIf(p -> store.byId(p.id) == null);
		watchSync();
		refreshButtons();
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (menu.keyPressed(event)) {
			return true;
		}
		boolean typing = search != null && search.isFocused();
		if (typing) {
			List<java.util.Map.Entry<String, Integer>> tags = tagSuggestions();
			int shown = Math.min(tags.size(), TAG_ROWS);
			int key = event.key();
			if (shown > 0 && (key == com.mojang.blaze3d.platform.InputConstants.KEY_DOWN || key == com.mojang.blaze3d.platform.InputConstants.KEY_UP)) {
				tagSel = Math.floorMod(tagSel + (key == com.mojang.blaze3d.platform.InputConstants.KEY_DOWN ? 1 : -1), shown);
				return true;
			}
			if (shown > 0 && (key == com.mojang.blaze3d.platform.InputConstants.KEY_TAB || key == com.mojang.blaze3d.platform.InputConstants.KEY_RETURN
					|| key == com.mojang.blaze3d.platform.InputConstants.KEY_NUMPADENTER)) {
				acceptTag(tags.get(Math.max(0, Math.min(tagSel, shown - 1))).getKey());
				return true;
			}
			if (key == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE && !search.getValue().isEmpty()) {
				search.setValue(""); // Esc empties the search first, then closes
				setFocused(null);
				return true;
			}
		}
		// The two context menu keys and Shift+F10 open the menu of the selected look (key() is an SDL scancode).
		if (!typing && (event.key() == SCANCODE_APPLICATION || event.key() == SCANCODE_MENU
				|| event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_F10 && event.hasShiftDown()) && grid.openMenuForSelected()) {
			return true;
		}
		if (!typing && event.isPaste()) {
			importClipboard();
			return true;
		}
		if (!typing && event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE && (!marked.isEmpty() || grid.hasFolderMarks())) {
			marked.clear(); // Esc first drops the marks, then closes
			grid.clearFolderMarks();
			return true;
		}
		if (!typing && event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_DELETE && !marked.isEmpty()) {
			confirmDeleteMarked();
			return true;
		}
		if (!typing && event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_DELETE && selected != null) { // Delete
			confirmDelete();
			return true;
		}
		if (!typing && event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_F && event.hasControlDown()) { // Ctrl+F
			setFocused(search);
			return true;
		}
		if (!typing && event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_W && !event.hasControlDown() && !event.hasAltDown()) { // W: the wheel
			toggleWheel(selected);
			return true;
		}
		if (!typing && event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_F && !event.hasAltDown()) { // F: favourite
			toggleFavorite(!marked.isEmpty() ? new ArrayList<>(marked) : selected != null ? List.of(selected) : List.of());
			return true;
		}
		if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_F1) { // F1: every key and click on one page
			openHelp();
			return true;
		}
		if (event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_F5) { // F5: re-read the skins folder
			reload();
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public void removed() {
		store.setSelectedId(selected == null ? null : selected.id);
		settings.save();
		if (!childOpen) {
			dev.skinset.client.SyncNotice.suppressWhileScreen(false);
			textures.releaseAll(); // only when the gallery really closes: a dialog or the editor comes back to these pictures
			dev.skinset.client.FolderSync.galleryClosed(); // what was added here goes to the sync folder too
		}
	}

	/** Set while a screen of the gallery's own (a dialog, the editor, Add) is opened on top of it; cleared in init. */
	private boolean childOpen;

	private void openChild(Screen screen) {
		childOpen = true;
		minecraft.setScreenAndShow(screen);
	}

	@Override
	public void onClose() {
		minecraft.setScreenAndShow(parent);
	}

	@Override
	public void onFilesDrop(List<Path> files) {
		for (Path file : files) {
			if (file.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) {
				// Telling a backup from a skin pack opens the zip: not on the render thread.
				run(() -> LibraryBackup.isBackup(file), backup -> {
					if (backup) {
						SettingsScreen.restore(file, this, this::openChild, this::restoreSaid);
					} else {
						importPack(file);
					}
				});
				continue;
			}
			run(() -> SkinSources.fromFile(file), f -> added(store.add(f.name(), f.model(), f.png())));
		}
	}

	private LookPreview.Look selectedLook() {
		PlayerSkin own = LookPreview.ownSkin();
		if (selected == null) {
			return new LookPreview.Look(own, LookPreview.currentLayers(), false);
		}
		PlayerSkin s = textures.skinOf(selected);
		return new LookPreview.Look(LookPreview.withCape(s != null ? s : own, selected.cape, own), LookPreview.layersOf(selected.layersOn), false);
	}

	private SkinPreset appliedLook() {
		return AppearanceService.worn();
	}

	private void openHelp() {
		openChild(new HelpScreen(this));
	}

	private void setView(SkinGrid.View v) {
		marked.clear(); // marks must not act on looks the new view does not show
		grid.setView(v);
		refreshButtons();
	}

	/** Puts the look on the quick-switch wheel (in the first free place), or takes it off when it is on. */
	private void toggleWheel(SkinPreset p) {
		if (p == null) {
			return;
		}
		boolean on = dev.skinset.core.Wheel.toggle(settings, store.all(), p);
		toast(Toast.Kind.OK, Icon.WHEEL, Component.translatable(on ? "skinset.toast.wheel_on" : "skinset.toast.wheel_off", p.name),
				Component.translatable(on ? "skinset.wheel.added" : "skinset.wheel.removed", p.name));
		refreshButtons();
	}

	/** Stars the looks, or unstars them when every one of them has a star already. */
	private void toggleFavorite(List<SkinPreset> looks) {
		if (looks.isEmpty()) {
			return;
		}
		boolean on = looks.stream().anyMatch(p -> !p.favorite);
		store.setFavorite(looks, on);
		grid.refilter();
		toast(Toast.Kind.OK, Icon.STAR, looks.size() == 1 ? Component.translatable(on ? "skinset.toast.fav_on" : "skinset.toast.fav_off", looks.get(0).name)
				: Component.translatable(on ? "skinset.favorite.added_many" : "skinset.favorite.removed_many", looks.size()), null);
	}

	private void select(SkinPreset p) {
		selected = p;
		grid.setSelected(p);
	}

	private void added(SkinPreset p) {
		search.setValue("");
		grid.setView(SkinGrid.View.ALL); // a new look is not a favourite yet: show it where it landed
		if (grid.folder() != null) {
			p.folder = grid.folder();
			store.save();
		}
		grid.refilter();
		select(p);
		grid.scrollToEnd();
		SkinPreset twin = store.duplicateOf(p);
		if (twin != null) {
			toast(Toast.Kind.WARN, Icon.DUPLICATE, Component.translatable("skinset.toast.twin", p.name), Component.translatable("skinset.duplicate_of", p.name, twin.name));
		} else {
			toast(Toast.Kind.OK, Icon.CHECK, Component.translatable("skinset.added", p.name), null);
		}
	}

	private void refreshButtons() {
		boolean has = selected != null;
		boolean worn = has && selected == appliedLook();
		boolean stale = worn && AppearanceService.stale(selected); // its file changed after it went to the account: Wear sends it again
		apply.active = has && (!worn || stale);
		Component applyLabel = Component.translatable(worn && !stale ? "skinset.worn" : "skinset.apply");
		if (worn && !stale && font.width(applyLabel) > apply.getWidth() - 12) {
			// A long translation must not end in "..." on the one button that says what is worn: the shorter word, else a tick.
			applyLabel = Component.translatable("skinset.toast.worn_short");
			if (font.width(applyLabel) > apply.getWidth() - 12) {
				applyLabel = Component.literal("✔");
			}
		}
		boolean flash = pulseAt != 0 && System.currentTimeMillis() - pulseAt < 1200;
		if (flash) {
			applyLabel = Component.translatable("skinset.toast.worn_short"); // a tick for a moment: it worked
		}
		apply.setMessage(applyLabel);
		audienceKey = Audience.current();
		boolean says = apply.active && audienceKey != null;
		apply.setTooltip(says ? net.minecraft.client.gui.components.Tooltip.create(
				Component.translatable("skinset.audience.tooltip", Component.translatable(audienceKey))) : null);
		if (apply instanceof Ui.FlatButton flat) {
			flat.setIcon(flash ? Icon.CHECK : null, 0xFF8FE07A);
			flat.setBadge(says ? Icon.EYE : null, says ? audienceColor(audienceKey) : 0);
		}
		edit.active = has;
		// In the row of Wear and Edit they only give way to what stands there while tight; in the row below, to the delete/undo buttons.
		boolean busy = !marked.isEmpty() || !deleted.isEmpty();
		// Tight with a narrow stage they stand in its corner, where nothing else does: always there.
		star.visible = has && (smallInRow ? !tight || !busy : tight || !busy);
		boolean starred = has && selected.favorite;
		star.setMessage(Component.translatable(starred ? "skinset.favorite.remove" : "skinset.favorite.add"));
		star.setTooltip(net.minecraft.client.gui.components.Tooltip.create(star.getMessage()));
		((Ui.FlatButton) star).setIcon(Icon.STAR, starred ? Ui.accent() | 0xFF000000 : Ui.FAINT);
		wheelBtn.visible = star.visible;
		boolean onWheel = has && dev.skinset.core.Wheel.slotOf(settings, store.all(), selected) >= 0;
		wheelBtn.setMessage(Component.translatable(onWheel ? "skinset.wheel.take" : "skinset.wheel.put"));
		wheelBtn.setTooltip(net.minecraft.client.gui.components.Tooltip.create(wheelBtn.getMessage()));
		((Ui.FlatButton) wheelBtn).setIcon(Icon.WHEEL, onWheel ? Ui.accent() | 0xFF000000 : Ui.FAINT);
		crumbs.visible = grid.view() == SkinGrid.View.ALL && grid.folder() != null; // at the top level the open section says where you are
		placeGrid();
		boolean bulk = !marked.isEmpty();
		bulkDelete.visible = bulk;
		bulkPack.visible = bulk;
		bulkDelete.setMessage(Component.translatable("skinset.delete"));
		bulkDelete.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("skinset.delete_marked", marked.size())));
		undo.visible = !deleted.isEmpty() && !bulk;
		boolean second = bulk || undo.visible;
		apply.visible = !(tight && second); // when tight, those buttons stand where Wear and Edit stand
		edit.visible = apply.visible;
	}

	private static int audienceColor(String key) {
		return switch (key) {
			case "skinset.audience.everyone_soon", "skinset.audience.everyone_wait" -> 0xFF8FE07A;
			case "skinset.audience.only_you", "skinset.audience.single" -> Ui.MUTED;
			default -> Ui.WARN;
		};
	}

	/** One line at the top of the stage: who will see the look. */
	private void drawAudience(GuiGraphicsExtractor g) {
		audienceRect = null;
		if (audienceKey == null || captionY < 0) {
			return;
		}
		int w = leftWidth - 2 * 12;
		Ui.text(g, font, Component.translatable(audienceKey), 12, captionY, w, audienceColor(audienceKey));
		audienceRect = new int[] { 12, captionY, 12 + w, captionY + font.lineHeight };
	}

	/** The path on its own row (a narrow window) pushes the cards down while it shows. */
	private void placeGrid() {
		crumbs.visible = grid.view() == SkinGrid.View.ALL && grid.folder() != null;
		int gridY = crumbsOwnRow && crumbs.visible ? gridTop + SectionBar.HEIGHT + SectionBar.BELOW : gridTop;
		if (grid.getY() != gridY) {
			grid.setY(gridY);
			grid.setHeight(gridBottom - gridY);
		}
	}

	private void openEditor(SkinPreset p, boolean created) {
		if (p != null) {
			openChild(new LookEditorScreen(this, store, p, textures, created));
		}
	}

	/**
	 * The name of the next copy: "Steve (copy 1)", then "Steve (copy 2)" and so on. A copy of a copy counts from the
	 * original ("Steve (copy 3)", not "Steve (copy 1) (copy 1)").
	 */
	String copyName(String name) {
		// The translation with markers in place of the name and the number tells where each goes (any language).
		String pattern = Component.translatable("skinset.copy_name", "\u0001", "\u0002").getString();
		int nameAt = pattern.indexOf('\u0001');
		int numberAt = pattern.indexOf('\u0002');
		String base = name;
		if (nameAt >= 0 && numberAt > nameAt) {
			java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?s)" + java.util.regex.Pattern.quote(pattern.substring(0, nameAt))
					+ "(.*)" + java.util.regex.Pattern.quote(pattern.substring(nameAt + 1, numberAt)) + "\\d+"
					+ java.util.regex.Pattern.quote(pattern.substring(numberAt + 1))).matcher(name);
			if (m.matches()) {
				base = m.group(1);
			}
		}
		for (int n = 1; ; n++) {
			String candidate = Component.translatable("skinset.copy_name", base, n).getString();
			if (store.all().stream().noneMatch(p -> p.name.equalsIgnoreCase(candidate))) {
				return candidate;
			}
		}
	}

	/** Copies a look (from the editor); the copy is selected. */
	void duplicate(SkinPreset p) {
		if (p == null) {
			return;
		}
		try {
			SkinPreset copy = store.duplicate(p, copyName(p.name));
			grid.refilter();
			select(copy);
			grid.scrollToEnd();
			toast(Toast.Kind.OK, Icon.DUPLICATE, Component.translatable("skinset.toast.copied", copy.name), null);
		} catch (SkinException e) {
			error(e.key());
		}
	}

	private void confirmDelete() {
		confirmDelete(selected, this);
	}

	/** Asks before deleting; on No goes back to {@code back} (the editor when called from there). False when nothing was asked. */
	boolean confirmDelete(SkinPreset p, Screen back) {
		if (p == null || jobs > 0) {
			return false;
		}
		openChild(new ConfirmScreen(yes -> {
			minecraft.setScreenAndShow(yes ? this : back);
			if (yes && back instanceof LookEditorScreen editor) {
				editor.releasePreviewTexture(); // the editor is left for good: its picture of a newly chosen skin goes too
			}
			if (yes) {
				deleteSelected(p);
			}
		}, Component.translatable("skinset.delete.title"), Component.translatable("skinset.delete.text", p.name)));
		return true;
	}

	private void deleteSelected(SkinPreset gone) {
		deleteMany(List.of(gone));
	}

	private void confirmDeleteMarked() {
		if (marked.isEmpty() || jobs > 0) {
			return;
		}
		List<SkinPreset> doomed = new ArrayList<>(marked);
		openChild(new ConfirmScreen(yes -> {
			minecraft.setScreenAndShow(this);
			if (yes) {
				deleteMany(doomed);
			}
		}, Component.translatable("skinset.delete.title"), Component.translatable("skinset.delete_many.text", doomed.size())));
	}

	/** Deletes looks, remembering them (with their places) so one Undo brings all of them back. */
	private void deleteMany(List<SkinPreset> gone) {
		List<SkinPreset> all = store.all();
		List<Deleted> removed = new ArrayList<>();
		int firstIndex = -1;
		for (SkinPreset p : gone) {
			int index = all.indexOf(p);
			if (index < 0) {
				continue;
			}
			firstIndex = firstIndex < 0 ? index : Math.min(firstIndex, index);
			byte[] png = null;
			try {
				png = store.read(p);
			} catch (Exception ignored) {
			}
			textures.forget(p);
			AppearanceService.forget(p);
			store.remove(p);
			marked.remove(p);
			if (png != null) {
				removed.add(new Deleted(p, png, index, System.currentTimeMillis()));
			}
		}
		if (removed.isEmpty()) {
			return;
		}
		deleted.clear();
		deleted.addAll(removed);
		grid.refilter();
		if (selected != null && store.byId(selected.id) == null) {
			select(all.isEmpty() ? null : all.get(Math.max(0, Math.min(firstIndex, all.size() - 1))));
		}
		toast(Toast.Kind.OK, Icon.CROSS, gone.size() == 1 ? Component.translatable("skinset.deleted", gone.get(0).name)
				: Component.translatable("skinset.deleted_many", removed.size()), null);
	}

	private void undoDelete() {
		if (deleted.isEmpty()) {
			return;
		}
		List<Deleted> back = new ArrayList<>(deleted);
		deleted.clear();
		// Oldest position first, so every look lands where it was.
		back.sort(java.util.Comparator.comparingInt(Deleted::index));
		for (Deleted d : back) {
			store.restore(d.preset, d.png, d.index);
		}
		grid.refilter();
		select(back.get(0).preset);
		toast(Toast.Kind.OK, Icon.CHECK, back.size() == 1 ? Component.translatable("skinset.restored", back.get(0).preset.name)
				: Component.translatable("skinset.restored_many", back.size()), null);
	}

	/** What a restore of a dropped backup has to say, as a plate. */
	private void restoreSaid(Toast.Kind kind, Component text) {
		if (kind == Toast.Kind.INFO && LibraryTransfer.busy()) {
			restoreProgress = text; // changes every tick: a pinned plate (see drawContent), not one sliding in again and again
			return;
		}
		if (!text.getString().isEmpty()) {
			Icon icon = kind == Toast.Kind.OK ? Icon.CHECK : kind == Toast.Kind.ERROR ? Icon.CROSS : Icon.RECENT;
			toast(kind, icon, text, text);
		}
		if (kind != Toast.Kind.INFO && minecraft.gui.screen() == this) {
			showRestored(); // a restore that ended, perhaps before the next tick
		}
	}

	private void showRestored() {
		grid.refilter();
		if (selected == null && !store.all().isEmpty()) {
			select(store.all().get(0));
		}
	}

	/** A skin pack (zip) dropped on the window: its skins join the library, in a folder named like the pack. */
	private void importPack(Path zip) {
		run(() -> {
			try {
				var pack = dev.skinset.core.SkinPacks.read(zip);
				if (pack == null) {
					throw new SkinException("skinset.pack.not_a_pack");
				}
				return pack;
			} catch (java.io.IOException | RuntimeException e) {
				throw new SkinException("skinset.pack.not_a_pack", e);
			}
		}, pack -> {
			var imported = dev.skinset.core.SkinPacks.add(store, pack);
			grid.refilter();
			grid.openFolder(imported.folder());
			toast(Toast.Kind.OK, Icon.FOLDER, Component.translatable("skinset.toast.pack", imported.added()),
					Component.translatable("skinset.pack.imported", imported.added(), imported.folder()));
		});
	}

	/** Asks for the pack's name, then writes the skins as a resource-pack zip and shows where it is. */
	private void makePack(List<SkinPreset> looks, String suggestion, String root) {
		if (looks.isEmpty()) {
			return;
		}
		openChild(new PromptScreen(this, Component.translatable("skinset.pack.title"),
				Component.translatable("skinset.pack.name"), suggestion == null ? "" : suggestion, name -> {
					try {
						java.nio.file.Path zip = dev.skinset.core.SkinPacks.export(store, name, looks, root);
						marked.clear();
						toast(Toast.Kind.OK, Icon.FOLDER, Component.translatable("skinset.toast.pack_made", name),
								Component.translatable("skinset.pack.made", name, looks.size()));
						openPath(zip.getParent());
					} catch (java.io.IOException e) {
						error("skinset.error.io");
					}
				}));
	}

	/** Skins of a folder and of the folders inside it. */
	private List<SkinPreset> looksIn(String folder) {
		List<SkinPreset> out = new ArrayList<>();
		for (SkinPreset p : store.all()) {
			if (p.folder != null && PresetStore.within(p.folder, folder)) {
				out.add(p);
			}
		}
		return out;
	}

	private static boolean openPath(java.nio.file.Path folder) {
		try {
			Files.createDirectories(folder);
			String dir = folder.toString();
			String[] cmd = switch (Util.getPlatform()) {
				case WINDOWS -> new String[] { "explorer", dir };
				case OSX -> new String[] { "open", dir };
				default -> new String[] { "xdg-open", dir };
			};
			new ProcessBuilder(cmd).start();
			return true;
		} catch (Exception e) {
			return false;
		}
	}


	/** The skin the account wears (put on outside the mod) was found: it is marked as worn, and added when it was new. */
	private void accountSkinFound(dev.skinset.client.AccountSkin.Result found) {
		if (grid == null) {
			return; // the screen was closed before the answer came; the next opening shows it
		}
		grid.refilter();
		grid.setApplied(found.preset());
		if (found.added()) {
			select(found.preset());
			grid.scrollToEnd();
			toast(Toast.Kind.OK, Icon.CHECK, Component.translatable("skinset.added", found.preset().name),
					Component.translatable("skinset.account_skin_added", found.preset().name));
		}
	}

	private void reload() {
		dev.skinset.client.AccountSkin.check(true, this::accountSkinFound); // F5 also asks the account again
		deleted.clear();
		marked.clear();
		textures.releaseAll();
		store.reload();
		selected = store.byId(selected == null ? null : selected.id);
		if (selected == null && !store.all().isEmpty()) {
			selected = store.all().get(0);
		}
		grid.refilter();
		grid.setApplied(store.byId(store.appliedId()));
		if (!reportRecovery()) {
			toast(Toast.Kind.INFO, Icon.ALL, Component.translatable("skinset.reloaded", store.all().size()), null);
		}
	}

	/** Opens the folder with the skin PNGs in the system file manager. Returns false if that failed. */
	static boolean openSkinsFolder() {
		return openPath(PresetStore.get().allSkinsFolder());
	}

	/** Ctrl+V on the screen: imports a nickname, UUID or link from the clipboard. */
	private void importClipboard() {
		String text = minecraft.keyboardHandler.getClipboard().trim();
		if (text.isEmpty() || text.length() > 512) {
			error("skinset.error.empty");
			return;
		}
		run(() -> SkinSources.fetch(text), f -> added(store.add(f.name(), f.model(), f.png())));
	}

	private void applySelected() {
		applyPreset(selected);
	}

	/** Applies the look here and now; syncing to the Minecraft account runs in the background and retries on its own. */
	private void applyPreset(SkinPreset p) {
		if (p == null) {
			return;
		}
		select(p);
		AppearanceService.apply(p);
		if (!settings.coachDone) {
			settings.coachDone = true;
			settings.save();
		}
		pulseAt = System.currentTimeMillis();
		toast(Toast.Kind.OK, Icon.CHECK, Component.translatable("skinset.toast.worn", p.name), null);
		if (grid.view() == SkinGrid.View.RECENT) {
			grid.refilter(); // the look just worn moves to the front
		}
	}

	/** Runs blocking work off-thread, then shows the result or error on the render thread. */
	private <T> void run(Work<T> work, Done<T> done) {
		jobs++;
		dev.skinset.core.Net.supply(() -> {
			try {
				return work.call();
			} catch (SkinException e) {
				throw new CompletionException(e);
			} catch (Exception e) {
				throw new CompletionException(new SkinException("skinset.error.io", e));
			}
		}).whenComplete((value, error) -> minecraft.execute(() -> {
			jobs--;
			if (error != null) {
				Throwable cause = error.getCause() != null ? error.getCause() : error;
				error(cause instanceof SkinException s ? s.key() : "skinset.error.io");
				return;
			}
			try {
				done.accept(value);
			} catch (SkinException e) {
				error(e.key());
			}
		}));
	}

	private void toast(Toast.Kind kind, Icon icon, Component label, Component tip) {
		toasts.show(kind, icon, label, tip);
	}

	/** A failure: a red plate with the short reason (the whole text in its tooltip), staying longer. */
	private void error(String key) {
		toasts.show(Toast.Kind.ERROR, Icon.CROSS, Component.translatable(key), Component.translatable(key));
	}

	/** Anything else worth a plate (also what the screenshot test uses to put a long one on the screen). */
	private void notice(Component text) {
		toasts.show(Toast.Kind.WARN, Icon.MORE, text, text);
	}

	/** The sync with the account moved on: the long sentences of its status become plates with the sentence as tooltip. */
	private void watchSync() {
		Component status = AppearanceService.status();
		String text = status == null ? "" : status.getString();
		if (text.equals(syncSeen)) {
			return;
		}
		syncSeen = text;
		if (status == null || !(status.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t)) {
			return;
		}
		switch (t.getKey()) {
			case "skinset.applied" -> toast(Toast.Kind.OK, Icon.RECENT, dev.skinset.client.SyncNotice.appliedTitle(),
					dev.skinset.client.SyncNotice.appliedDetail(status));
			case "skinset.status.offline" -> toast(Toast.Kind.INFO, Icon.EYE, Component.translatable("skinset.toast.only_you"), status);
			case "skinset.status.retry" -> toast(Toast.Kind.WARN, Icon.RECENT, Component.translatable("skinset.toast.sync_wait"), status);
			case "skinset.status.local_only" -> toast(Toast.Kind.ERROR, Icon.CROSS, Component.translatable("skinset.toast.not_synced"), status);
			default -> { }
		}
	}

	/** As many of the " · " parts of a footer hint as fit on one line: the last keys are in the help as well. */
	private Component leadingParts(Component hint, int room) {
		String text = hint.getString();
		int cut;
		while (font.width(text) > room && (cut = text.lastIndexOf(" · ")) > 0) {
			text = text.substring(0, cut);
		}
		return Component.literal(text);
	}

	/** A short accent glow around the mannequin right after Wear. */
	private void drawPulse(GuiGraphicsExtractor g) {
		long age = System.currentTimeMillis() - pulseAt;
		if (pulseAt == 0 || age >= 500 || preview == null) {
			return;
		}
		float a = age < 80 ? age / 80f : 1f - (age - 80) / 420f;
		int x0 = preview.getX() - 3;
		int y0 = preview.getY() - 3;
		int x1 = preview.getRight() + 3;
		int y1 = preview.getBottom() + 3;
		int strong = Ui.alpha(Ui.accent(), Math.round(a * 230));
		int soft = Ui.alpha(Ui.accent(), Math.round(a * 90));
		for (int i = 0; i < 2; i++) {
			int c = i == 0 ? strong : soft;
			g.fill(x0 - i, y0 - i, x1 + i, y0 - i + 1, c);
			g.fill(x0 - i, y1 + i - 1, x1 + i, y1 + i, c);
			g.fill(x0 - i, y0 - i, x0 - i + 1, y1 + i, c);
			g.fill(x1 + i - 1, y0 - i, x1 + i, y1 + i, c);
		}
	}

	@FunctionalInterface
	private interface Work<T> {
		T call() throws Exception;
	}

	@FunctionalInterface
	private interface Done<T> {
		void accept(T value) throws SkinException;
	}
}
