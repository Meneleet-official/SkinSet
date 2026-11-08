package dev.skinset.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import traben.entity_model_features.models.animation.state.EMFState;

/**
 * Entity Model Features reads the fluid around the entity from its world without a null check. The menu preview's
 * stand-in entity has no world on the title screen, and one exception there makes EMF switch the player's resource-pack
 * animations off for good. No world means no fluid.
 */
@Pseudo
@Mixin(targets = "traben.entity_model_features.models.animation.math.EMFMath", remap = false)
public abstract class EmfFluidDepthMixin {
	@Inject(method = { "getFluidDepth", "getFluidDepthUp", "getFluidDepthDown" }, at = @At("HEAD"), cancellable = true, require = 0)
	private static void skinset$noWorld(CallbackInfoReturnable<Float> cir) {
		var state = EMFState.state();
		if (state != null && state.world() == null) {
			cir.setReturnValue(0f);
		}
	}
}
