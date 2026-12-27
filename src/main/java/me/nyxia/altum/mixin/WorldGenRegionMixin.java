package me.nyxia.altum.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import me.nyxia.altum.config.AltumPerformance;
import me.nyxia.altum.voxy.LodContext;
import me.nyxia.altum.worldgen.FeatureBiomeManager;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.ProtoChunk;
import me.nyxia.altum.worldgen.AltumChunkGenerator;
import me.nyxia.altum.worldgen.LegacyIndex;
import org.spongepowered.asm.mixin.Unique;
import net.minecraft.world.level.chunk.status.ChunkStep;
import me.nyxia.altum.worldgen.deferred.DeferredDepth;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import net.minecraft.world.level.levelgen.Heightmap;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Features of new chunks never write into chunks that existed before the current Altum settings.
 * Deferred depth: writes are split between the normal and the deep pass ({@link DeferredDepth#canWrite}), and during
 * the deep pass the region works directly on the live level chunks.
 */
@Mixin(WorldGenRegion.class)
public abstract class WorldGenRegionMixin {
    @Shadow
    @Final
    private ChunkAccess center;

    @Shadow
    @Final
    private ServerLevel level;

    @Shadow
    public abstract boolean hasChunk(int chunkX, int chunkZ);

    @Inject(method = "ensureCanWrite", at = @At("HEAD"), cancellable = true)
    private void altum$protectLegacy(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        int x = SectionPos.blockToSectionCoord(pos.getX());
        int z = SectionPos.blockToSectionCoord(pos.getZ());
        if (x == center.getPos().x && z == center.getPos().z) return;
        LegacyIndex index = LegacyIndex.current(level);
        if (index != null && index.isLegacy(x, z)) cir.setReturnValue(false);
    }

    @Shadow @Final private ChunkStep generatingStep;
    @Unique private ChunkAccess[] altum$neighbours;

    @WrapOperation(method = "<init>", at = @At(value = "NEW", target = "net/minecraft/world/level/biome/BiomeManager"))
    private BiomeManager altum$featureBiomes(BiomeManager.NoiseBiomeSource source, long seed,
                                                  Operation<BiomeManager> original) {
        ChunkStatus status = generatingStep.targetStatus();
        if ((status == ChunkStatus.SURFACE || status == ChunkStatus.FEATURES) && center instanceof ProtoChunk
                && generatingStep.directDependencies().size() > 1
                && generatingStep.directDependencies().get(1).isOrAfter(ChunkStatus.BIOMES)
                && level.getChunkSource().getGenerator() instanceof AltumChunkGenerator
                && AltumPerformance.fastGeneration() && !LodContext.active() && !DeferredDepth.DEEP_PASS.get()
                && source instanceof WorldGenRegion region) {
            return new FeatureBiomeManager(source, seed, center, (x, z) -> region.getChunk(x, z, ChunkStatus.BIOMES, false));
        }
        return original.call(source, seed);
    }

    /**
     * A generation region belongs to a single step. Vanilla resolves the same dependency status
     * for a given radius throughout that step. Keep the nine successful reads used by features
     * and surface biomes. Never reuse them in live/deep passes or for a stricter status.
     */
    @WrapMethod(method = "getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;")
    private ChunkAccess altum$regionChunk(int x, int z, ChunkStatus status, boolean require, Operation<ChunkAccess> original) {
        if (status == ChunkStatus.EMPTY || status == ChunkStatus.BIOMES) {
            ChunkAccess hit = altum$known(x, z);
            if (hit != null) return hit;
        }
        return altum$resolve(x, z, status, require, original);
    }

    @Unique
    private ChunkAccess altum$resolve(int x, int z, ChunkStatus status, boolean require, Operation<ChunkAccess> original) {
        // The neighbourhood is allocated only for a normal generation step with
        // a proto chunk. Live deep passes and Voxy each create their own region.
        if (altum$neighbours == null && LodContext.active()) {
            return LodContext.chunk(x, z, status);
        }
        if (altum$neighbours == null && DeferredDepth.DEEP_PASS.get()) {
            ChunkAccess live = level.getChunkSource().getChunkNow(x, z);
            if (live == null) live = level.getChunk(x, z, status, require);
            if (live != null) return live;
            return original.call(x, z, status, require);
        }
        int dx = x - center.getPos().x + 1;
        int dz = z - center.getPos().z + 1;
        if ((status == ChunkStatus.EMPTY || status == ChunkStatus.BIOMES) && dx >= 0 && dx < 3 && dz >= 0 && dz < 3) {
            var entries = altum$neighbours;
            if (entries == null && center instanceof ProtoChunk
                    && generatingStep.directDependencies().size() > 1
                    && generatingStep.directDependencies().get(1).isOrAfter(ChunkStatus.BIOMES)
                    && level.getChunkSource().getGenerator() instanceof AltumChunkGenerator
                    && AltumPerformance.fastGeneration()) {
                altum$neighbours = entries = new ChunkAccess[9];
            }
            if (entries != null) {
                return entries[dx + dz * 3] = original.call(x, z, status, require);
            }
        }
        return original.call(x, z, status, require);
    }

    /** The common two-argument request from feature block and fluid reads.
     * Only serve successful lookups already made by the checked method above. */
    @WrapMethod(method = "getChunk(II)Lnet/minecraft/world/level/chunk/ChunkAccess;")
    private ChunkAccess altum$fastRead(int x, int z, Operation<ChunkAccess> original) {
        ChunkAccess hit = altum$known(x, z);
        return hit != null ? hit : original.call(x, z);
    }

    @Unique
    private ChunkAccess altum$known(int x, int z) {
        var entries = altum$neighbours;
        if (entries == null) return null;
        int dx = x - center.getPos().x + 1;
        int dz = z - center.getPos().z + 1;
        return dx >= 0 && dx < 3 && dz >= 0 && dz < 3 ? entries[dx + dz * 3] : null;
    }

    @Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
            at = @At("HEAD"), cancellable = true)
    private void altum$deferredDepth(BlockPos pos, BlockState state, int flags, int recursionLeft,
                                         CallbackInfoReturnable<Boolean> cir) {
        int x = SectionPos.blockToSectionCoord(pos.getX());
        int z = SectionPos.blockToSectionCoord(pos.getZ());
        if (!hasChunk(x, z)) return;
        ChunkAccess target = ((WorldGenRegion) (Object) this).getChunk(x, z);
        if (!DeferredDepth.canWrite(target, pos.getY())) cir.setReturnValue(false);
    }

    @Inject(method = "addFreshEntity", at = @At("HEAD"), cancellable = true)
    private void altum$deferredEntities(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (LodContext.active()) {
            cir.setReturnValue(false);
            return;
        }
        int x = SectionPos.blockToSectionCoord(entity.getBlockX());
        int z = SectionPos.blockToSectionCoord(entity.getBlockZ());
        if (!hasChunk(x, z)) return;
        ChunkAccess target = ((WorldGenRegion) (Object) this).getChunk(x, z);
        if (!DeferredDepth.canWrite(target, entity.getBlockY())) {
            cir.setReturnValue(false);
        } else if (DeferredDepth.DEEP_PASS.get()) {
            // Level chunks keep no entity list of their own: add it to the level like a spawn.
            cir.setReturnValue(level.addFreshEntity(entity));
        }
    }

    /** Level chunks keep only the final heightmaps; features of the deep pass ask for the world generation ones. */
    @ModifyVariable(method = "getHeight(Lnet/minecraft/world/level/levelgen/Heightmap$Types;II)I", at = @At("HEAD"), argsOnly = true)
    private Heightmap.Types altum$finalHeightmaps(Heightmap.Types type) {
        // Only ordinary proto-chunk generation creates this neighbourhood.
        if (altum$neighbours != null || !DeferredDepth.DEEP_PASS.get()) return type;
        return switch (type) {
            case WORLD_SURFACE_WG -> Heightmap.Types.WORLD_SURFACE;
            case OCEAN_FLOOR_WG -> Heightmap.Types.OCEAN_FLOOR;
            default -> type;
        };
    }

    /** Level chunks do not take post-processing marks; the deep pass runs them itself afterwards. */
    @Inject(method = "markPosForPostprocessing", at = @At("HEAD"), cancellable = true)
    private void altum$deepPostProcessing(BlockPos pos, CallbackInfo ci) {
        if (!DeferredDepth.DEEP_PASS.get()) return;
        DeferredDepth.DEEP_POST_PROCESS.add(pos.immutable());
        ci.cancel();
    }
}
