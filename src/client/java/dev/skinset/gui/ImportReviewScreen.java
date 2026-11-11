package dev.skinset.gui;

import com.mojang.blaze3d.platform.NativeImage;
import dev.skinset.core.SkinException;
import dev.skinset.core.SkinSources;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.ClientAsset;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * The last stop before skins enter the library: each one can be renamed, given the other arm model (classic or slim)
 * or dropped from the list. Click a card to edit it on the left; Import adds them all.
 */
final class ImportReviewScreen extends Screen {
	private static final class Item {
		String name;
		String model;
		final byte[] png;
		Identifier tex;
		/** The picture could not be read: not tried again every frame. */
		boolean unreadable;
		/** Goes into the library when the list is confirmed. */
		boolean chosen;

		Item(SkinSources.Fetched f) {
			this.name = f.name() == null || f.name().isBlank() ? "Skin" : f.name();
			this.model = f.model() != null ? f.model() : "wide";
			this.png = f.png();
		}
	}

	private final Screen back;
	private final Screen done;
	private final AddSkinScreen.Importer importer;
	private final Component notice;
	private final List<Item> items = new ArrayList<>();
	private Item current;
	private Item hovered;
	private int leftWidth;
	private Ui.FlatEditBox name;
	private Button classic;
	private Button slim;
	private Button chooseAll;
	private Button importButton;
	private LookPreview preview;
	private ReviewGrid grid;
	private boolean setting;
	private int dockTop;

	/** {@code back} is where Cancel goes; {@code done} is shown after a successful import. */
	ImportReviewScreen(Screen back, Screen done, List<SkinSources.Fetched> fetched, AddSkinScreen.Importer importer) {
		this(back, done, fetched, importer, null, true);
	}

	/**
	 * {@code notice}, when there is one, replaces the hint at the bottom: something the player should know about this
	 * list. {@code chosen}: whether the skins start out chosen for adding (what the player picked) or not (a list to pick from).
	 */
	ImportReviewScreen(Screen back, Screen done, List<SkinSources.Fetched> fetched, AddSkinScreen.Importer importer, Component notice, boolean chosen) {
		super(Component.translatable("skinset.review.title"));
		this.back = back;
		this.done = done;
		this.importer = importer;
		this.notice = notice;
		for (SkinSources.Fetched f : fetched) {
			Item item = new Item(f);
			item.chosen = chosen;
			items.add(item);
		}
		current = items.isEmpty() ? null : items.get(0);
	}

	@Override
	protected void init() {
		leftWidth = Chrome.stageWidth(this);
		int top = Chrome.contentTop();
		int bottom = Chrome.footerTop(this);

		importButton = Chrome.button("skinset.import", Ui.Style.PRIMARY, b -> importChosen(), this::addRenderableWidget);
		importButton.setMessage(Component.translatable("skinset.review.import", items.size())); // so the footer sizes it right
		Button cancel = Chrome.button("gui.cancel", b -> onClose(), this::addRenderableWidget);
		Chrome.footer(this, font, List.of(), List.of(importButton, cancel));

		// Stage: the skin as it will look, its name, the arm model, and choosing the whole list at once.
		int inner = leftWidth - 2 * 12;
		// The name and the buttons form a dock fixed to the bottom of the panel; the preview takes what is left above.
		dockTop = bottom - 8 - 44;
		int previewHeight = Math.max(60, Math.min(190, dockTop - 24 - top - 16));
		int previewWidth = previewHeight * 3 / 4;
		int blockTop = top + Math.max(8, (dockTop - 24 - top - previewHeight) / 2);
		preview = addRenderableWidget(new LookPreview(previewWidth, previewHeight, -35f, this::look).followHead().playful());
		preview.setX((leftWidth - previewWidth) / 2);
		preview.setY(blockTop);
		int y = dockTop - 24;
		String old = name == null ? "" : name.getValue();
		name = addRenderableWidget(new Ui.FlatEditBox(font, 12, y, inner, 18, Component.translatable("skinset.edit.name")));
		name.setMaxLength(32);
		name.setResponder(s -> {
			if (!setting && current != null) {
				current.name = s;
				current.chosen = true; // edited because it is wanted
			}
		});
		y = dockTop;
		int half = (inner - 4) / 2;
		classic = Ui.button(Component.translatable("skinset.model.wide"), Ui.Style.TAB, b -> setModel("wide"));
		classic.setRectangle(half, 20, 12, y);
		addRenderableWidget(classic);
		slim = Ui.button(Component.translatable("skinset.model.slim"), Ui.Style.TAB, b -> setModel("slim"));
		slim.setRectangle(inner - half - 4, 20, 12 + half + 4, y);
		addRenderableWidget(slim);
		chooseAll = Chrome.button("skinset.review.all", b -> {
			boolean all = allChosen();
			items.forEach(i -> i.chosen = !all);
		}, this::addRenderableWidget);
		chooseAll.setRectangle(inner, 20, 12, dockTop + 24);

		int panelX = leftWidth + Chrome.PAD;
		grid = addRenderableWidget(new ReviewGrid(font));
		grid.setX(panelX);
		grid.setY(top + Chrome.PAD + 2);
		grid.setWidth(width - panelX - Chrome.PAD);
		grid.setHeight(bottom - Chrome.PAD - grid.getY());
		show(current);
		if (!old.isEmpty() && current != null) {
			setting = true;
			name.setValue(old);
			setting = false;
		}
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractBackground(g, mouseX, mouseY, partialTick);
		Chrome.drawFrame(g, this, leftWidth);
		Chrome.dock(g, leftWidth, dockTop - 29, Chrome.footerTop(this) - 4);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(g, mouseX, mouseY, partialTick);
		List<Item> chosen = chosen();
		importButton.setMessage(Component.translatable("skinset.review.import", chosen.size()));
		importButton.active = !chosen.isEmpty() && chosen.stream().noneMatch(i -> i.name.isBlank());
		chooseAll.setMessage(Component.translatable(allChosen() ? "skinset.review.none" : "skinset.review.all"));
		Ui.text(g, font, notice != null ? notice : Component.translatable("skinset.review.hint"), Chrome.PAD, Chrome.footerTop(this) + (Chrome.FOOTER - 8) / 2,
				importButton.getX() - 2 * Chrome.PAD, notice != null ? 0xFFFFC857 : Ui.DIM);
	}

