package dev.skinset.gui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ScrollableLayout;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/** A tab of titled option sections that scroll when the window is small, beside the player's own figure. */
abstract class OptionsScreen extends Screen {
	private final Screen parent;
	private final TabBar.Tab tab;
	private final SmoothScroll smooth = new SmoothScroll();
	private int leftWidth;
	private LookPreview preview;
	protected Component status = Component.empty();

	OptionsScreen(Screen parent, TabBar.Tab tab) {
		super(Component.translatable("skinset.title"));
		this.parent = parent;
		this.tab = tab;
	}

	/** Adds the sections. {@code width} is the width of a row, {@code half} of one of two buttons side by side. */
	abstract void build(LinearLayout column, int width, int half);

	@Override
	protected void init() {
		leftWidth = Chrome.stageWidth(this);
		int top = Chrome.contentTop();
		int bottom = Chrome.footerTop(this);
		TabBar.add(this, parent, tab, false, this::addRenderableWidget);

		Button done = Chrome.button("gui.done", b -> onClose(), this::addRenderableWidget);
		Chrome.footer(this, font, List.of(), List.of(done));

		int previewHeight = Math.max(60, Math.min(Chrome.PREVIEW_MAX, bottom - top - 2 * Chrome.PAD - 26));
		previewHeight = Math.min(previewHeight, (leftWidth - 2 * Chrome.PAD) * 4 / 3); // never wider than the stage
		int previewWidth = previewHeight * 3 / 4;
		preview = addRenderableWidget(new LookPreview(previewWidth, previewHeight, -35f, () -> new LookPreview.Look(LookPreview.ownSkin(), LookPreview.currentLayers(), false)).followHead());
		preview.setX((leftWidth - previewWidth) / 2);
		preview.setY(top + Math.max(Chrome.PAD, (bottom - top - previewHeight - 26) / 2));

		int panelX = leftWidth + Chrome.PAD;
		int panelW = width - panelX - Chrome.PAD;
		// Rows grow with the window up to a comfortable reading width, and then stand in the middle of the panel.
		// The scroll area puts the column 10 pixels in from the panel's left edge; as much is left on the right for the scrollbar.
		int columnW = panelW - 20;
		int fullW = Math.min(520, columnW);
		LinearLayout column = LinearLayout.vertical().spacing(2);
		column.defaultCellSetting().alignHorizontallyCenter();
		column.addChild(net.minecraft.client.gui.layouts.SpacerElement.width(columnW));
		build(column, fullW, (fullW - 4) / 2);

		ScrollableLayout scroll = new ScrollableLayout(minecraft, column, bottom - top - 2 * Chrome.PAD);
		scroll.arrangeElements();
		scroll.setX(panelX);
		scroll.setY(top + Chrome.PAD);
		smooth.attach(scroll, this::addRenderableWidget);
	}

	@Override
	public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
		return smooth.wheel(x, y, scrollY) || super.mouseScrolled(x, y, scrollX, scrollY);
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractBackground(g, mouseX, mouseY, partialTick);
		Chrome.drawFrame(g, this, leftWidth);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		smooth.update();
		super.extractRenderState(g, mouseX, mouseY, partialTick);
		smooth.drawBar(g);
		int y = preview.getY() + preview.getHeight() + 4;
		Ui.centeredText(g, font, Component.translatable("skinset.rotate"), leftWidth / 2, y, Chrome.MUTED);
		Ui.status(g, font, status, leftWidth / 2, y + 11, leftWidth - 2 * Chrome.PAD, Chrome.WHITE, 2, mouseX, mouseY);
	}

	@Override
	public void onClose() {
		minecraft.setScreenAndShow(parent);
	}
}
