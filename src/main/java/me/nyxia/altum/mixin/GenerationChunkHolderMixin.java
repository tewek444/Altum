package me.nyxia.altum.mixin;

import java.util.concurrent.CompletableFuture;
import me.nyxia.altum.worldgen.GenerationPipeline;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.server.level.GeneratingChunkMap;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStep;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(GenerationChunkHolder.class)
public abstract class GenerationChunkHolderMixin implements GenerationPipeline {
    @Shadow abstract CompletableFuture<ChunkResult<ChunkAccess>> applyStep(ChunkStep step, GeneratingChunkMap map,
                                                                          StaticCache2D<GenerationChunkHolder> cache);

    // Only the worldgen mailbox sets bits here. Overlapping generation tasks still use
    // vanilla's atomic status acquisition and the same futures for completed work.
    @Unique private int altum$requested;

    @Override
    public CompletableFuture<ChunkResult<ChunkAccess>> altum$follow(CompletableFuture<ChunkResult<ChunkAccess>> parent,
            ChunkStep next, GeneratingChunkMap map, StaticCache2D<GenerationChunkHolder> cache) {
        int mask = 1 << next.targetStatus().getIndex();
        if ((altum$requested & mask) != 0) return parent;
        altum$requested |= mask;
        // The requesting task retains its normal generation claim until this future completes.
        // Leave failed loads, upgrades and already-generated chunks to the ordinary loading path.
        return parent.thenCompose(result -> {
            ChunkAccess chunk = result.orElse(null);
            var required = next.targetStatus().getParent();
            if (chunk == null || chunk.isUpgrading() || chunk.getPersistedStatus() != required
                    || ((GenerationChunkHolder) (Object) this).getChunkIfPresentUnchecked(required) == null) {
                return parent;
            }
            return applyStep(next, map, cache);
        });
    }
}
