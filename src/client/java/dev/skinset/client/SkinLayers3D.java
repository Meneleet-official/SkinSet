package dev.skinset.client;

import dev.skinset.core.Settings;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerModelType;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * Compatibility with 3D Skin Layers: when that mod is installed, the mannequin and the skin cards show the outer
 * layers (hat, jacket, sleeves, pants) as 3D boxes, like the game does for real players.
 *
 * <p>The mod only builds those boxes for real players in the world, so our previews (which have no player entity) get
 * them from here: the meshes are made from the previewed skin with the mod's own API ({@link SkinLayers3DImpl}) and
 * handed to the model parts, which the mod then draws instead of the flat layer. This class never touches the mod's
 * classes itself, so SkinSet still runs when it is missing.
 */
public final class SkinLayers3D {
	/** Marks the render state of the big mannequin, so the model hook knows which draws are ours. */
	public static final int MANNEQUIN_ID = -0x5EE7;

	private static final boolean PRESENT = FabricLoader.getInstance().isModLoaded("skinlayers3d");
	private static boolean broken;
	/** Shared player models that carry our meshes right now, so a real player drawn next never inherits them. */
	private static final Set<Object> TAINTED = Collections.newSetFromMap(new IdentityHashMap<>());

	private SkinLayers3D() {
	}

	/** The mod is there but does not answer as expected: say why once, then show plain previews. */
	private static void fail(Throwable t) {
		if (!broken) {
			com.mojang.logging.LogUtils.getLogger().warn("SkinSet: 3D Skin Layers could not be used, previews stay flat", t);
		}
		broken = true;
	}

	/** Is the mod installed (the settings row is only shown then)? */
	public static boolean present() {
		return PRESENT && !broken;
	}

	/** Installed and switched on in the settings. */
	public static boolean enabled() {
		return present() && Settings.get().layers3d;
	}

	/** Hook of {@code PlayerModel.setupAnim}, after the pose: gives the mannequin its 3D layers, or takes ours off a model. */
	public static void afterPose(PlayerModel model, AvatarRenderState state) {
		if (!PRESENT) {
			return;
		}
		// The cape and the ears are models of their own that extend the player model and are drawn with their own
		// pictures: layers from the skin put on them would show up painted with the cape's picture.
		if (model instanceof net.minecraft.client.model.player.PlayerCapeModel || model instanceof net.minecraft.client.model.player.PlayerEarsModel) {
			return;
		}
		try {
			if (state.id != MANNEQUIN_ID || !enabled()) {
				if (TAINTED.remove(model)) {
					SkinLayers3DImpl.clear(model.hat, model.jacket, model.leftSleeve, model.rightSleeve, model.leftPants, model.rightPants);
				}
				return;
			}
			Identifier texture = state.skin.body().texturePath();
			if (SkinLayers3DImpl.inject(model.hat, model.jacket, model.leftSleeve, model.rightSleeve, model.leftPants, model.rightPants,
					texture, state.skin.model() == PlayerModelType.SLIM)) {
				TAINTED.add(model);
			} else if (TAINTED.remove(model)) {
				SkinLayers3DImpl.clear(model.hat, model.jacket, model.leftSleeve, model.rightSleeve, model.leftPants, model.rightPants);
			}
		} catch (Throwable t) {
			fail(t); // a different version of the mod than we were built against: plain previews
		}
	}

	/** Does this skin get 3D layers (a 64x64 picture that can be read)? */
	public static boolean hasLayers(Identifier texture, boolean slim) {
		if (!enabled()) {
			return false;
		}
		try {
			return SkinLayers3DImpl.has(texture, slim);
		} catch (Throwable t) {
			fail(t);
			return false;
		}
	}

	/** A layer part: the game puts them either at the root or inside the part of the body they cover. */
	private static ModelPart part(ModelPart root, String name) {
		if (root.hasChild(name)) {
			return root.getChild(name);
		}
		for (String body : new String[] { "head", "body", "left_arm", "right_arm", "left_leg", "right_leg" }) {
			if (root.hasChild(body) && root.getChild(body).hasChild(name)) {
				return root.getChild(body).getChild(name);
			}
		}
		throw new java.util.NoSuchElementException("Can't find part " + name);
	}

	/** Gives a card's own model (root with head, jacket, sleeves and pants) the 3D layers of a skin. */
	public static void injectCard(ModelPart root, Identifier texture, boolean slim) {
		try {
			SkinLayers3DImpl.inject(part(root, "hat"), part(root, "jacket"), part(root, "left_sleeve"), part(root, "right_sleeve"),
					part(root, "left_pants"), part(root, "right_pants"), texture, slim);
		} catch (Throwable t) {
			fail(t);
		}
	}
}
