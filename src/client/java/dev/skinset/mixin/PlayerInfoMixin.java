package dev.skinset.mixin;

import com.mojang.authlib.GameProfile;
import dev.skinset.cape.CapeTextures;
import dev.skinset.cape.CapeProviders;
import dev.skinset.client.LocalAppearance;
import dev.skinset.client.RemoteLooks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.core.ClientAsset;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

// Late priority: applied after other cape mods' default-priority hooks on getSkin, so the cape chosen in SkinSet is the
// last word for the local player (a hook that cancels before ours still wins; nothing here can change that).
@Mixin(value = PlayerInfo.class, priority = 2000)
public abstract class PlayerInfoMixin {
	@Shadow
	public abstract GameProfile getProfile();

	@Inject(method = "getSkin", at = @At("RETURN"), cancellable = true)
	private void skinset$appearance(CallbackInfoReturnable<PlayerSkin> cir) {
		try {
			PlayerSkin skin = cir.getReturnValue();
			GameProfile profile = getProfile();
			Minecraft mc = Minecraft.getInstance();
			// An offline-mode server gives a signed-in player another id than the session's.
			boolean self = (mc.getUser() != null && mc.getUser().getProfileId() != null && mc.getUser().getProfileId().equals(profile.id()))
					|| (mc.player != null && mc.player.getUUID().equals(profile.id()));

			if (self) {
				// Local look: shown at once, also when Mojang is slow, limited or the account is offline.
				Identifier tex = LocalAppearance.skinTexture();
				if (tex != null) {
					ClientAsset.ResourceTexture body = new ClientAsset.ResourceTexture(tex, tex);
					PlayerModelType model = LocalAppearance.skin().slim() ? PlayerModelType.SLIM : PlayerModelType.WIDE;
					skin = new PlayerSkin(body, skin.cape(), skin.elytra(), model, skin.secure());
					cir.setReturnValue(skin);
				}
				if (LocalAppearance.overridesCape()) {
					CapeTextures.Tex cape = LocalAppearance.capeTexture();
					if (cape != null) {
						ClientAsset.ResourceTexture texture = new ClientAsset.ResourceTexture(cape.id(), cape.id());
						cir.setReturnValue(skin.with(PlayerSkin.Patch.create(
								Optional.empty(), Optional.of(texture),
								dev.skinset.core.Settings.get().elytraFromCape ? Optional.of(texture) : Optional.empty(), Optional.empty())));
						return;
					}
					// "No cape" or a cape still loading: leave the account cape alone unless the look asked for none.
					if (dev.skinset.core.SkinPreset.NO_CAPE.equals(LocalAppearance.capeRef())) {
						cir.setReturnValue(new PlayerSkin(skin.body(), null, null, skin.model(), skin.secure()));
						return;
					}
				}
			}

			// A look another player shared through a server with SkinSet: shown at once, before Mojang has it.
			RemoteLooks.Entry shared = self ? null : RemoteLooks.get(profile.id());
			if (shared != null) {
				ClientAsset.ResourceTexture body = new ClientAsset.ResourceTexture(shared.skin(), shared.skin());
				skin = new PlayerSkin(body, skin.cape(), skin.elytra(), shared.slim() ? PlayerModelType.SLIM : PlayerModelType.WIDE, skin.secure());
				if (shared.cape() != null) {
					ClientAsset.ResourceTexture texture = new ClientAsset.ResourceTexture(shared.cape().id(), shared.cape().id());
					cir.setReturnValue(skin.with(PlayerSkin.Patch.create(
							Optional.empty(), Optional.of(texture),
							dev.skinset.core.Settings.get().elytraFromCape ? Optional.of(texture) : Optional.empty(), Optional.empty())));
					return;
				}
				if (shared.hideCape()) {
					cir.setReturnValue(new PlayerSkin(skin.body(), null, null, skin.model(), skin.secure()));
					return;
				}
				cir.setReturnValue(skin);
			}

			CapeTextures.Tex cape = CapeProviders.forPlayer(profile.id(), profile.name(), skin.cape() != null);
			if (cape != null) {
				ClientAsset.ResourceTexture texture = new ClientAsset.ResourceTexture(cape.id(), cape.id());
				cir.setReturnValue(skin.with(PlayerSkin.Patch.create(
						Optional.empty(), Optional.of(texture),
								dev.skinset.core.Settings.get().elytraFromCape ? Optional.of(texture) : Optional.empty(), Optional.empty())));
			}
		} catch (RuntimeException ignored) {
			// An appearance problem must never break skin lookup.
		}
	}
}
