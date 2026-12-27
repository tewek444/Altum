package me.nyxia.altum.mixin;

import it.unimi.dsi.fastutil.longs.Long2ByteMap;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import me.nyxia.altum.config.AltumPerformance;
import me.nyxia.altum.worldgen.AltumChunkGenerator;
import me.nyxia.altum.worldgen.LightUpdates;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.lighting.LayerLightSectionStorage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LayerLightSectionStorage.class)
public abstract class LightSectionStorageMixin {
    @Shadow @Final protected LightChunkGetter chunkSource;
    @Shadow @Final protected Long2ByteMap sectionStates;
    @Shadow @Final protected LongSet sectionsAffectedByLightUpdates;
    @Shadow protected abstract void putSectionState(long pos, byte state);
    @Shadow private void initializeSection(long pos) { throw new AssertionError(); }

    @Unique private LightUpdates altum$marks;

    /**
     * A tall, newly lit column adds many adjacent sections. Each addition increments 26
     * neighbour counters. The low five bits hold a count in [0,26], bit 5 means data.
     * addTo combines the lookup and update without changing the order of initializations.
     * All removals, propagation, light values and the actual notifications stay vanilla.
     */
    @Inject(method = "updateSectionStatus", at = @At("HEAD"), cancellable = true)
    private void altum$addSection(long pos, boolean empty, CallbackInfo ci) {
        if (empty || !(chunkSource instanceof ServerChunkCache source)
                || !(source.getGenerator() instanceof AltumChunkGenerator)
                || sectionStates.getClass() != Long2ByteOpenHashMap.class || !AltumPerformance.fastGeneration()) return;
        if (altum$marks == null) altum$marks = new LightUpdates();
        Long2ByteOpenHashMap states = (Long2ByteOpenHashMap) sectionStates;
        byte current = states.get(pos);
        if ((current & 32) == 0) {
            putSectionState(pos, (byte) (current | 32));
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) continue;
                        long neighbour = SectionPos.offset(pos, dx, dy, dz);
                        byte old = states.addTo(neighbour, (byte) 1);
                        if ((old & 31) >= 26) {
                            states.put(neighbour, old);
                            throw new IllegalArgumentException("Invalid section neighbour count");
                        }
                        if (old == 0) initializeSection(neighbour);
                    }
                }
            }
        }
        ci.cancel();
    }

    @Inject(method = "markSectionAndNeighborsAsAffected", at = @At("HEAD"), cancellable = true)
    private void altum$mark(long pos, CallbackInfo ci) {
        if (altum$marks == null) return;
        altum$marks.mark(pos, sectionsAffectedByLightUpdates);
        ci.cancel();
    }

    @Inject(method = "swapSectionMap", at = @At("HEAD"))
    private void altum$clearMarks(CallbackInfo ci) {
        if (altum$marks != null) {
            if (AltumPerformance.fastGeneration()) altum$marks.clear();
            else altum$marks = null;
        }
    }
}
