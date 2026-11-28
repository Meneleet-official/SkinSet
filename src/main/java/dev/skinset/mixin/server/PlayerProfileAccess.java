package dev.skinset.mixin.server;

import com.mojang.authlib.GameProfile;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Lets {@code ServerRefresh} put a new profile (with the new textures) on a player: the profile is an immutable record. */
@Mixin(Player.class)
public interface PlayerProfileAccess {
	@Mutable
	@Accessor("gameProfile")
	void skinset$setGameProfile(GameProfile profile);
}
