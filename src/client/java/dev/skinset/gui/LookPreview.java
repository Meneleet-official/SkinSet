package dev.skinset.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The look as it will appear in game: drawn by the real player renderer (so resource packs, the cape, elytra and the
 * outer layers all show), not the bare skin model. Drag to turn it.
 */
final class LookPreview extends AbstractWidget {
	/** What to show: the skin (with its cape), which outer layers are on, and whether to wear elytra. */
	record Look(PlayerSkin skin, Predicate<PlayerModelPart> layer, boolean elytra) {
	}

	private static final float PLAYER_HEIGHT = 1.8f;
	private static final long JUMP_MS = 450;
	/** Fixed id: animation mods (Entity Model Features and the like) keep per-entity state keyed by it. */
	private static final int PREVIEW_ID = dev.skinset.client.SkinLayers3D.MANNEQUIN_ID;

	private final Supplier<Look> look;
	private final long created = System.currentTimeMillis();
	private float yaw;
	private ItemStack elytra;
	private final AvatarRenderState state = new AvatarRenderState();
	private double pressX;
	private double pressY;
	private boolean followMouse;
	private boolean playful;
	private boolean followHead;
	private float head;
	private long headAt;
	private boolean crouching;
	private long jumpStart;
	/** Stand-in entity for Entity Model Features (null without it): carries sneaking, height and age to the packs. */
	private EmfPreviewEntity emfEntity;
	private boolean emfTried;
	/** Where the figure may draw (x0, y0, x1, y1), or null for the stage of the screen it is on. */
	private int[] clip;

	LookPreview(int width, int height, float yaw, Supplier<Look> look) {
		super(0, 0, width, height, Component.empty());
		this.yaw = yaw;
		this.look = look;
	}

	void setYaw(float yaw) {
		this.yaw = yaw;
	}

	/** The figure looks at the mouse instead of being turned by dragging (title screen, pause menu). */
	LookPreview followMouse() {
		followMouse = true;
		return this;
	}

	/** Only the head follows the mouse; the body keeps the angle it was dragged to (the skins and capes screens). */
	LookPreview followHead() {
		followHead = true;
		return this;
	}

	/** A click makes the figure jump; a click with Shift toggles crouching. */
	LookPreview playful() {
		playful = true;
		return this;
	}
	@Override
	protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		Look l = look.get();
		if (l == null || l.skin() == null) {
			return;
		}
		ItemStack chest = ItemStack.EMPTY;
		if (l.elytra()) {
			if (elytra == null) {
				elytra = elytraStack();
			}
			if (elytra != null) {
				chest = elytra;
			}
		}
		// One state for the life of the widget: animation mods keep their interpolation in it, so a fresh state
		// every frame made resource-pack animations restart (the figure shook).
		AvatarRenderState s = state;
		s.entityType = EntityTypes.PLAYER;
		s.skin = l.skin();
		s.showHat = l.layer().test(PlayerModelPart.HAT);
		s.showJacket = l.layer().test(PlayerModelPart.JACKET);
		s.showLeftSleeve = l.layer().test(PlayerModelPart.LEFT_SLEEVE);
		s.showRightSleeve = l.layer().test(PlayerModelPart.RIGHT_SLEEVE);
		s.showLeftPants = l.layer().test(PlayerModelPart.LEFT_PANTS_LEG);
		s.showRightPants = l.layer().test(PlayerModelPart.RIGHT_PANTS_LEG);
		s.showCape = l.layer().test(PlayerModelPart.CAPE) && l.skin().cape() != null;
		s.chestEquipment = chest;
		// Wings slightly open, so they read as elytra rather than a second cape.
		// Crouching spreads them out and tips them back, like the game does.
		s.elytraRotX = crouching ? 0.6981317f : (float) (Math.PI / 12);
		s.elytraRotY = crouching ? 0.08726646f : 0f;
		s.elytraRotZ = crouching ? -0.6981317f : (float) (-Math.PI / 12);
		s.lightCoords = LightCoordsUtil.FULL_BRIGHT;
		s.pose = crouching ? Pose.CROUCHING : Pose.STANDING;
		s.isCrouching = crouching;
		s.id = PREVIEW_ID;
		s.scale = 1f;
		s.boundingBoxHeight = PLAYER_HEIGHT;
		s.boundingBoxWidth = 0.6f;
		// Smooth, ever-growing time since the preview opened: the idle sway and resource-pack animations depend on it.
		s.ageInTicks = (System.currentTimeMillis() - created) / 50f;
		// The figure has no wind and no movement: the cape hangs at the model's own slight resting angle. (A "lift" here
		// made it stick out from the back and, with some packs, fly up.)
		s.capeLean = 0f;
		s.capeLean2 = 0f;
		s.capeFlap = 0f;
		if (followMouse) {
			// Like the inventory: the body turns a little towards the mouse, the head turns and tilts further.
			float dx = (float) Math.atan((getX() + getWidth() / 2f - mouseX) / 40f);
			float dy = (float) Math.atan((getY() + getHeight() * 0.25f - mouseY) / 40f);
			s.bodyRot = 180f + dx * 20f;
			// yRot is the head turn relative to the body (not an absolute angle): exactly the inventory's numbers.
			s.yRot = dx * 20f;
			s.xRot = -dy * 20f;
		} else if (followHead) {
			float dx = (float) Math.atan((getX() + getWidth() / 2f - mouseX) / 40f);
			float dy = (float) Math.atan((getY() + getHeight() * 0.25f - mouseY) / 40f);
			s.bodyRot = 180f + yaw;
			// yRot is relative to the body: aim the head at the mouse regardless of where the body points.
			float rel = net.minecraft.util.Mth.wrapDegrees(dx * 40f - yaw);
			// With the back turned to the viewer the head just faces forward; fading to that keeps it from snapping
			// from one shoulder to the other where the angle wraps around.
			float away = Math.max(0f, Math.min(1f, (180f - Math.abs(net.minecraft.util.Mth.wrapDegrees(yaw))) / 60f));
			float target = Math.max(-75f, Math.min(75f, rel)) * away;
			long now = System.nanoTime();
			float dt = headAt == 0 ? 0f : Math.min(0.1f, (now - headAt) / 1e9f);
			headAt = now;
			head += (target - head) * Math.min(1f, dt * 14f);
			s.yRot = head;
			s.xRot = -dy * 20f;
		} else {
			// Head and body turn together: the head is straight on the body (yRot is relative to it).
			s.bodyRot = 180f + yaw;
			s.yRot = 0f;
			s.xRot = 0f;
		}
		int lift = 0;
		double jumpHeight = 0;
		long sinceJump = System.currentTimeMillis() - jumpStart;
		if (sinceJump < JUMP_MS) {
			double arc = Math.sin(Math.PI * sinceJump / JUMP_MS);
			lift = (int) (arc * getHeight() * 0.18f);
			jumpHeight = arc * 0.5;
		}
		if (!emfTried) {
			emfTried = true;
			if (dev.skinset.core.Platform.isModLoaded("entity_model_features")) {
				try {
					emfEntity = EmfPreviewEntity.attach(s);
				} catch (Throwable t) {
					// A different EMF version than we were built against: keep the plain preview.
					emfEntity = null;
				}
			}
		}
		if (emfEntity != null) {
			emfEntity.update(s.ageInTicks, s.bodyRot, crouching, jumpHeight);
		}

