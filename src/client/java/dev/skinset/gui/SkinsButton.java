package dev.skinset.gui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** A small square vanilla-looking button with the clothes icon only; the label shows as a tooltip. */
public final class SkinsButton extends Button.Plain {
	private static final Identifier ICON = Identifier.fromNamespaceAndPath("skinset", "textures/gui/skins.png");

	public SkinsButton(int x, int y, int size, Component label, OnPress onPress) {
		super(x, y, size, size, Component.empty(), onPress, DEFAULT_NARRATION);
		setTooltip(Tooltip.create(label));
	}

	@Override
	protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractContents(g, mouseX, mouseY, partialTick);
		// With the button's own alpha: the title screen fades its buttons in, and the icon must fade in with them.
		g.blit(RenderPipelines.GUI_TEXTURED, ICON, getX() + (getWidth() - 16) / 2, getY() + (getHeight() - 16) / 2,
				0f, 0f, 16, 16, 16, 16, 16, 16, net.minecraft.util.ARGB.white(alpha));
	}
}
