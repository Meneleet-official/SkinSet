package dev.skinset.gui;

import dev.skinset.cape.CapeTextures;
import dev.skinset.client.AppearanceService;
import dev.skinset.client.CapeChoices;
import dev.skinset.client.LocalAppearance;
import dev.skinset.client.OwnedCapes;
import dev.skinset.core.PresetStore;
import dev.skinset.core.SkinException;
import dev.skinset.core.SkinPreset;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.ScrollableLayout;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.ClientAsset;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.entity.player.PlayerSkin;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Editor for one look: name, arm model (two visual cards), cape (cycle through every provider), outer layers, skin.
 * Nothing is saved until Save, so Cancel really cancels.
 */
final class LookEditorScreen extends Screen {
	private static final int MARGIN = 12;
	private static final int ROW = 24;

	private final Screen parent;
	private final PresetStore store;
	private final SkinPreset look;
	private final SkinTextures textures;
	private final boolean created;

	private String model;
	private String cape;
	private final List<String> layers = new ArrayList<>();
	private boolean manageLayers;
	private byte[] newSkin;
	private String newSkinModel;
	/** The file this look follows (set here, kept on Save); null = none. */
	private String watchPath;
	private Button stopFollowing;

	private EditBox name;
	private EditBox tags;
	private EditBox folder;
	private Button save;
	private Button classic;
	private Button slim;
	private LookPreview preview;
	private Component status = Component.empty();
	private final Toast toasts = new Toast();
	private Component statusShown = Component.empty();
	private int leftWidth;

	LookEditorScreen(Screen parent, PresetStore store, SkinPreset look, SkinTextures textures, boolean created) {
		super(Component.translatable("skinset.editor.title"));
		this.parent = parent;
		this.store = store;
		this.look = look;
		this.textures = textures;
		this.created = created;
		this.model = look.model;
		this.cape = look.cape;
		this.manageLayers = look.layersOn != null;
		this.watchPath = look.watchPath;
		if (look.layersOn != null) {
			layers.addAll(look.layersOn);
		} else {
			// Start from what the player has now, so turning management on changes nothing by surprise.
			for (PlayerModelPart p : PlayerModelPart.values()) {
				if (p != PlayerModelPart.CAPE && net.minecraft.client.Minecraft.getInstance().options.isModelPartEnabled(p)) {
					layers.add(p.getSerializedName());
				}
			}
		}
	}

