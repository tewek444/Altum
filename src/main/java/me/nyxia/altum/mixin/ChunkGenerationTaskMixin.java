package me.nyxia.altum.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import java.util.concurrent.CompletableFuture;
import me.nyxia.altum.worldgen.GenerationPipeline;
import net.minecraft.server.level.ChunkGenerationTask;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.server.level.GeneratingChunkMap;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.status.ChunkStep;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ChunkGenerationTask.class)
public abstract class ChunkGenerationTaskMixin {
    @Shadow @Final private GeneratingChunkMap chunkMap;
    @Shadow @Final private StaticCache2D<GenerationChunkHolder> cache;
    @Shadow @Final public ChunkStatus targetStatus;
    @Unique private ChunkStep altum$next;
    @Unique private ChunkStep altum$after;

    @Inject(method = "scheduleLayer", at = @At("HEAD"))
    private void altum$select(ChunkStatus status, boolean generating, CallbackInfo ci) {
        altum$next = generating && chunkMap instanceof GenerationPipeline.Source source && source.altum$parallelSteps()
                ? GenerationPipeline.next(targetStatus, status) : null;
        altum$after = altum$next == null ? null : GenerationPipeline.next(targetStatus, altum$next.targetStatus());
    }

    @ModifyExpressionValue(method = "scheduleChunkInLayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/GenerationChunkHolder;applyStep(Lnet/minecraft/world/level/chunk/status/ChunkStep;Lnet/minecraft/server/level/GeneratingChunkMap;Lnet/minecraft/util/StaticCache2D;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<ChunkResult<ChunkAccess>> altum$chain(CompletableFuture<ChunkResult<ChunkAccess>> parent,
            ChunkStatus status, boolean generating, GenerationChunkHolder holder) {
        if (altum$next == null) return parent;
        var pipeline = (GenerationPipeline) holder;
        var started = pipeline.altum$follow(parent, altum$next, chunkMap, cache);
        // Keep the carver on the same chain as noise and surface. Only the task
        // that owns this chain may extend it. Other tasks keep their normal waits.
        if (altum$after == null || started == parent) return started;
        return pipeline.altum$follow(started, altum$after, chunkMap, cache);
    }
}
