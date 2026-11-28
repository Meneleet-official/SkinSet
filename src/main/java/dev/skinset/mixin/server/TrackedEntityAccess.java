package dev.skinset.mixin.server;

import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** One tracked entity of a level: who sees it. The class is package-private, hence the target by name. */
@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
public interface TrackedEntityAccess {
	/** Takes the entity away from this viewer. */
	@Invoker("removePlayer")
	void skinset$removePlayer(ServerPlayer viewer);

	/** Shows the entity to this viewer again if they are in range. */
	@Invoker("updatePlayer")
	void skinset$updatePlayer(ServerPlayer viewer);
}
