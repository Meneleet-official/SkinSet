package dev.skinset.mixin;

import dev.skinset.client.SkinLayers3D;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Runs after the pose is set (and after 3D Skin Layers' own hook, hence the late priority): gives the mannequin in
 * our screens the 3D layers of the skin it shows, and takes ours off again before any real player is drawn.
 */
@Mixin(value = PlayerModel.class, priority = 2000)
public abstract class PlayerModelLayersMixin {
	@Inject(method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;)V", at = @At("TAIL"), require = 0) // the 3D layers of our own previews are not worth a crash if the method moves
	private void skinset$layers3d(AvatarRenderState state, CallbackInfo ci) {
		SkinLayers3D.afterPose((PlayerModel) (Object) this, state);
	}
}