	private List<Item> chosen() {
		return items.stream().filter(i -> i.chosen).toList();
	}

	private boolean allChosen() {
		return items.stream().allMatch(i -> i.chosen);
	}

	/** Points the left side at an item. */
	private void show(Item item) {
		current = item;
		setting = true;
		name.setValue(item == null ? "" : item.name);
		setting = false;
		name.setEditable(item != null);
		classic.active = item != null;
		slim.active = item != null;
		((Ui.FlatButton) classic).setSelected(item != null && item.model.equals("wide"));
		((Ui.FlatButton) slim).setSelected(item != null && item.model.equals("slim"));
	}

	private void setModel(String model) {
		if (current != null) {
			current.model = model;
			current.chosen = true;
			show(current);
		}
	}

	/** The skin under the mouse, so a click can stay for choosing; without one, the skin last clicked. */
	private LookPreview.Look look() {
		PlayerSkin own = LookPreview.ownSkin();
		Item item = hovered != null ? hovered : current;
		if (item == null) {
			return new LookPreview.Look(own, LookPreview.currentLayers(), false);
		}
		Identifier tex = textureOf(item);
		if (tex == null) {
			return new LookPreview.Look(own, LookPreview.currentLayers(), false);
		}
		PlayerSkin skin = PlayerSkin.insecure(new ClientAsset.ResourceTexture(tex, tex), null, null,
				"slim".equals(item.model) ? PlayerModelType.SLIM : PlayerModelType.WIDE);
		return new LookPreview.Look(skin, LookPreview.currentLayers(), false);
	}

	private void importChosen() {
		for (Item i : chosen()) {
			try {
				importer.accept(new SkinSources.Fetched(i.name.trim(), i.model, i.png));
			} catch (SkinException e) {
				org.slf4j.LoggerFactory.getLogger("skinset").warn("Could not import {}: {}", i.name, e.key());
			}
		}
		releaseAll();
		minecraft.setScreenAndShow(done);
	}

	@Override
	public void onClose() {
		releaseAll();
		minecraft.setScreenAndShow(back);
	}

	@Override
	public void removed() {
		releaseAll();
	}

	private void releaseAll() {
		items.forEach(this::release);
	}

	private void release(Item i) {
		if (i.tex != null) {
			minecraft.getTextureManager().release(i.tex);
			i.tex = null;
		}
	}

	private Identifier textureOf(Item i) {
		if (i.tex == null && !i.unreadable) {
			try (NativeImage image = NativeImage.read(new ByteArrayInputStream(dev.skinset.core.SkinImages.normalize(i.png).png()))) { // unchecked data until now
				Identifier id = Identifier.fromNamespaceAndPath("skinset", "review/" + System.nanoTime());
				NativeImage copy = new NativeImage(image.getWidth(), image.getHeight(), false);
				copy.copyFrom(image);
				minecraft.getTextureManager().register(id, new DynamicTexture(() -> id.toString(), copy));
				i.tex = id;
			} catch (Exception e) {
				i.unreadable = true;
				return null;
			}
		}
		return i.tex;
	}

	private final class ReviewGrid extends CardGrid {
		private final CardFigure figure = new CardFigure();

		ReviewGrid(Font font) {
			super(font);
		}

		@Override
		int cardCount() {
			return items.size();
		}

		@Override
		int selectedIndex() {
			return items.indexOf(current);
		}

		@Override
		Component cardName(int index) {
			return Component.literal(items.get(index).name);
		}

		@Override
		void clicked(int index) {
			Item item = items.get(index);
			item.chosen = !item.chosen;
			show(item);
		}

		/** Walking the cards with the arrow keys only looks at them; choosing is for clicks. */
		@Override
		void moved(int index) {
			show(items.get(index));
		}

		@Override
		protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
			hovered = null;
			super.extractWidgetRenderState(g, mouseX, mouseY, partialTick);
		}

		@Override
		void drawCard(GuiGraphicsExtractor g, int index, int x, int y, int w, int h, boolean hover) {
			Item item = items.get(index);
			boolean isCurrent = item == current;
			if (hover) {
				hovered = item;
			}
			drawStates(g, x, y, w, h, isCurrent, item.chosen, false, true, hover);
			if (hover) {
				g.fill(x + 1, y + h - 2, x + w - 1, y + h - 1, Ui.accent());
			}
			Identifier tex = textureOf(item);
			if (tex != null) {
				figure.draw(g, tex, "slim".equals(item.model), x, w, y + 6, y + h - 28, hover);
			}
			g.centeredText(font, fit(item.name.isBlank() ? "?" : item.name, w - 8), x + w / 2, y + h - 24, hover ? Ui.accent() : isCurrent ? ACCENT : MUTED);
			g.centeredText(font, Component.translatable("slim".equals(item.model) ? "skinset.model.slim" : "skinset.model.wide"),
					x + w / 2, y + h - 13, MUTED);
		}
	}
}
