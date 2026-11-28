package dev.skinset.mixin;

import dev.skinset.client.LocalPlayerSkinRefresh;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
	@Inject(method = "handlePlayerInfoUpdate", at = @At("RETURN"), require = 0)
	// only entries that were added: the client keeps an existing tab-list entry, so a skin change comes as remove + add
	private void skinset$afterInfoUpdate(ClientboundPlayerInfoUpdatePacket packet, CallbackInfo ci) {
		try {
			for (ClientboundPlayerInfoUpdatePacket.Entry entry : packet.newEntries()) {
				LocalPlayerSkinRefresh.reset(entry.profileId());
			}
		} catch (Throwable ignored) {
			// cosmetic only: never break packet handling
		}
	}
}
