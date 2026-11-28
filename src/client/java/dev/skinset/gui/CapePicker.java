package dev.skinset.gui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.skinset.cape.CapeTextures;
import dev.skinset.client.CapeChoices;
import dev.skinset.core.SkinPreset;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Cape thumbnails in rows that wrap, so every cape is visible (the editor's list scrolls as a whole); the name of the
 * hovered (or chosen) cape is shown underneath. The widget's height follows the number of capes when it is built.
 */
final class CapePicker extends AbstractWidget {
	private static final int CARD_W = 38;
	private static final int CARD_H = 58;
	private static final int GAP = 4;
	private static final int LABEL = 14;

	private final Supplier<List<CapeChoices.Choice>> choices;
	private final Supplier<String> selected;
	private final Consumer<String> onPick;
	private Component hovered;

	CapePicker(int width, Supplier<List<CapeChoices.Choice>> choices, Supplier<String> selected, Consumer<String> onPick) {
		super(0, 0, width, heightFor(width, choices.get().size()), Component.translatable("skinset.editor.cape"));
		this.choices = choices;
		this.selected = selected;
		this.onPick = onPick;
	}

	private static int cols(int width) {
		return Math.max(1, (width + GAP) / (CARD_W + GAP));
	}

	static int heightFor(int width, int count) {
		int rows = Math.max(1, (count + cols(width) - 1) / cols(width));
		return rows * (CARD_H + GAP) - GAP + LABEL;
	}

	private int cellX(int i) {
		return getX() + (i % cols(getWidth())) * (CARD_W + GAP);
	}

	private int cellY(int i) {
		return getY() + (i / cols(getWidth())) * (CARD_H + GAP);
	}

	@Override
	protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		Font font = Minecraft.getInstance().font;
		List<CapeChoices.Choice> list = choices.get();
		hovered = null;
		int gridBottom = getBottom() - LABEL;
		for (int i = 0; i < list.size(); i++) {
			CapeChoices.Choice c = list.get(i);
			int x = cellX(i);
			int y = cellY(i);
			if (y + CARD_H > gridBottom + 1) {
				break; // more capes arrived after the widget was sized; the screen rebuilds itself
			}
			boolean hover = mouseX >= x && mouseX < x + CARD_W && mouseY >= y && mouseY < y + CARD_H;
			boolean isSelected = Objects.equals(c.ref(), selected.get());
			if (hover) {
				hovered = c.label();
			}
			CardGrid.drawCardBase(g, x, y, CARD_W, CARD_H, hover);
			CardGrid.drawStates(g, x, y, CARD_W, CARD_H, isSelected, false, false, false, hover);
			CapeTextures.Tex t = CapeChoices.texture(c.ref());
			if (t != null) {
				int k = Math.max(1, t.width() / 64);
				// Front face of the cape: 10x16 at (1,1) in a 64x32 layout.
				g.blit(RenderPipelines.GUI_TEXTURED, t.id(), x + 4, y + 5, k, k, 30, 48, 10 * k, 16 * k, t.width(), t.height());
			} else {
				g.outline(x + 4, y + 5, 30, 48, 0x40FFFFFF);
				if (SkinPreset.NO_CAPE.equals(c.ref())) {
					Icon.CROSS.draw(g, x + (CARD_W - Icon.CROSS.w) / 2, y + CARD_H / 2 - 4, 0xFFFFFFFF);
				} else {
					String mark = c.ref() == null ? "=" : "…";
					g.text(font, mark, x + (CARD_W - font.width(mark)) / 2, y + CARD_H / 2 - 4, Ui.MUTED, false);
				}
			}
		}
		Component label = hovered != null ? hovered : CapeChoices.label(selected.get());
		Ui.text(g, font, label, getX() + 2, gridBottom + 4, getWidth() - 4, hovered != null ? Ui.TEXT : Ui.MUTED);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() != InputConstants.MOUSE_BUTTON_LEFT || !isMouseOver(event.x(), event.y())) {
			return false;
		}
		List<CapeChoices.Choice> list = choices.get();
		for (int i = 0; i < list.size(); i++) {
			int x = cellX(i);
			int y = cellY(i);
			if (event.x() >= x && event.x() < x + CARD_W && event.y() >= y && event.y() < y + CARD_H) {
				onPick.accept(list.get(i).ref());
				playDownSound(Minecraft.getInstance().getSoundManager());
				return true;
			}
		}
		return false;
	}

	@Override
	protected void updateWidgetNarration(NarrationElementOutput output) {
		defaultButtonNarrationText(output);
	}
}
