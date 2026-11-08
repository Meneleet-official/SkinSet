package dev.skinset.gui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;

/**
 * The small 3D figure on every skin card (library, catalog, apps, review): one look everywhere, completely still,
 * turned a little like a figure on a shelf (towards you when hovered). It is built from the plain vanilla model on
 * purpose, so resource packs that replace or animate the player never change it.
 */
final class CardFigure {
	/** Same proportions as vanilla's player preview: model height in blocks, pivot. */
	private static final float MODEL_HEIGHT = 2.125f;
	private static final float PIVOT_Y = -1.0625f;

	private final Model.Simple wide = new Model.Simple(
			LayerDefinition.create(PlayerModel.createMesh(CubeDeformation.NONE, false), 64, 64).bakeRoot(), RenderTypes::entityTranslucent);
	private final Model.Simple slim = new Model.Simple(
			LayerDefinition.create(PlayerModel.createMesh(CubeDeformation.NONE, true), 64, 64).bakeRoot(), RenderTypes::entityTranslucent);

	private final Model.Simple capeModel = new Model.Simple(
			net.minecraft.client.model.player.PlayerCapeModel.createCapeLayer().bakeRoot(), RenderTypes::entityTranslucent);

	/** The cape {@code capeTex} on the same pose as {@link #draw}; drawn before the figure so the body covers it. */
	void drawCape(GuiGraphicsExtractor g, Identifier capeTex, int x, int w, int boxTop, int boxBottom, float yaw, float pitch) {
		float scale = 0.97f * (boxBottom - boxTop) / MODEL_HEIGHT;
		g.skin(capeModel, capeTex, scale, pitch, yaw, PIVOT_Y, x + 2, boxTop, x + w - 2, boxBottom);
	}

	/** The same for a card: the pose {@link #draw(GuiGraphicsExtractor, Identifier, boolean, int, int, int, int, boolean)} uses. */
	void drawCape(GuiGraphicsExtractor g, Identifier capeTex, int x, int w, int boxTop, int boxBottom, boolean hover) {
		drawCape(g, capeTex, x, w, boxTop, boxBottom, hover ? 12f : 28f, -6f);
	}

	/**
	 * With 3D Skin Layers installed each skin gets a model of its own: the boxes live in the model's parts and the
	 * picture is drawn later than this call, so one shared model would show the last skin's layers on every card.
	 */
	private final java.util.Map<String, Model.Simple> layered = new java.util.LinkedHashMap<>(16, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(java.util.Map.Entry<String, Model.Simple> eldest) {
			return size() > 64;
		}
	};

	private Model.Simple modelFor(Identifier tex, boolean isSlim) {
		if (!dev.skinset.client.SkinLayers3D.hasLayers(tex, isSlim)) {
			return isSlim ? slim : wide;
		}
		String key = tex + (isSlim ? "#slim" : "#wide");
		Model.Simple own = layered.get(key);
		if (own == null) {
			own = new Model.Simple(LayerDefinition.create(PlayerModel.createMesh(CubeDeformation.NONE, isSlim), 64, 64).bakeRoot(),
					RenderTypes::entityTranslucent);
			layered.put(key, own);
		}
		// Set again every time: a replaced skin keeps its texture name but has new boxes.
		dev.skinset.client.SkinLayers3D.injectCard(own.root(), tex, isSlim);
		return own;
	}

	/** Shadow pictures, one per skin picture: the same shape, in black at half the opacity. Oldest ones are released. */
	private static final java.util.Map<String, Identifier> SHADOWS = new java.util.LinkedHashMap<>(16, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(java.util.Map.Entry<String, Identifier> eldest) {
			if (size() > 48) {
				net.minecraft.client.Minecraft.getInstance().getTextureManager().release(eldest.getValue());
				return true;
			}
			return false;
		}
	};
	private static int shadowCount;

	/**
	 * The shadow picture of a skin: every pixel of the skin becomes black with half of the pixel's own opacity, so
	 * transparent parts of this very skin (no hat, bare sleeves) stay transparent and the shape is exactly its own.
	 * Null for a texture that is not one of ours (the pixels cannot be read).
	 */
	private static Identifier shadowOf(Identifier tex) {
		var textures = net.minecraft.client.Minecraft.getInstance().getTextureManager();
		if (!(textures.getTexture(tex) instanceof net.minecraft.client.renderer.texture.DynamicTexture dynamic) || dynamic.getPixels() == null) {
			return null;
		}
		var source = dynamic.getPixels();
		// The pixels are part of the key: a skin that is replaced keeps its texture name but gets a new shadow.
		String key = tex + "@" + System.identityHashCode(source);
		Identifier have = SHADOWS.get(key);
		if (have != null) {
			return have;
		}
		var shadow = new com.mojang.blaze3d.platform.NativeImage(source.getWidth(), source.getHeight(), false);
		for (int y = 0; y < source.getHeight(); y++) {
			for (int x = 0; x < source.getWidth(); x++) {
				shadow.setPixel(x, y, ((source.getPixel(x, y) >>> 24) / 2) << 24);
			}
		}
		Identifier id = Identifier.fromNamespaceAndPath("skinset", "shadow/" + shadowCount++);
		textures.register(id, new net.minecraft.client.renderer.texture.DynamicTexture(() -> id.toString(), shadow));
		SHADOWS.put(key, id);
		return id;
	}

	/**
	 * Draws the shadow of a figure: the figure itself (same skin, same shape, same 3D layers) in black at half opacity,
	 * moved {@code spread} pixels to the right, to be drawn before the figure. Where one figure stands in front of
	 * another it falls on the one behind.
	 */
	void outline(GuiGraphicsExtractor g, Identifier tex, boolean isSlim, int x, int w, int boxTop, int boxBottom, int spread) {
		Identifier shadow = shadowOf(tex);
		if (shadow == null) {
			return;
		}
		float scale = 0.97f * (boxBottom - boxTop) / MODEL_HEIGHT;
		g.skin(modelFor(shadow, isSlim), shadow, scale, 0f, 0f, PIVOT_Y, x + 2 + spread, boxTop, x + w - 2 + spread, boxBottom);
	}

	/** Draws the skin {@code tex} between {@code boxTop} and {@code boxBottom}, centred in x .. x + w. */
	void draw(GuiGraphicsExtractor g, Identifier tex, boolean isSlim, int x, int w, int boxTop, int boxBottom, boolean hover) {
		draw(g, tex, isSlim, x, w, boxTop, boxBottom, hover ? 12f : 28f, -6f);
	}

	/** The same, seen straight on: no turn, no tilt (the folder previews). */
	void drawStraight(GuiGraphicsExtractor g, Identifier tex, boolean isSlim, int x, int w, int boxTop, int boxBottom) {
		draw(g, tex, isSlim, x, w, boxTop, boxBottom, 0f, 0f);
	}

	/** Seen from a given direction: {@code yaw} turns it sideways, {@code pitch} tips it (negative from above). */
	void draw(GuiGraphicsExtractor g, Identifier tex, boolean isSlim, int x, int w, int boxTop, int boxBottom, float yaw, float pitch) {
		float scale = 0.97f * (boxBottom - boxTop) / MODEL_HEIGHT;
		g.skin(modelFor(tex, isSlim), tex, scale, pitch, yaw, PIVOT_Y, x + 2, boxTop, x + w - 2, boxBottom);
	}
}
