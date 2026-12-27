package me.nyxia.altum.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Function;
import net.minecraft.nbt.CompoundTag;
import java.util.function.BooleanSupplier;
import me.nyxia.altum.config.AltumPerformance;
import me.nyxia.altum.worldgen.RecentStarts;
import me.nyxia.altum.worldgen.AltumChunkGenerator;
import me.nyxia.altum.worldgen.ParallelGeneration;
import me.nyxia.altum.worldgen.GenerationPipeline;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.world.level.ChunkPos;
import me.nyxia.altum.worldgen.StructureProtoChunk;
import net.minecraft.core.Registry;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.blending.BlendingData;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.RandomState;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Shutdown livelock (also without Altum's speed-ups, e.g. with Voxy World Gen and many active tasks): while the
 * server stops, chunks are unloaded with unlimited time, and an unload task whose chunk still has a generation in
 * flight puts itself straight back into the queue it is being drained from. The loop never ends, and the generation
 * never finishes because it needs the server thread. Run at most the tasks that were queued when the drain began.
 */
@Mixin(ChunkMap.class)
public abstract class ChunkMapMixin implements GenerationPipeline.Source {
    @Shadow @Final private Queue<Runnable> unloadQueue;

    @Unique private int altum$unloadBudget;

    @Shadow protected abstract ChunkHolder getUpdatingChunkIfPresent(long key);
    @Shadow protected abstract ChunkGenerator generator();
    @Shadow protected abstract RandomState randomState();

    @Inject(method = "<init>", at = @At("RETURN"))
    private void altum$recentStarts(CallbackInfo ci) {
        if (generator() instanceof AltumChunkGenerator
                && ((ChunkMap) (Object) this).chunkScanner() instanceof RecentStarts.Storage storage) {
            storage.altum$cacheStarts();
        }
    }

    @Override
    public boolean altum$parallelSteps() {
        return generator() instanceof AltumChunkGenerator && ParallelGeneration.enabled() && AltumPerformance.fastGeneration();
    }

    /** An absent disk record has no tag for the data fixer to upgrade. Complete the empty
     * mapping on the storage callback, without waiting behind new terrain in the worker pool.
     * Chunk creation still runs on the main thread. */
    @WrapOperation(method = "readChunk", at = @At(value = "INVOKE",
            target = "Ljava/util/concurrent/CompletableFuture;thenApplyAsync(Ljava/util/function/Function;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<Optional<CompoundTag>> altum$emptyRecord(CompletableFuture<Optional<CompoundTag>> read,
            Function<Optional<CompoundTag>, Optional<CompoundTag>> upgrade, Executor worker,
            Operation<CompletableFuture<Optional<CompoundTag>>> original) {
        if (!altum$parallelSteps()) return original.call(read, upgrade, worker);
        return read.thenCompose(record -> record.isEmpty() ? CompletableFuture.completedFuture(upgrade.apply(record))
                : CompletableFuture.supplyAsync(() -> upgrade.apply(record), worker));
    }

    @WrapOperation(method = "createEmptyChunk", at = @At(value = "NEW", target = "net/minecraft/world/level/chunk/ProtoChunk"))
    private ProtoChunk altum$structureChunk(ChunkPos pos, UpgradeData upgrade, LevelHeightAccessor height,
            Registry<Biome> biomes, BlendingData blending, Operation<ProtoChunk> original) {
        if (upgrade == UpgradeData.EMPTY && blending == null && altum$parallelSteps()) {
            ChunkHolder holder = getUpdatingChunkIfPresent(pos.toLong());
            if (holder != null && holder.getTicketLevel() > ChunkLevel.byStatus(ChunkStatus.BIOMES)) {
                return new StructureProtoChunk(pos, height, biomes);
            }
        }
        return original.call(pos, upgrade, height, biomes, blending);
    }

    /** Precompute only requested, genuinely new terrain. createEmptyChunk runs on the main
     * thread after the storage lookup, while other dependencies are still being loaded. */
    @Inject(method = "createEmptyChunk", at = @At("RETURN"))
    private void altum$prepareColumns(ChunkPos pos, CallbackInfoReturnable<ChunkAccess> cir) {
        if (!(generator() instanceof AltumChunkGenerator) || !AltumPerformance.fastGeneration()) return;
        ChunkHolder holder = getUpdatingChunkIfPresent(pos.toLong());
        if (holder == null || holder.getTicketLevel() > ChunkLevel.byStatus(ChunkStatus.NOISE)) return;
        var engine = AltumChunkGenerator.engine(randomState());
        if (engine != null) ParallelGeneration.prepareColumns(engine, pos);
    }

    @Inject(method = "processUnloads", at = @At("HEAD"))
    private void altum$budget(BooleanSupplier hasMoreTime, CallbackInfo ci) {
        altum$unloadBudget = unloadQueue.size();
    }

    @WrapOperation(method = "processUnloads", at = @At(value = "INVOKE", target = "Ljava/util/Queue;poll()Ljava/lang/Object;"))
    private Object altum$boundedPoll(Queue<Runnable> queue, Operation<Object> original) {
        if (altum$unloadBudget-- <= 0) return null;
        return original.call(queue);
    }
}
