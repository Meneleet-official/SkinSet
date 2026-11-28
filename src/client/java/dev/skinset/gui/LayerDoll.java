package dev.skinset.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerModelPart;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * The outer layers as a small figure: hat, jacket, sleeves and pants are each a piece you click to switch. A piece
 * with its layer on is drawn whole in the accent colour; with it off, the same piece shows only its frame, dimmer.
 */
final class LayerDoll extends AbstractWidget {
	private static final int DEFAULT_SCALE = 3;
	private static final Identifier HEAD = icon("head");
	private static final Identifier HEAD_OFF = icon("head_off");
	private static final Identifier BODY = icon("body");
	private static final Identifier BODY_OFF = icon("body_off");
	private static final Identifier LIMB = icon("nr");
	private static final Identifier LIMB_OFF = icon("nr_off");
	private static final Identifier CAPE = icon("cape");
	private static final Identifier CAPE_OFF = icon("cape_off");

	/** One clickable piece: where it sits on the 16x32 figure, its picture size and the layer it switches. */
	private record Piece(PlayerModelPart part, int x, int y, int w, int h, Identifier on, Identifier off) {
	}

	private static final Piece[] PIECES = {
			new Piece(PlayerModelPart.HAT, 4, 0, 8, 8, HEAD, HEAD_OFF),
			new Piece(PlayerModelPart.JACKET, 4, 8, 8, 12, BODY, BODY_OFF),
			// The figure faces the viewer, so its right side is on the left of the picture.
			new Piece(PlayerModelPart.RIGHT_SLEEVE, 0, 8, 4, 12, LIMB, LIMB_OFF),
			new Piece(PlayerModelPart.LEFT_SLEEVE, 12, 8, 4, 12, LIMB, LIMB_OFF),
			new Piece(PlayerModelPart.RIGHT_PANTS_LEG, 4, 20, 4, 12, LIMB, LIMB_OFF),
			new Piece(PlayerModelPart.LEFT_PANTS_LEG, 8, 20, 4, 12, LIMB, LIMB_OFF),
			// The cape hangs behind the figure: its piece stands to the right of it.
			new Piece(PlayerModelPart.CAPE, 18, 8, 10, 16, CAPE, CAPE_OFF),
	};

	private final Predicate<PlayerModelPart> state;
	private final Consumer<PlayerModelPart> toggle;
	private final BooleanSupplier enabled;
	private final Piece[] pieces;
	private final int figureWidth;
	/** GUI pixels per pixel of the figure. */
	private final int S;
	/** Drawn on a dark panel with an accent bar down its left edge, the figure in the middle of it. */
	private final boolean framed;

	LayerDoll(int width, boolean withCape, Predicate<PlayerModelPart> state, Consumer<PlayerModelPart> toggle, BooleanSupplier enabled) {
		this(width, withCape, DEFAULT_SCALE, state, toggle, enabled);
	}

	LayerDoll(int width, boolean withCape, int scale, Predicate<PlayerModelPart> state, Consumer<PlayerModelPart> toggle, BooleanSupplier enabled) {
		this(width, 32 * scale + 14, false, withCape, scale, state, toggle, enabled);
	}

	/** The figure on a panel {@code width} by {@code height}, in the style of the rows beside it. */
	LayerDoll(int width, int height, boolean withCape, int scale, Predicate<PlayerModelPart> state, Consumer<PlayerModelPart> toggle, BooleanSupplier enabled) {
		this(width, height, true, withCape, scale, state, toggle, enabled);
	}

	private LayerDoll(int width, int height, boolean framed, boolean withCape, int scale, Predicate<PlayerModelPart> state, Consumer<PlayerModelPart> toggle, BooleanSupplier enabled) {
		super(0, 0, width, height, Component.empty());
		this.framed = framed;
		this.S = scale;
		this.state = state;
		this.toggle = toggle;
		this.enabled = enabled;
		this.pieces = withCape ? PIECES : java.util.Arrays.stream(PIECES).filter(p -> p.part != PlayerModelPart.CAPE).toArray(Piece[]::new);
		this.figureWidth = withCape ? 28 : 16;
	}

	private static Identifier icon(String name) {
		return Identifier.fromNamespaceAndPath("skinset", "textures/gui/layers/" + name + ".png");
	}

	/** The top of the figure: in the middle of the height there is (the name of the piece under the mouse has the last 14 pixels). */
	private int top() {
		return getY() + Math.max(0, (getHeight() - (32 * S + 14)) / 2);
	}

	private int originX() {
		return getX() + (getWidth() - figureWidth * S) / 2;
	}

	private Piece pieceAt(double mx, double my) {
		for (Piece p : pieces) {
			int x = originX() + p.x * S;
			int y = top() + p.y * S;
			if (mx >= x && mx < x + p.w * S && my >= y && my < y + p.h * S) {
				return p;
			}
		}
		return null;
	}

	@Override
	protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		if (framed) {
			g.fill(getX(), getY(), getRight(), getBottom(), 0x58000000);
			g.fill(getX(), getY(), getX() + 2, getBottom(), Ui.accent() | 0xFF000000);
		}
		boolean live = enabled.getAsBoolean();
		Piece hovered = live ? pieceAt(mouseX, mouseY) : null;
		int accent = Ui.accent();
		for (Piece p : pieces) {
			boolean on = state.test(p.part);
			int x = originX() + p.x * S;
			int y = top() + p.y * S;
			// Always white (a layer that is on is the whole piece, one that is off only its frame); the piece under the
			// mouse takes the accent colour.
			int tint = !live ? 0xFF606060 : p == hovered ? accent : 0xFFFFFFFF;
			g.blit(RenderPipelines.GUI_TEXTURED, on ? p.on : p.off, x, y, 0f, 0f, p.w * S, p.h * S, p.w, p.h, p.w, p.h, tint);
		}
		Component label = hovered != null ? hovered.part.getName() : Component.empty();
		if (hovered != null) {
			Ui.centeredText(g, Minecraft.getInstance().font, label, getX() + getWidth() / 2, top() + 32 * S + 4, accent);
		}
	}

	@Override
	public void onClick(MouseButtonEvent event, boolean doubleClick) {
		if (!enabled.getAsBoolean()) {
			return;
		}
		Piece p = pieceAt(event.x(), event.y());
		if (p != null) {
			toggle.accept(p.part);
		}
	}

	@Override
	protected void updateWidgetNarration(NarrationElementOutput output) {
	}
}
