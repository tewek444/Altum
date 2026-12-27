package me.nyxia.altum.mixin;

import me.nyxia.altum.config.AltumPerformance;
import me.nyxia.altum.worldgen.RecentStarts;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.RegionFileStorage;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(RegionFileStorage.class)
public abstract class RegionFileStorageMixin implements RecentStarts.Storage {
    @Unique private RecentStarts altum$recent;

    @Override public void altum$cacheStarts() {
        altum$recent = new RecentStarts();
    }

    @Inject(method = "write", at = @At("HEAD"))
    private void altum$forget(ChunkPos pos, @Nullable CompoundTag tag, CallbackInfo ci) {
        // Also invalidate on deletes, replacement with a full chunk and failed writes.
        if (altum$recent != null) altum$recent.take(pos);
    }

    @Inject(method = "write", at = @At("RETURN"))
    private void altum$written(ChunkPos pos, @Nullable CompoundTag tag, CallbackInfo ci) {
        if (altum$recent != null && AltumPerformance.fastGeneration()) altum$recent.saved(pos, tag);
    }

    @Inject(method = "read", at = @At("HEAD"), cancellable = true)
    private void altum$recentStart(ChunkPos pos, CallbackInfoReturnable<CompoundTag> cir) {
        if (altum$recent == null) return;
        var tag = altum$recent.take(pos);
        if (tag != null && AltumPerformance.fastGeneration()) cir.setReturnValue(tag);
    }

    @Inject(method = {"flush", "close"}, at = @At("HEAD"))
    private void altum$clear(CallbackInfo ci) {
        if (altum$recent != null) altum$recent.clear();
    }
}