	@Override
	protected void init() {
		OwnedCapes.load(false);
		leftWidth = Chrome.stageWidth(this);
		int top = Chrome.contentTop();
		int bottom = Chrome.footerTop(this);

		// Bottom bar: skin file, copy and delete on the left; Save and Cancel on the right.
		save = Chrome.button("skinset.save", Ui.Style.PRIMARY, b -> save(), this::addRenderableWidget);
		Button cancel = Chrome.button("gui.cancel", b -> onClose(), this::addRenderableWidget);
		Button changeSkin = Chrome.button("skinset.editor.change_skin",
				b -> minecraft.setScreenAndShow(new AddSkinScreen(this, f -> {
						skinChosen(f);
						watchPath = null; // a skin chosen by hand is no longer the file's
					})), this::addRenderableWidget);
		List<Button> left = new ArrayList<>(List.of(changeSkin));
		if (parent instanceof SkinSetScreen library) {
			left.add(Chrome.button("skinset.duplicate", b -> {
				library.duplicate(look);
				minecraft.setScreenAndShow(parent);
			}, this::addRenderableWidget));
			left.add(Chrome.button("skinset.delete", Ui.Style.DANGER, b -> {
				dialogOpen = true; // on No the editor comes back with the newly chosen skin still on its mannequin
				if (!library.confirmDelete(look, this)) {
					dialogOpen = false; // nothing was opened (a job is still running)
				}
			}, this::addRenderableWidget));
		}
		Chrome.footer(this, font, left, List.of(save, cancel));

		int previewHeight = Math.max(60, Math.min(Chrome.PREVIEW_MAX, bottom - top - 2 * Chrome.PAD - 26));
		previewHeight = Math.min(previewHeight, (leftWidth - 2 * Chrome.PAD) * 4 / 3); // never wider than the stage
		int previewWidth = previewHeight * 3 / 4;
		preview = addRenderableWidget(new LookPreview(previewWidth, previewHeight, -35f, () -> new LookPreview.Look(previewSkin(), manageLayers ? LookPreview.layersOf(layers) : LookPreview.currentLayers(), false)).followHead());
		preview.setX((leftWidth - previewWidth) / 2);
		preview.setY(top + Math.max(Chrome.PAD, (bottom - top - previewHeight - 26) / 2));

		int panelX = leftWidth + Chrome.PAD;
		int panelW = width - panelX - Chrome.PAD;
		// The scroll area puts the column 10 pixels in from the panel's left edge; as much is left on the right for the scrollbar.
		int columnW = panelW - 20;
		int fullW = Math.min(520, columnW); // grows with the window, then stands in the middle of the panel
		int colW = (fullW - 4) / 2;
		LinearLayout column = LinearLayout.vertical().spacing(4);
		column.defaultCellSetting().alignHorizontallyCenter();
		column.addChild(net.minecraft.client.gui.layouts.SpacerElement.width(columnW));

		// What the look is first (name, arm model, cape), then how it is filed and the file it follows beside its layers.
		// Two aligned columns when there is room.
		boolean wide = fullW >= 340;
		int gap = 8;

		// Name and arm model share a row. The right column (arm model, then the layers under it) is narrower; the left one (name, then tags, folder, file) takes the rest.
		int modelW = wide ? Math.max(160, Math.min(200, fullW * 2 / 5)) : fullW;
		int nameW = wide ? fullW - modelW - gap : fullW;
		LinearLayout nameCol = LinearLayout.vertical().spacing(2);
		nameCol.addChild(new Ui.Heading(nameW, Component.translatable("skinset.editor.name")));
		String oldName = name == null ? look.name : name.getValue();
		name = nameCol.addChild(new Ui.FlatEditBox(font, nameW, 18, Component.translatable("skinset.edit.name")));
		name.setMaxLength(32);
		name.setValue(oldName);
		name.setResponder(s -> save.active = !s.isBlank());
		LinearLayout modelCol = LinearLayout.vertical().spacing(2);
		modelCol.addChild(new Ui.Heading(modelW, Component.translatable("skinset.editor.model")));
		Ui.Choice<String> modelChoice = new Ui.Choice<>(List.of("wide", "slim"),
				m -> Component.translatable(m.equals("wide") ? "skinset.model.wide" : "skinset.model.slim"), () -> model, this::setModel);
		modelCol.addChild(modelChoice.row(modelW, 18));
		// The two buttons stay in fields: the game test finds them there.
		classic = modelChoice.button("wide");
		slim = modelChoice.button("slim");
		if (wide) {
			LinearLayout row = column.addChild(LinearLayout.horizontal().spacing(gap));
			row.addChild(nameCol);
			row.addChild(modelCol);
		} else {
			column.addChild(nameCol);
			column.addChild(modelCol);
		}

		// Cape: pick it by sight.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.editor.cape")));
		pickerCount = capeChoices().size();
		column.addChild(new CapePicker(fullW, this::capeChoices, () -> cape, ref -> cape = ref));

		// Below the cape the same two columns as above it, of the same height: how the look is filed (tags, folder) and the
		// file it follows on the left, under the name; the outer layers (a switch and the figure on its own panel) on the
		// right, under the arm model. One under the other when narrow.
		int layersW = modelW;
		int sideW = nameW;
		// The left column: three headings, two fields, the file line and its buttons, with the spacing between them.
		int sideH = 3 * 16 + 2 * 18 + 2 * 20 + 6 * 2;
		int dollH = wide ? sideH - 16 - 20 - 2 * 2 : 32 * 2 + 2 * 14; // beside the left column the panel ends where it does
		int dollScale = Math.max(2, Math.min(3, (dollH - 2 * 14) / 32));
		LinearLayout layersCol = LinearLayout.vertical().spacing(2);
		layersCol.addChild(new Ui.Heading(layersW, Component.translatable("skinset.editor.layers")));
		layersCol.addChild(new Ui.OptionRow(layersW, Component.translatable("skinset.editor.layers_manage"),
				() -> Component.translatable(manageLayers ? "options.on" : "options.off"), () -> manageLayers,
				() -> {
					manageLayers = !manageLayers;
					showLayers();
					scroll.arrangeElements(); // not built anew, so the focus, the scroll position and the mannequin's turn stay
				}, false));
		// Off: one quiet line. On: the figure in the middle of its panel (the name of the piece under the mouse goes below it).
		net.minecraft.client.gui.layouts.FrameLayout layersArea = layersCol.addChild(new net.minecraft.client.gui.layouts.FrameLayout());
		Component inherited = Component.translatable("skinset.editor.layers_inherit");
		int noteRows = Ui.TextBlock.rows(font, inherited, layersW, 2);
		layersNote = layersArea.addChild(new Ui.TextBlock(layersW, noteRows, () -> inherited), s -> s.alignVerticallyTop());
		layersNoteH = layersNote.getHeight();
		dollPanel = layersArea.addChild(new DollPanel(layersW, dollH));
		dollPanelH = dollH;
		layerDoll = layersArea.addChild(new LayerDoll(layersW, false, dollScale, part -> layers.contains(part.getSerializedName()), part -> {
			String id = part.getSerializedName();
			if (!layers.remove(id)) {
				layers.add(id);
			}
		}, () -> manageLayers), s -> s.paddingTop(14)); // as much above the figure as its name takes below
		layerDollH = layerDoll.getHeight();
		showLayers();

		// Tags and folder: a field each, with a small button beside it for the drop-down of what already exists.
		LinearLayout sideCol = LinearLayout.vertical().spacing(2);
		sideCol.addChild(new Ui.Heading(sideW, Component.translatable("skinset.editor.tags")));
		String oldTags = tags == null ? look.tagsText() : tags.getValue();
		LinearLayout tagRow = sideCol.addChild(LinearLayout.horizontal().spacing(2));
		tags = tagRow.addChild(new Ui.FlatEditBox(font, sideW - 22, 18, Component.translatable("skinset.editor.tags")));
		tags.setMaxLength(320);
		tags.setHint(Component.translatable("skinset.editor.tags_hint").withStyle(ChatFormatting.DARK_GRAY));
		tags.setValue(oldTags);
		Ui.FlatButton pickTags = tagRow.addChild(Ui.button(Component.literal("..."), Ui.Style.ACTION, b -> openTagList(tags)));
		pickTags.setRectangle(20, 18, 0, 0);
		pickTags.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("skinset.editor.pick_tags")));
		sideCol.addChild(new Ui.Heading(sideW, Component.translatable("skinset.editor.folder")));
		String oldFolder = folder == null ? (look.folder == null ? "" : look.folder) : folder.getValue();
		LinearLayout folderRow = sideCol.addChild(LinearLayout.horizontal().spacing(2));
		folder = folderRow.addChild(new Ui.FlatEditBox(font, sideW - 22, 18, Component.translatable("skinset.editor.folder")));
		folder.setMaxLength(120);
		folder.setHint(Component.translatable("skinset.editor.folder_hint").withStyle(ChatFormatting.DARK_GRAY));
		folder.setValue(oldFolder);
		Ui.FlatButton pickFolder = folderRow.addChild(Ui.button(Component.literal("..."), Ui.Style.ACTION, b -> openFolderList(folder)));
		pickFolder.setRectangle(20, 18, 0, 0);
		pickFolder.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("skinset.editor.pick_folder")));

		// A file to follow: the look takes the picture again whenever the file is saved (an editor open next to the game).
		// A line that says which file (or none), and the two buttons under it, each half of the column.
		sideCol.addChild(new Ui.Heading(sideW, Component.translatable("skinset.editor.watch")));
		sideCol.addChild(new FileLine(sideW));
		LinearLayout watchRow = sideCol.addChild(LinearLayout.horizontal().spacing(4));
		int chooseW = (sideW - 4) / 2;
		Ui.FlatButton chooseFile = watchRow.addChild(Ui.button(Component.translatable("skinset.editor.watch.choose"), Ui.Style.ACTION, b -> followFile()));
		chooseFile.setRectangle(chooseW, 20, 0, 0);
		chooseFile.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("skinset.editor.watch.hint")));
		stopFollowing = watchRow.addChild(Ui.button(Component.translatable("skinset.editor.watch.stop"), Ui.Style.ACTION, b -> {
			watchPath = null;
			refresh();
		}));
		stopFollowing.setRectangle(sideW - 4 - chooseW, 20, 0, 0);

		if (wide) {
			LinearLayout row = column.addChild(LinearLayout.horizontal().spacing(gap));
			row.addChild(sideCol);
			row.addChild(layersCol);
		} else {
			column.addChild(sideCol);
			column.addChild(layersCol);
		}

		scroll = new ScrollableLayout(minecraft, column, bottom - top - 2 * Chrome.PAD);
		scroll.arrangeElements();
		scroll.setX(panelX);
		scroll.setY(top + Chrome.PAD);
		smooth.attach(scroll, this::addRenderableWidget);
		refresh();
	}

	private ScrollableLayout scroll;
	private Ui.TextBlock layersNote;
	private DollPanel dollPanel;
	private LayerDoll layerDoll;
	private int layersNoteH;
	private int dollPanelH;
	private int layerDollH;

	/** Shows the line or the figure, whichever the switch asks for; the hidden one takes no height. */
	private void showLayers() {
		layersNote.visible = !manageLayers;
		layersNote.setHeight(manageLayers ? 0 : layersNoteH);
		dollPanel.visible = manageLayers;
		dollPanel.setHeight(manageLayers ? dollPanelH : 0);
		layerDoll.visible = manageLayers;
		layerDoll.setHeight(manageLayers ? layerDollH : 0);
	}

	/** The dark panel behind the figure, with the accent bar down its left edge. */
	private static final class DollPanel extends net.minecraft.client.gui.components.AbstractWidget {
		DollPanel(int width, int height) {
			super(0, 0, width, height, Component.empty());
			active = false;
		}

		@Override
		protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
			g.fill(getX(), getY(), getRight(), getBottom(), 0x58000000);
			g.fill(getX(), getY(), getX() + 2, getBottom(), Ui.accent() | 0xFF000000);
		}

		@Override
		protected void updateWidgetNarration(net.minecraft.client.gui.narration.NarrationElementOutput output) {
		}
	}

	/**
	 * The file the look follows, on one line in a quiet field: an eye and the file name (cut short, the whole path under
	 * the mouse), or a dim "none". Always one line high, so the buttons under it never move.
	 */
	private final class FileLine extends net.minecraft.client.gui.components.AbstractWidget {
		FileLine(int width) {
			super(0, 0, width, 20, Component.translatable("skinset.editor.watch"));
			active = false;
		}

		@Override
		protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
			g.fill(getX(), getY(), getRight(), getBottom(), Ui.ROW);
			boolean linked = watchPath != null;
			Icon.EYE.draw(g, getX() + 6, getY() + (getHeight() - 7) / 2, linked ? Ui.accent() | 0xFF000000 : Ui.DIM);
			Component text = linked ? Component.translatable("skinset.editor.watch.linked", fileNameOf(watchPath))
					: Component.translatable("skinset.editor.watch.none");
			int textX = getX() + 18;
			int maxW = getRight() - 6 - textX;
			Ui.text(g, font, text, textX, getY() + (getHeight() - 8) / 2, maxW, linked ? Ui.TEXT : Ui.DIM);
			if (linked && mouseX >= getX() && mouseX < getRight() && mouseY >= getY() && mouseY < getBottom()) {
				g.setTooltipForNextFrame(font, font.split(Component.literal(watchPath), 260), mouseX, mouseY);
			}
		}

		@Override
		protected void updateWidgetNarration(net.minecraft.client.gui.narration.NarrationElementOutput output) {
		}
	}

	private final SmoothScroll smooth = new SmoothScroll();
	/** Set while a small dialog is on top of the editor, so the picture of a newly chosen skin survives. */
	private boolean dialogOpen;

	@Override
	public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
		if (picker.wheel(x, y, scrollY)) {
			return true;
		}
		return smooth.wheel(x, y, scrollY) || super.mouseScrolled(x, y, scrollX, scrollY);
	}

	private final PickList picker = new PickList();

	@Override
	public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
		if (picker.mouseClicked(event)) {
			return true;
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
		return picker.keyPressed(event) || super.keyPressed(event);
	}

	/** The tags typed in the field right now. */
	private java.util.Set<String> typedTags() {
		List<String> parsed = SkinPreset.parseTags(tags.getValue());
		return parsed == null ? new java.util.LinkedHashSet<>() : new java.util.LinkedHashSet<>(parsed);
	}

	private void setTags(java.util.Set<String> now) {
		tags.setValue(now.isEmpty() ? "" : "#" + String.join(" #", now));
	}

	/** Drop-down under the tags field: every tag in the library plus the ones typed here that are not saved yet. */
	private void openTagList(net.minecraft.client.gui.components.AbstractWidget button) { // anchored at the field
		if (picker.isOpen()) {
			picker.close();
			return;
		}
		java.util.TreeSet<String> names = new java.util.TreeSet<>(store.allTags().keySet());
		names.addAll(typedTags());
		List<PickList.Row> rows = names.stream().map(t -> new PickList.Row(t, "#" + t, true)).toList();
		picker.open(this, button.getX(), button.getY(), button.getWidth(), button.getHeight(), rows, true,
				t -> typedTags().contains(t), this::toggleTag, this::renameTag, this::deleteTag,
				Component.translatable("skinset.editor.new_tag"), this::newTag);
	}

	private void renameTag(String old) {
		dialogOpen = true;
		minecraft.setScreenAndShow(new PromptScreen(this, Component.translatable("skinset.tag.rename"), Component.translatable("skinset.tag.name"), old,
				name -> {
					List<String> parsed = SkinPreset.parseTags(name);
					if (parsed == null) {
						return;
					}
					String renamed = parsed.get(0);
					store.renameTag(old, renamed);
					java.util.Set<String> now = new java.util.LinkedHashSet<>();
					for (String t : typedTags()) {
						now.add(t.equals(old) ? renamed : t);
					}
					setTags(now);
					rebuildWidgets();
				}));
	}

	private void deleteTag(String tag) {
		dialogOpen = true;
		minecraft.setScreenAndShow(new net.minecraft.client.gui.screens.ConfirmScreen(yes -> {
			minecraft.setScreenAndShow(this);
			if (yes) {
				store.deleteTag(tag);
				java.util.Set<String> now = typedTags();
				now.remove(tag);
				setTags(now);
				rebuildWidgets();
			}
		}, Component.translatable("skinset.tag.delete.title"), Component.translatable("skinset.tag.delete.text", "#" + tag)));
	}

	private void toggleTag(String tag) {
		java.util.Set<String> now = typedTags();
		if (!now.remove(tag)) {
			now.add(tag);
		}
		setTags(now);
	}

	/** Drop-down under the folder field: "No folder" first, then every folder (and the one typed here, if it is new). */
	private void openFolderList(net.minecraft.client.gui.components.AbstractWidget button) {
		if (picker.isOpen()) {
			picker.close();
			return;
		}
		List<PickList.Row> rows = new ArrayList<>();
		rows.add(new PickList.Row("", Component.translatable("skinset.editor.folder_hint").getString(), false));
		java.util.TreeSet<String> names = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
		names.addAll(store.folders());
		String typed = folder.getValue().trim();
		if (!typed.isEmpty()) {
			names.add(typed);
		}
		names.forEach(f -> rows.add(new PickList.Row(f, f, true)));
		picker.open(this, button.getX(), button.getY(), button.getWidth(), button.getHeight(), rows, false,
				v -> folder.getValue().trim().equalsIgnoreCase(v), v -> folder.setValue(v), this::renameFolder, this::deleteFolder,
				Component.translatable("skinset.editor.new_folder"), this::newFolder);
	}

	private void renameFolder(String old) {
		dialogOpen = true;
		minecraft.setScreenAndShow(new PromptScreen(this, Component.translatable("skinset.folder.rename"), Component.translatable("skinset.folder.name"), PresetStore.leafOf(old),
				name -> {
					String renamed = store.renameFolder(old, name);
					if (renamed != null) {
						String now = PresetStore.relocated(folder.getValue().trim(), old, renamed);
						folder.setValue(now == null ? "" : now); // a folder inside the renamed one follows it
					}
					rebuildWidgets();
				}));
	}

	private void deleteFolder(String name) {
		dialogOpen = true;
		minecraft.setScreenAndShow(new net.minecraft.client.gui.screens.ConfirmScreen(yes -> {
			minecraft.setScreenAndShow(this);
			if (yes) {
				store.deleteFolder(name);
				String now = PresetStore.relocated(folder.getValue().trim(), name, PresetStore.parentOf(name));
				folder.setValue(now == null ? "" : now);
				rebuildWidgets();
			}
		}, Component.translatable("skinset.folder.delete.title"),
				Component.translatable("skinset.folder.delete.text", PresetStore.leafOf(name))));
	}

	private void newTag() {
		dialogOpen = true;
		minecraft.setScreenAndShow(new PromptScreen(this, Component.translatable("skinset.tag.new"), Component.translatable("skinset.tag.name"), "",
				name -> {
					List<String> parsed = SkinPreset.parseTags(name);
					if (parsed != null) {
						java.util.Set<String> now = typedTags();
						now.addAll(parsed);
						setTags(now);
						rebuildWidgets();
					}
				}));
	}

	private void newFolder() {
		dialogOpen = true;
		minecraft.setScreenAndShow(new PromptScreen(this, Component.translatable("skinset.folder.new"), Component.translatable("skinset.folder.name"), "",
				name -> {
					folder.setValue(name.trim());
					rebuildWidgets();
				}));
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractBackground(g, mouseX, mouseY, partialTick);
		Chrome.drawFrame(g, this, leftWidth);
	}

	private void setModel(String m) {
		model = m;
		refresh();
	}

	private void refresh() {
		if (classic == null) {
			return;
		}
		if (stopFollowing != null) {
			stopFollowing.active = watchPath != null;
		}
	}

	private static String fileNameOf(String path) {
		try {
			Path name = Path.of(path).getFileName();
			return name == null ? path : name.toString();
		} catch (java.nio.file.InvalidPathException e) {
			return path;
		}
	}

	/** Asks for a PNG, takes it as this look's skin, and keeps following that file once the look is saved. */
	private void followFile() {
		try {
			FilePicker.pickPngs(files -> {
				if (files.isEmpty()) {
					return;
				}
				Path file = files.get(0);
				dev.skinset.core.Net.supply(() -> {
					try {
						return dev.skinset.core.SkinSources.fromFile(file);
					} catch (SkinException e) {
						throw new java.util.concurrent.CompletionException(e);
					}
				}).whenComplete((fetched, error) -> minecraft.execute(() -> {
					if (minecraft.gui.screen() != this) {
						return; // the editor was closed while the file was read: nothing to put the picture on
					}
					if (error != null) {
						Throwable cause = error.getCause() != null ? error.getCause() : error;
						status = Component.translatable(cause instanceof SkinException e ? e.key() : "skinset.error.io").withStyle(ChatFormatting.RED);
						return;
					}
					try {
						skinChosen(fetched);
						watchPath = file.toAbsolutePath().toString();
						status = Component.translatable("skinset.editor.watch.chosen");
						refresh();
					} catch (SkinException e) {
						status = Component.translatable(e.key()).withStyle(ChatFormatting.RED);
					}
				}));
			});
		} catch (Throwable t) {
			status = Component.translatable("skinset.error.io").withStyle(ChatFormatting.RED);
		}
	}
	private void skinChosen(dev.skinset.core.SkinSources.Fetched f) throws SkinException {
		dev.skinset.core.SkinImages.Normalized n = dev.skinset.core.SkinImages.normalize(f.png());
		newSkin = n.png();
		newSkinModel = f.model() != null ? f.model() : n.slimGuess() ? "slim" : "wide";
		model = newSkinModel;
		releasePreviewTexture();
		registerPreviewTexture();
		status = Component.translatable("skinset.editor.skin_changed");
	}

	/** Puts the newly chosen skin on the GPU for the mannequin (again, after a screen on top took it away). */
	private void registerPreviewTexture() {
		previewFailed = false;
		try (var image = com.mojang.blaze3d.platform.NativeImage.read(new java.io.ByteArrayInputStream(newSkin))) {
			net.minecraft.resources.Identifier id = net.minecraft.resources.Identifier.fromNamespaceAndPath("skinset", "editor/" + System.nanoTime());
			var copy = new com.mojang.blaze3d.platform.NativeImage(image.getWidth(), image.getHeight(), false);
			copy.copyFrom(image);
			minecraft.getTextureManager().register(id, new net.minecraft.client.renderer.texture.DynamicTexture(() -> id.toString(), copy));
			previewTexture = id;
		} catch (Exception e) {
			previewTexture = null;
			previewFailed = true; // not tried again every frame
		}
	}

	private boolean previewFailed;

	private net.minecraft.resources.Identifier previewTexture;

	void releasePreviewTexture() {
		if (previewTexture != null) {
			minecraft.getTextureManager().release(previewTexture);
			previewTexture = null;
		}
	}

	@Override
	public void removed() {
		if (!dialogOpen) {
			releasePreviewTexture();
		}
		dialogOpen = false;
	}

	private int pickerCount;

	/** All capes to pick from, plus the one this look already wears when the list does not have it (it must show too). */
	private java.util.List<CapeChoices.Choice> capeChoices() {
		java.util.List<CapeChoices.Choice> all = CapeChoices.all();
		if (cape != null && all.stream().noneMatch(c -> cape.equals(c.ref()))) {
			all = new java.util.ArrayList<>(all);
			all.add(new CapeChoices.Choice(cape, CapeChoices.label(cape)));
		}
		return all;
	}

	@Override
	public void tick() {
		// Account capes load in the background; lay the picker out again when they arrive.
		if (capeChoices().size() != pickerCount) {
			rebuildWidgets();
		}
	}

	private PlayerSkin previewSkin() {
		PlayerSkin base = null;
		if (newSkin != null && previewTexture == null && !previewFailed) {
			registerPreviewTexture(); // released while another screen was on top (Change skin, then Cancel)
		}
		if (newSkin != null && previewTexture != null) {
			ClientAsset.Texture body = new ClientAsset.ResourceTexture(previewTexture, previewTexture);
			base = PlayerSkin.insecure(body, null, null, net.minecraft.world.entity.player.PlayerModelType.WIDE);
		} else if (newSkin == null) {
			base = textures.skinOf(look);
		}
		if (base == null) {
			base = minecraft.getSkinManager().createLookup(minecraft.getGameProfile(), false).get();
		}
		base = new PlayerSkin(base.body(), base.cape(), base.elytra(),
				"slim".equals(model) ? net.minecraft.world.entity.player.PlayerModelType.SLIM : net.minecraft.world.entity.player.PlayerModelType.WIDE,
				base.secure());
		CapeTextures.Tex t = CapeChoices.texture(cape);
		if (t != null) {
			ClientAsset.ResourceTexture texture = new ClientAsset.ResourceTexture(t.id(), t.id());
			return base.with(PlayerSkin.Patch.create(Optional.empty(), Optional.of(texture), Optional.of(texture), Optional.empty()));
		}
		if (SkinPreset.NO_CAPE.equals(cape)) {
			return new PlayerSkin(base.body(), null, null, base.model(), base.secure());
		}
		return base;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		// Whatever lies under the drop-down is not drawn, so it shows the blurred background only.
		Ui.around(g, this, picker.bounds(), () -> drawContent(g, mouseX, mouseY, partialTick));
		picker.render(g, font, mouseX, mouseY);
	}

	private void drawContent(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		smooth.update();
		super.extractRenderState(g, mouseX, mouseY, partialTick);
		smooth.drawBar(g);
		Ui.centeredText(g, font, title, width / 2, (Chrome.HEADER - 8) / 2, Chrome.WHITE);
		int y = preview.getY() + preview.getHeight() + 4;
		Ui.centeredText(g, font, Component.translatable("skinset.rotate"), leftWidth / 2, y, Chrome.MUTED);
		if (status != statusShown) { // a new message: a failure is a red plate, anything else an accent one; the whole text is in its tooltip
			statusShown = status;
			if (!status.getString().isEmpty()) {
				var color = status.getStyle().getColor();
				boolean bad = color != null && color.getValue() == net.minecraft.network.chat.TextColor.fromLegacyFormat(ChatFormatting.RED).getValue();
				toasts.show(bad ? Toast.Kind.ERROR : Toast.Kind.INFO, bad ? Icon.CROSS : Icon.MORE, status, status);
			}
		}
		if (OwnedCapes.state() == OwnedCapes.State.LOADING) {
			toasts.pin(Toast.Kind.INFO, Icon.RECENT, Component.translatable("skinset.add.loading"), null);
		}
		toasts.render(g, font, mouseX, mouseY, leftWidth / 2, y + 11, leftWidth - 2 * Chrome.PAD);
	}

	@Override
	public void onClose() {
		// A brand new look is kept even if the editor is cancelled: the skin was already imported.
		minecraft.setScreenAndShow(parent);
	}

	private boolean saved;

	private void save() {
		String value = name.getValue().trim();
		if (value.isEmpty()) {
			return;
		}
		try {
			if (newSkin != null) {
				store.replaceSkin(look, newSkin, newSkinModel);
				textures.forget(look);
			}
			look.name = value;
			look.tags = SkinPreset.parseTags(tags.getValue());
			String where = store.createFolder(folder.getValue());
			look.folder = where;
			look.model = model;
			look.cape = cape;
			look.layersOn = manageLayers ? new ArrayList<>(layers) : null;
			look.watchPath = watchPath;
			store.save();
			SkinPreset shown = LocalAppearance.skin();
			if (shown != null && shown.id.equals(look.id)) {
				// The look on screen was edited: show the edit and send it to the account too.
				AppearanceService.apply(look);
			}
			saved = true;
			onClose();
		} catch (SkinException e) {
			status = Component.translatable(e.key()).withStyle(ChatFormatting.RED);
		}
	}
}
