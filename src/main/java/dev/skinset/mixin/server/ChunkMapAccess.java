package dev.skinset.mixin.server;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The entities a level tracks for its players, by entity id. The values are {@link TrackedEntityAccess}. */
@Mixin(ChunkMap.class)
public interface ChunkMapAccess {
	@Accessor("entityMap")
	Int2ObjectMap<?> skinset$entityMap();
}
