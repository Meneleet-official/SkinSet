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

	private EditBox name;
	private EditBox tags;
	private EditBox folder;
	private Button save;
	private Button classic;
	private Button slim;
	private LookPreview preview;
	private Component status = Component.empty();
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
				b -> minecraft.setScreenAndShow(new AddSkinScreen(this, this::skinChosen)), this::addRenderableWidget);
		List<Button> left = new ArrayList<>(List.of(changeSkin));
		if (parent instanceof SkinSetScreen library) {
			left.add(Chrome.button("skinset.duplicate", b -> {
				library.duplicate(look);
				minecraft.setScreenAndShow(parent);
			}, this::addRenderableWidget));
			left.add(Chrome.button("skinset.delete", Ui.Style.DANGER, b -> library.confirmDelete(look, this), this::addRenderableWidget));
		}
		Chrome.footer(this, font, left, List.of(save, cancel));

		int previewHeight = Math.max(60, Math.min(190, bottom - top - 2 * Chrome.PAD - 26));
		int previewWidth = previewHeight * 3 / 4;
		preview = addRenderableWidget(new LookPreview(previewWidth, previewHeight, -35f, () -> new LookPreview.Look(previewSkin(), manageLayers ? LookPreview.layersOf(layers) : LookPreview.currentLayers(), false)).followHead());
		preview.setX((leftWidth - previewWidth) / 2);
		preview.setY(top + Math.max(Chrome.PAD, (bottom - top - previewHeight - 26) / 2));

		int panelX = leftWidth + Chrome.PAD;
		int panelW = width - panelX - Chrome.PAD;
		int fullW = Math.min(320, panelW - 14);
		int colW = (fullW - 4) / 2;
		LinearLayout column = LinearLayout.vertical().spacing(4);

		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.editor.name")));
		String oldName = name == null ? look.name : name.getValue();
		name = column.addChild(new Ui.FlatEditBox(font, fullW, 18, Component.translatable("skinset.edit.name")));
		name.setMaxLength(32);
		name.setValue(oldName);
		name.setResponder(s -> save.active = !s.isBlank());

		// Model: two flat tabs, the chosen one is highlighted. What the look is comes first, how it is filed after.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.editor.model")));
		LinearLayout models = column.addChild(LinearLayout.horizontal().spacing(4));
		classic = models.addChild(Ui.button(Component.translatable("skinset.model.wide"), Ui.Style.TAB, b -> setModel("wide")));
		classic.setWidth(colW);
		slim = models.addChild(Ui.button(Component.translatable("skinset.model.slim"), Ui.Style.TAB, b -> setModel("slim")));
		slim.setWidth(colW);

		// Cape: pick it by sight.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.editor.cape")));
		pickerCount = capeChoices().size();
		column.addChild(new CapePicker(fullW, this::capeChoices, () -> cape, ref -> cape = ref));

		// Outer layers: a master switch plus one row per layer, in the same rows as the settings screen.
		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.editor.layers")));
		column.addChild(new Ui.OptionRow(fullW, Component.translatable("skinset.editor.layers_manage"),
				() -> Component.translatable(manageLayers ? "options.on" : "options.off"), () -> manageLayers,
				() -> {
					manageLayers = !manageLayers;
					refresh();
				}, false));
		layerDoll = column.addChild(new LayerDoll(fullW, false, part -> layers.contains(part.getSerializedName()), part -> {
			String id = part.getSerializedName();
			if (!layers.remove(id)) {
				layers.add(id);
			}
		}, () -> manageLayers));

		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.editor.tags")));
		String oldTags = tags == null ? look.tagsText() : tags.getValue();
		tags = column.addChild(new Ui.FlatEditBox(font, fullW, 18, Component.translatable("skinset.editor.tags")));
		tags.setMaxLength(320);
		tags.setHint(Component.translatable("skinset.editor.tags_hint").withStyle(ChatFormatting.DARK_GRAY));
		tags.setValue(oldTags);
		// A drop-down with the tags that already exist: tick them, rename them, delete them, or make a new one.
		Ui.FlatButton pickTags = column.addChild(Ui.button(Component.translatable("skinset.editor.pick_tags"), Ui.Style.ACTION, b -> openTagList(b)));
		pickTags.setWidth(fullW);

		column.addChild(new Ui.Heading(fullW, Component.translatable("skinset.editor.folder")));
		String oldFolder = folder == null ? (look.folder == null ? "" : look.folder) : folder.getValue();
		folder = column.addChild(new Ui.FlatEditBox(font, fullW, 18, Component.translatable("skinset.editor.folder")));
		folder.setMaxLength(120);
		folder.setHint(Component.translatable("skinset.editor.folder_hint").withStyle(ChatFormatting.DARK_GRAY));
		folder.setValue(oldFolder);
		Ui.FlatButton pickFolder = column.addChild(Ui.button(Component.translatable("skinset.editor.pick_folder"), Ui.Style.ACTION, b -> openFolderList(b)));
		pickFolder.setWidth(fullW);

		ScrollableLayout scroll = new ScrollableLayout(minecraft, column, bottom - top - 2 * Chrome.PAD);
		scroll.setMinWidth(panelW);
		scroll.arrangeElements();
		scroll.setX(panelX);
		scroll.setY(top + Chrome.PAD);
		smooth.attach(scroll, this::addRenderableWidget);
		refresh();
	}

	private LayerDoll layerDoll;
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
	private void openTagList(net.minecraft.client.gui.components.AbstractWidget button) {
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
		((Ui.FlatButton) classic).setSelected(model.equals("wide"));
		((Ui.FlatButton) slim).setSelected(model.equals("slim"));
	}
	private void skinChosen(dev.skinset.core.SkinSources.Fetched f) throws SkinException {
		dev.skinset.core.SkinImages.Normalized n = dev.skinset.core.SkinImages.normalize(f.png());
		newSkin = n.png();
		newSkinModel = f.model() != null ? f.model() : n.slimGuess() ? "slim" : "wide";
		model = newSkinModel;
		releasePreviewTexture();
		try (var image = com.mojang.blaze3d.platform.NativeImage.read(new java.io.ByteArrayInputStream(newSkin))) {
			net.minecraft.resources.Identifier id = net.minecraft.resources.Identifier.fromNamespaceAndPath("skinset", "editor/" + System.nanoTime());
			var copy = new com.mojang.blaze3d.platform.NativeImage(image.getWidth(), image.getHeight(), false);
			copy.copyFrom(image);
			minecraft.getTextureManager().register(id, new net.minecraft.client.renderer.texture.DynamicTexture(() -> id.toString(), copy));
			previewTexture = id;
		} catch (Exception e) {
			previewTexture = null;
		}
		status = Component.translatable("skinset.editor.skin_changed");
	}

	private net.minecraft.resources.Identifier previewTexture;

	private void releasePreviewTexture() {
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
		smooth.drawBar(g, width - Chrome.PAD - 2);
		g.centeredText(font, title, width / 2, (Chrome.HEADER - 8) / 2, Chrome.WHITE);
		int y = preview.getY() + preview.getHeight() + 4;
		g.centeredText(font, Component.translatable("skinset.rotate"), leftWidth / 2, y, Chrome.MUTED);
		Component shown = OwnedCapes.state() == OwnedCapes.State.LOADING && status.getString().isEmpty()
				? Component.translatable("skinset.add.loading") : status;
		Ui.status(g, font, shown, leftWidth / 2, y + 11, leftWidth - 2 * Chrome.PAD, Ui.accent(), 2, mouseX, mouseY);
	}

	@Override
	public void onClose() {
		if (created && !saved) {
			// A brand new look is kept even if the editor is cancelled: the skin was already imported.
		}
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
