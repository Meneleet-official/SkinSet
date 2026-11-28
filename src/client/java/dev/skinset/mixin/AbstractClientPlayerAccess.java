package dev.skinset.mixin;

import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.AbstractClientPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The player caches its PlayerInfo on first use and never drops it; this lets a refresh clear that cache. */
@Mixin(AbstractClientPlayer.class)
public interface AbstractClientPlayerAccess {
	@Accessor("playerInfo")
	void skinset$setPlayerInfo(PlayerInfo info);
}