		float pixelsPerBlock = getHeight() * 0.9f / PLAYER_HEIGHT;
		Quaternionf rotation = new Quaternionf().rotateZ((float) Math.PI);
		Vector3f translation = new Vector3f(0f, PLAYER_HEIGHT / 2f + 0.0625f, 0f);
		// The box clips what it draws: widen it sideways (same centre, same scale) so spread elytra are not cut off.
		int side = getWidth() / 2;
		// The box only bounds the picture's texture, and it is wider than the stage. A pack's own player model (custom
		// EMF/CEM models, big wings, effects) can fill all of it and spill over the cards: clip it to the panel it stands in.
		int[] c = clip != null ? clip : stageOf(Minecraft.getInstance().gui.screen());
		if (c != null) {
			g.enableScissor(c[0], c[1], c[2], c[3]);
		}
		g.entity(s, pixelsPerBlock, translation, rotation, null, getX() - side, getY() - lift, getRight() + side, getBottom() - lift);
		if (c != null) {
			g.disableScissor();
		}
	}

	/** Clips the figure to this rectangle (x0, y0, x1, y1) instead of the stage of the screen it is on. */
	LookPreview clipTo(int x0, int y0, int x1, int y1) {
		clip = new int[]{x0, y0, x1, y1};
		return this;
	}

	/**
	 * The stage panel {@link Chrome#drawFrame} draws on SkinSet's screens, when the figure stands in it; null elsewhere
	 * (then only the box clips).
	 */
	private int[] stageOf(net.minecraft.client.gui.screens.Screen screen) {
		if (screen == null || !screen.getClass().getPackageName().equals(LookPreview.class.getPackageName())) {
			return null;
		}
		int stage = Chrome.stageWidth(screen);
		if (getX() < 4 || getRight() > stage - 2) {
			return null;
		}
		return new int[]{4, Chrome.contentTop() + 4, stage - 2, Chrome.footerTop(screen) - 4};
	}

	/**
	 * An elytra stack that carries its own components. A plain {@code new ItemStack(Items.ELYTRA)} needs the item
	 * registry's components, which are not bound on the title screen before any world is loaded.
	 */
	private static ItemStack elytraStack() {
		var components = net.minecraft.core.component.DataComponentMap.builder()
				.set(net.minecraft.core.component.DataComponents.GLIDER, net.minecraft.util.Unit.INSTANCE)
				.set(net.minecraft.core.component.DataComponents.EQUIPPABLE,
						net.minecraft.world.item.equipment.Equippable.builder(net.minecraft.world.entity.EquipmentSlot.CHEST)
								.setAsset(net.minecraft.world.item.equipment.EquipmentAssets.ELYTRA).build())
				.build();
		return new ItemStack(new net.minecraft.core.Holder.Direct<>(Items.ELYTRA, components));
	}

	@Override
	protected void onDrag(MouseButtonEvent event, double dragX, double dragY) {
		// Turning only: dragging up or down does nothing, so the figure never tips over.
		if (!followMouse) {
			yaw -= (float) dragX * 2.5f;
		}
	}

	@Override
	public void onClick(MouseButtonEvent event, boolean doubleClick) {
		pressX = event.x();
		pressY = event.y();
	}

	@Override
	public void onRelease(MouseButtonEvent event) {
		// Press and release without moving is a click; anything else was a drag to turn the figure.
		if (!playful || Math.abs(event.x() - pressX) > 3 || Math.abs(event.y() - pressY) > 3) {
			return;
		}
		if (event.hasShiftDown()) {
			crouching = !crouching;
		} else if (System.currentTimeMillis() - jumpStart > JUMP_MS) {
			crouching = false;
			jumpStart = System.currentTimeMillis();
		}
	}

	@Override
	protected void updateWidgetNarration(NarrationElementOutput output) {
	}

	/** Layers as the player has them set in the game options. */
	static Predicate<PlayerModelPart> currentLayers() {
		var options = Minecraft.getInstance().options;
		return options::isModelPartEnabled;
	}

	/** Layers a look stores, or the current options when the look leaves them alone (null). Cape follows the options. */
	static Predicate<PlayerModelPart> layersOf(java.util.List<String> layersOn) {
		if (layersOn == null) {
			return currentLayers();
		}
		var options = Minecraft.getInstance().options;
		return part -> part == PlayerModelPart.CAPE ? options.isModelPartEnabled(part) : layersOn.contains(part.getSerializedName());
	}

	/** The player's own skin as the game shows it now, including a cape chosen in SkinSet. */
	static PlayerSkin ownSkin() {
		Minecraft mc = Minecraft.getInstance();
		PlayerSkin base = mc.getSkinManager().createLookup(mc.getGameProfile(), false).get();
		var local = dev.skinset.client.LocalAppearance.skinTexture();
		if (local != null && dev.skinset.client.LocalAppearance.skin() != null) {
			// The look worn through SkinSet, which is what other screens and the world show for this player.
			var body = new net.minecraft.core.ClientAsset.ResourceTexture(local, local);
			var model = dev.skinset.client.LocalAppearance.skin().slim()
					? net.minecraft.world.entity.player.PlayerModelType.SLIM : net.minecraft.world.entity.player.PlayerModelType.WIDE;
			base = new PlayerSkin(body, base.cape(), base.elytra(), model, base.secure());
		} else if (base.body().texturePath().getPath().startsWith("textures/entity/player/")) {
			// The game still has only a default skin (Mojang has not answered yet, or the answer is slow or failed):
			// show the look this account wore last, as the library knows it, instead of a stranger.
			var known = dev.skinset.client.LocalAppearance.knownLook();
			var tex = known == null ? null : dev.skinset.client.LocalAppearance.knownTexture(known);
			if (tex != null) {
				var body = new net.minecraft.core.ClientAsset.ResourceTexture(tex, tex);
				var model = known.slim() ? net.minecraft.world.entity.player.PlayerModelType.SLIM : net.minecraft.world.entity.player.PlayerModelType.WIDE;
				base = new PlayerSkin(body, base.cape(), base.elytra(), model, base.secure());
			}
		}
		if (dev.skinset.client.LocalAppearance.overridesCape()) {
			return withCape(base, dev.skinset.client.LocalAppearance.capeRef(), base);
		}
		return base;
	}

	/**
	 * {@code skin} wearing the cape {@code ref}: null keeps {@code fallback}'s cape (the one worn now), "none" takes it
	 * off, anything else is looked up among all cape providers (shown once its texture has loaded).
	 */
	static PlayerSkin withCape(PlayerSkin skin, String ref, PlayerSkin fallback) {
		if (ref == null) {
			return new PlayerSkin(skin.body(), fallback.cape(), fallback.elytra(), skin.model(), skin.secure());
		}
		if (dev.skinset.core.SkinPreset.NO_CAPE.equals(ref)) {
			return new PlayerSkin(skin.body(), null, null, skin.model(), skin.secure());
		}
		var t = dev.skinset.client.CapeChoices.texture(ref);
		if (t == null) {
			return new PlayerSkin(skin.body(), null, null, skin.model(), skin.secure());
		}
		var tex = new net.minecraft.core.ClientAsset.ResourceTexture(t.id(), t.id());
		// Elytra use the cape picture unless that is switched off; null keeps the vanilla elytra texture.
		return new PlayerSkin(skin.body(), tex, dev.skinset.core.Settings.get().elytraFromCape ? tex : null, skin.model(), skin.secure());
	}
}
