package dev.skinset.gui;

import dev.skinset.client.AppearanceService;
import dev.skinset.client.LocalAppearance;
import dev.skinset.core.PresetStore;
import dev.skinset.core.Settings;
import dev.skinset.core.SkinException;
import dev.skinset.core.SkinPreset;
import dev.skinset.core.SkinSources;
import dev.skinset.core.SkinUploader;
import net.minecraft.ChatFormatting;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * Left: name, rotatable preview, status and actions. Right: tabs, search and a grid of saved skins.
 * Nothing is ever applied to the account except by an explicit Apply (button, double-click or Enter).
 */
public final class SkinSetScreen extends Screen {
	private static final int MARGIN = 12;
	private static final int ROW = 24;
	private static final long UNDO_MS = 10_000;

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
	private Component statusText = Component.empty();
	private Button apply;
	private Button edit;
	private Button undo;
	private Button bulkDelete;
	private Button bulkPack;
	private int leftWidth;
	private int statusTop;
	private int jobs;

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
		selected = store.byId(store.selectedId());
		if (selected == null && !store.all().isEmpty()) {
			selected = store.byId(store.appliedId());
			if (selected == null) {
				selected = store.all().get(0);
			}
		}
	}

	@Override
	protected void init() {
		leftWidth = Chrome.stageWidth(this);
		int top = Chrome.contentTop();
		int bottom = Chrome.footerTop(this);
		int tabsEnd = TabBar.add(this, parent, TabBar.Tab.SKINS, this::addRenderableWidget);

		// Search lives in the top bar, right of the tabs.
		int searchX = Math.max(tabsEnd + 8, width - Chrome.PAD - 160);
		String oldQuery = search == null ? "" : search.getValue();
		String keepFolder = grid == null ? null : grid.folder(); // a dialog or a resize must not throw you out of the folder
		search = addRenderableWidget(new Ui.FlatEditBox(font, searchX, 5, width - Chrome.PAD - searchX, 18, Component.translatable("skinset.search")));
		search.setHint(Component.translatable("skinset.search").withStyle(ChatFormatting.DARK_GRAY));
		search.setMaxLength(32);
		search.setValue(oldQuery);

		// Bottom bar: how to use it on the left, Done on the right (adding is the "+" card at the end of the grid).
		Button done = Chrome.button("gui.done", b -> onClose(), this::addRenderableWidget);
		Button openFolder = Chrome.button("skinset.folder.short", b -> {
			if (!openSkinsFolder()) {
				say(Component.translatable("skinset.error.io").withStyle(ChatFormatting.RED));
			}
		}, this::addRenderableWidget);
		Chrome.footer(this, font, List.of(openFolder), List.of(done));
		hintLeft = openFolder.getX() + openFolder.getWidth() + Chrome.PAD;
		hintRight = done.getX() - Chrome.PAD;

		// Stage: preview, name, Wear, Edit | Copy | Delete, status. The whole block is centred vertically.
		int inner = leftWidth - 2 * 12;
		// The buttons live in a dock fixed to the bottom of the panel; the preview takes what is left above.
		dockTop = bottom - 8 - 44;
		int statusBlock = 32; // three lines of status
		int previewHeight = Math.max(60, Math.min(190, dockTop - 15 - top - 8 - statusBlock - 4));
		int previewWidth = previewHeight * 3 / 4;
		int blockTop = top + Math.max(8, (dockTop - 15 - top - statusBlock - previewHeight) / 2);
		preview = addRenderableWidget(new LookPreview(previewWidth, previewHeight, -35f, this::selectedLook).playful().followHead());
		preview.setX((leftWidth - previewWidth) / 2);
		preview.setY(blockTop);
		nameY = dockTop - 14;
		int rowY = dockTop;
		int half = (inner - 4) / 2;
		apply = Chrome.button("skinset.apply", Ui.Style.PRIMARY, b -> applySelected(), this::addRenderableWidget);
		apply.setRectangle(half, 20, 12, rowY);
		edit = Chrome.button("skinset.edit", b -> openEditor(selected, false), this::addRenderableWidget);
		edit.setRectangle(inner - half - 4, 20, 12 + half + 4, rowY);
		// Undo appears under them for a few seconds after a delete.
		undo = Chrome.button("skinset.undo", b -> undoDelete(), this::addRenderableWidget);
		undo.setRectangle(inner, 20, 12, rowY + 24);
		undo.visible = false;
		int bulkHalf = (inner - 4) / 2;
		bulkDelete = Chrome.button("skinset.delete", Ui.Style.DANGER, b -> confirmDeleteMarked(), this::addRenderableWidget);
		bulkDelete.setRectangle(bulkHalf, 20, 12, rowY + 24);
		bulkPack = Chrome.button("skinset.pack.short", b -> makePack(new ArrayList<>(marked), null, null), this::addRenderableWidget);
		bulkPack.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("skinset.pack.title")));
		bulkPack.setRectangle(inner - bulkHalf - 4, 20, 12 + bulkHalf + 4, rowY + 24);
		statusTop = blockTop + previewHeight + 3;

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
			public void toggleMark(SkinPreset p) {
				if (!marked.remove(p)) {
					marked.add(p);
				}
				SkinSetScreen.this.select(p);
			}

			@Override
			public boolean marked(SkinPreset p) {
				return marked.contains(p);
			}

			@Override
			public void addSkin() {
				minecraft.setScreenAndShow(new AddSkinScreen(SkinSetScreen.this, importer()));
			}

			@Override
			public void newFolder() {
				minecraft.setScreenAndShow(new PromptScreen(SkinSetScreen.this, Component.translatable("skinset.folder.new"),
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
				say(Component.translatable("skinset.moved", looks.size(), folder == null ? Component.translatable("skinset.folder.root").getString() : PresetStore.leafOf(folder)));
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
					say(Component.translatable("skinset.folder.moved", leaf,
							into == null ? Component.translatable("skinset.folder.root").getString() : into));
				}
			}

			@Override
			public void reorderItems(List<String> keys, String targetKey, boolean after) {
				store.moveInLevel(grid.folder(), keys, targetKey, after);
				grid.refilter();
				say(Component.translatable("skinset.reordered", keys.size()));
			}
		}));
		int crumbY = top + Chrome.PAD + 2;
		crumbs = addRenderableWidget(new Breadcrumbs(Component.translatable("skinset.crumb.root"), () -> grid.folder(), path -> grid.openFolder(path)));
		crumbs.setRectangle(width - panelX - Chrome.PAD - 4, Breadcrumbs.HEIGHT, panelX + 4, crumbY);
		grid.setCrumbs(crumbs);
		grid.setX(panelX);
		grid.setY(crumbY + Breadcrumbs.HEIGHT + 4);
		grid.setWidth(width - panelX - Chrome.PAD);
		grid.setHeight(bottom - Chrome.PAD - grid.getY());
		grid.openFolder(keepFolder);
		search.setResponder(grid::setQuery);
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
		minecraft.setScreenAndShow(new ConfirmScreen(yes -> {
			settings.otherCapesAsked = true;
			settings.otherPlayersOptifineCapes = yes;
			settings.save();
			minecraft.setScreenAndShow(this);
		}, Component.translatable("skinset.capes_consent.title"), Component.translatable("skinset.capes_consent.text")));
	}

	private boolean reportRecovery() {
		int recovered = store.takeRecovered();
		if (recovered > 0) {
			say(Component.translatable("skinset.recovered", recovered).withStyle(ChatFormatting.GOLD));
		}
		return recovered > 0;
	}

	private Breadcrumbs crumbs;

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
		minecraft.setScreenAndShow(new PromptScreen(this, Component.translatable("skinset.folder.rename"),
				Component.translatable("skinset.folder.name"), PresetStore.leafOf(folder), name -> {
					String renamed = store.renameFolder(folder, name);
					if (renamed != null) {
						folderChanged(folder, renamed);
					}
				}));
	}

	private void deleteFolder(String folder) {
		minecraft.setScreenAndShow(new ConfirmScreen(yes -> {
			minecraft.setScreenAndShow(this);
			if (yes) {
				store.deleteFolder(folder);
				folderChanged(folder, PresetStore.parentOf(folder));
			}
		}, Component.translatable("skinset.folder.delete.title"),
				Component.translatable("skinset.folder.delete.text", PresetStore.leafOf(folder))));
	}

	private int nameY;
	private int dockTop;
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
				case CATALOG -> minecraft.setScreenAndShow(new CatalogScreen(this, importer()));
				case IMPORT -> minecraft.setScreenAndShow(new AddSkinScreen(this, importer()));
				default -> { }
			}
		});
	}

	private void drawContent(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		grid.setSelected(selected);
		grid.setApplied(appliedLook());
		super.extractRenderState(g, mouseX, mouseY, partialTick);
		int centerX = leftWidth / 2;
		int textWidth = leftWidth - 2 * 12;
		if (selected != null) {
			Ui.centered(g, font, Component.literal(selected.name), centerX, nameY, textWidth, Ui.TEXT);
		}
		// Status: wrapped and centred under the buttons, so errors are readable instead of cut off.
		Component shown = store.writeFailed() ? Component.translatable("skinset.error.save").withStyle(ChatFormatting.RED)
				: statusText.getString().isEmpty() || AppearanceService.syncing() ? AppearanceService.status() : statusText;
		int top = statusTop;
		String tags = selected == null ? "" : selected.tagsText();
		if (!tags.isEmpty()) {
			Ui.centered(g, font, Component.literal(tags), centerX, top, textWidth, Ui.accent());
			top += 11;
		}
		Ui.wrapped(g, font, shown, centerX, top, textWidth, Ui.MUTED, tags.isEmpty() ? 3 : 2);
		Chrome.hint(g, font, this, Component.translatable("skinset.hint"), hintLeft, hintRight);
		int emptyY = grid.getY() + grid.getHeight() / 2 - 10;
		if (store.all().isEmpty()) {
			emptyY = grid.getY() + grid.cardH() * 2 + 20; // below the "+" cards
			Ui.wrapped(g, font, Component.translatable("skinset.empty"), grid.getX() + grid.getWidth() / 2, emptyY,
					grid.getWidth() - 20, Ui.MUTED, 3);
		} else if (!search.getValue().isBlank() && grid.visibleCount() == 0) {
			Ui.centered(g, font, Component.translatable("skinset.no_match"), grid.getX() + grid.getWidth() / 2, emptyY, grid.getWidth(), Ui.MUTED);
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

	private static final int TAG_ROW = 14;
	private static final int TAG_ROWS = 8;

	/** The tags that fit what is typed after the "#" in the search box (nothing unless it starts with "#"). */
	private List<java.util.Map.Entry<String, Integer>> tagSuggestions() {
		String value = search.getValue().trim();
		if (!search.isFocused() || !value.startsWith("#")) {
			return List.of();
		}
		String prefix = value.substring(1).toLowerCase(java.util.Locale.ROOT);
		List<java.util.Map.Entry<String, Integer>> out = new ArrayList<>();
		for (java.util.Map.Entry<String, Integer> e : store.allTags().entrySet()) {
			if (e.getKey().startsWith(prefix)) {
				out.add(e);
			}
		}
		if (out.size() == 1 && out.get(0).getKey().equals(prefix)) {
			return List.of(); // already typed in full
		}
		return out;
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
			search.setValue("#" + tags.get(row).getKey()); // the responder filters the grid
			setFocused(search);
			return true;
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public void tick() {
		if (!deleted.isEmpty() && System.currentTimeMillis() - deleted.get(0).at > UNDO_MS) {
			deleted.clear();
		}
		marked.removeIf(p -> store.byId(p.id) == null);
		refreshButtons();
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (menu.keyPressed(event)) {
			return true;
		}
		boolean typing = search != null && search.isFocused();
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
		textures.releaseAll();
	}

	@Override
	public void onClose() {
		minecraft.setScreenAndShow(parent);
	}

	@Override
	public void onFilesDrop(List<Path> files) {
		for (Path file : files) {
			if (file.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) {
				importPack(file);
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

	private PlayerSkin selectedSkin() {
		PlayerSkin skin = selected == null ? null : textures.skinOf(selected);
		return skin != null ? skin : minecraft.getSkinManager().createLookup(minecraft.getGameProfile(), false).get();
	}

	private SkinPreset appliedLook() {
		SkinPreset local = LocalAppearance.skin();
		return local != null ? store.byId(local.id) : store.byId(store.appliedId());
	}

	private void select(SkinPreset p) {
		selected = p;
		grid.setSelected(p);
	}

	private void added(SkinPreset p) {
		search.setValue("");
		if (grid.folder() != null) {
			p.folder = grid.folder();
			store.save();
		}
		grid.refilter();
		select(p);
		grid.scrollToEnd();
		SkinPreset twin = store.duplicateOf(p);
		say(twin != null ? Component.translatable("skinset.duplicate_of", p.name, twin.name).withStyle(ChatFormatting.GOLD)
				: Component.translatable("skinset.added", p.name));
	}

	private void refreshButtons() {
		boolean has = selected != null;
		boolean worn = has && selected == appliedLook();
		apply.active = has && !worn;
		apply.setMessage(Component.translatable(worn ? "skinset.worn" : "skinset.apply"));
		edit.active = has;
		boolean bulk = !marked.isEmpty();
		bulkDelete.visible = bulk;
		bulkPack.visible = bulk;
		bulkDelete.setMessage(Component.translatable("skinset.delete"));
		bulkDelete.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("skinset.delete_marked", marked.size())));
		undo.visible = !deleted.isEmpty() && !bulk;
	}

	private void openEditor(SkinPreset p, boolean created) {
		if (p != null) {
			minecraft.setScreenAndShow(new LookEditorScreen(this, store, p, textures, created));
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
		} catch (SkinException e) {
			say(Component.translatable(e.key()).withStyle(ChatFormatting.RED));
		}
	}

	private void confirmDelete() {
		confirmDelete(selected, this);
	}

	/** Asks before deleting; on No goes back to {@code back} (the editor when called from there). */
	void confirmDelete(SkinPreset p, Screen back) {
		if (p == null || jobs > 0) {
			return;
		}
		minecraft.setScreenAndShow(new ConfirmScreen(yes -> {
			minecraft.setScreenAndShow(yes ? this : back);
			if (yes) {
				deleteSelected(p);
			}
		}, Component.translatable("skinset.delete.title"), Component.translatable("skinset.delete.text", p.name)));
	}

	private void deleteSelected(SkinPreset gone) {
		deleteMany(List.of(gone));
	}

	private void confirmDeleteMarked() {
		if (marked.isEmpty() || jobs > 0) {
			return;
		}
		List<SkinPreset> doomed = new ArrayList<>(marked);
		minecraft.setScreenAndShow(new ConfirmScreen(yes -> {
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
		say(gone.size() == 1 ? Component.translatable("skinset.deleted", gone.get(0).name)
				: Component.translatable("skinset.deleted_many", removed.size()));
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
		say(back.size() == 1 ? Component.translatable("skinset.restored", back.get(0).preset.name)
				: Component.translatable("skinset.restored_many", back.size()));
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
			say(Component.translatable("skinset.pack.imported", imported.added(), imported.folder()).withStyle(ChatFormatting.GREEN));
		});
	}

	/** Asks for the pack's name, then writes the skins as a resource-pack zip and shows where it is. */
	private void makePack(List<SkinPreset> looks, String suggestion, String root) {
		if (looks.isEmpty()) {
			return;
		}
		minecraft.setScreenAndShow(new PromptScreen(this, Component.translatable("skinset.pack.title"),
				Component.translatable("skinset.pack.name"), suggestion == null ? "" : suggestion, name -> {
					try {
						java.nio.file.Path zip = dev.skinset.core.SkinPacks.export(store, name, looks, root);
						marked.clear();
						say(Component.translatable("skinset.pack.made", name, looks.size()).withStyle(ChatFormatting.GREEN));
						openPath(zip.getParent());
					} catch (java.io.IOException e) {
						say(Component.translatable("skinset.error.io").withStyle(ChatFormatting.RED));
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
			say(Component.translatable("skinset.account_skin_added", found.preset().name).withStyle(ChatFormatting.GREEN));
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
			say(Component.translatable("skinset.reloaded", store.all().size()));
		}
	}

	/** Opens the folder with the skin PNGs in the system file manager. Returns false if that failed. */
	static boolean openSkinsFolder() {
		try {
			Path folder = PresetStore.get().folder().resolve("skins");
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

	/** Ctrl+V on the screen: imports a nickname, UUID or link from the clipboard. */
	private void importClipboard() {
		String text = minecraft.keyboardHandler.getClipboard().trim();
		if (text.isEmpty() || text.length() > 512) {
			say(Component.translatable("skinset.error.empty").withStyle(ChatFormatting.RED));
			return;
		}
		say(Component.translatable("skinset.add.loading"));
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
		say(Component.empty());
		AppearanceService.apply(p);
	}

	/** Runs blocking work off-thread, then shows the result or error on the render thread. */
	private <T> void run(Work<T> work, Done<T> done) {
		jobs++;
		CompletableFuture.supplyAsync(() -> {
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
				say(Component.translatable(cause instanceof SkinException s ? s.key() : "skinset.error.io").withStyle(ChatFormatting.RED));
				return;
			}
			try {
				done.accept(value);
			} catch (SkinException e) {
				say(Component.translatable(e.key()).withStyle(ChatFormatting.RED));
			}
		}));
	}

	private void say(Component text) {
		statusText = text;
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
