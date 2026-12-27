package me.nyxia.altum.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import me.nyxia.altum.config.AltumPerformance;
import me.nyxia.altum.voxy.LodContext;
import me.nyxia.altum.worldgen.AltumChunkGenerator;
import me.nyxia.altum.worldgen.deferred.DeferredDepth;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.blending.Blender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Blender.of first asks storage whether a whole region might have old chunks, then
 * only consumes loaded neighbours with BlendingData. Those neighbours are already
 * required for structure references. An empty set can be proven without disk I/O.
 * Keep the original age test for missing neighbours and any blending candidate.
 */
@Mixin(Blender.class)
public abstract class BlenderMixin {
    @WrapOperation(method = "of", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/WorldGenRegion;isOldChunkAround(Lnet/minecraft/world/level/ChunkPos;I)Z"))
    private static boolean altum$hasBlending(WorldGenRegion region, ChunkPos pos, int radius,
                                                  Operation<Boolean> original) {
        if (AltumPerformance.fastGeneration() && region.getLevel().getChunkSource().getGenerator() instanceof AltumChunkGenerator
                && !LodContext.active() && !DeferredDepth.DEEP_PASS.get()
                && region.hasChunk(pos.x - radius, pos.z - radius) && region.hasChunk(pos.x + radius, pos.z + radius)) {
            var cache = ((WorldGenRegionAccessor) region).altum$dependencies();
            if (cache.contains(pos.x - radius, pos.z - radius) && cache.contains(pos.x + radius, pos.z + radius)) {
                for (int x = pos.x - radius; x <= pos.x + radius; x++) {
                    for (int z = pos.z - radius; z <= pos.z + radius; z++) {
                        var holder = cache.get(x, z);
                        var chunk = holder == null ? null : holder.getChunkIfPresentUnchecked(ChunkStatus.STRUCTURE_STARTS);
                        if (chunk == null || chunk.getBlendingData() != null || chunk.isUpgrading()) {
                            return original.call(region, pos, radius);
                        }
                    }
                }
                return false;
            }
        }
        return original.call(region, pos, radius);
    }
}
