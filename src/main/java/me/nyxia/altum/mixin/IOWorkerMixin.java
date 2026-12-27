package me.nyxia.altum.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.datafixers.util.Either;
import java.io.IOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import me.nyxia.altum.config.AltumPerformance;
import me.nyxia.altum.worldgen.RecentStarts;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.StreamTagVisitor;
import net.minecraft.nbt.visitors.CollectFields;
import net.minecraft.nbt.visitors.FieldSelector;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.IOWorker;
import net.minecraft.world.level.chunk.storage.RegionFileStorage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/**
 * Before blending, vanilla submits and waits for 1024 individual reads even in a
 * brand-new region. Take a snapshot of occupied slots on the same I/O mailbox
 * that owns the region file and pending writes. Only these slots can have data.
 * Retain the original cache, NBT reader, age predicate and pending-write semantics.
 */
@Mixin(IOWorker.class)
public abstract class IOWorkerMixin implements RecentStarts.Storage {
    @Shadow @Final private RegionFileStorage storage;
    @Shadow @Final private Map<ChunkPos, ?> pendingWrites;
    @Shadow protected abstract <T> CompletableFuture<T> submitTask(Supplier<Either<T, Exception>> task);
    @Shadow protected abstract boolean isOldChunk(CompoundTag data);
    @Shadow public abstract CompletableFuture<Void> scanChunk(ChunkPos pos, StreamTagVisitor visitor);

    @Override public void altum$cacheStarts() {
        ((RecentStarts.Storage) (Object) storage).altum$cacheStarts();
    }

    @WrapMethod(method = "createOldDataForRegion")
    private CompletableFuture<BitSet> altum$oldData(int rx, int rz, Operation<CompletableFuture<BitSet>> original) {
        if (!AltumPerformance.fastGeneration()) return original.call(rx, rz);
        return this.<List<ChunkPos>>submitTask(() -> {
            try {
                var file = ((RegionFileStorageAccessor) (Object) storage).altum$regionFile(ChunkPos.minFromRegion(rx, rz));
                var present = new ArrayList<ChunkPos>();
                for (int z = rz << 5; z < (rz << 5) + 32; z++) {
                    for (int x = rx << 5; x < (rx << 5) + 32; x++) {
                        var pos = new ChunkPos(x, z);
                        if (file.hasChunk(pos) || pendingWrites.containsKey(pos)) present.add(pos);
                    }
                }
                return Either.left(present);
            } catch (IOException e) {
                return Either.right(e);
            }
        }).thenCompose(this::altum$scanPresent).exceptionallyCompose(error -> original.call(rx, rz));
    }

    @Unique
    private CompletableFuture<BitSet> altum$scanPresent(List<ChunkPos> positions) {
        var result = CompletableFuture.completedFuture(new BitSet());
        // One outstanding scan, as in vanilla. Never block the I/O mailbox on itself.
        for (var pos : positions) {
            result = result.thenCompose(old -> {
                var fields = new CollectFields(new FieldSelector(IntTag.TYPE, "DataVersion"),
                        new FieldSelector(CompoundTag.TYPE, "blending_data"));
                return scanChunk(pos, fields).handle((unused, failure) -> {
                    // scanChunk logs failed reads. Like the original, do not mark a failed slot.
                    if (failure == null && fields.getResult() instanceof CompoundTag tag && isOldChunk(tag)) {
                        old.set(pos.getRegionLocalZ() * 32 + pos.getRegionLocalX());
                    }
                    return old;
                });
            });
        }
        return result;
    }
}
