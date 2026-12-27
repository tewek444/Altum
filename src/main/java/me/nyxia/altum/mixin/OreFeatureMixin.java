package me.nyxia.altum.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import me.nyxia.altum.block.RockOres;
import me.nyxia.altum.config.AltumPerformance;
import me.nyxia.altum.voxy.LodContext;
import me.nyxia.altum.worldgen.AltumChunkGenerator;
import me.nyxia.altum.worldgen.deferred.DeferredDepth;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.RandomSource;
import net.minecraft.util.ZeroBitStorage;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.feature.configurations.OreConfiguration;
import net.minecraft.world.level.levelgen.structure.templatesystem.BlockMatchTest;
import net.minecraft.world.level.levelgen.structure.templatesystem.BlockStateMatchTest;
import net.minecraft.world.level.levelgen.structure.templatesystem.TagMatchTest;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.feature.OreFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Ore blobs placed into our rocks become the rock's own ore (gneiss iron ore instead of plain iron ore). */
@Mixin(OreFeature.class)
public abstract class OreFeatureMixin {
    /**
     * At this point place() has already rolled the endpoints and checked the ocean floor.
     * Each of the remaining spheres consumes exactly one double before block testing.
     * For a box of single-valued sections with no matching rock, no other RNG call or
     * write is possible. Still advance that stream so later deposits stay in place.
     */
    @Inject(method = "doPlace", at = @At("HEAD"), cancellable = true)
    private void altum$emptyVein(WorldGenLevel level, RandomSource random, OreConfiguration config,
                                     double x0, double x1, double z0, double z1, double y0, double y1,
                                     int x, int y, int z, int width, int height, CallbackInfoReturnable<Boolean> cir) {
        if (!(level instanceof WorldGenRegion region) || !AltumPerformance.fastGeneration()
                || !(region.getLevel().getChunkSource().getGenerator() instanceof AltumChunkGenerator)
                || LodContext.active() || DeferredDepth.DEEP_PASS.get()) return;
        for (var target : config.targetStates) {
            var type = target.target.getClass();
            if (type != TagMatchTest.class && type != BlockMatchTest.class && type != BlockStateMatchTest.class) return;
        }
        // The radius is at most size / 16 + 0.5. Include both end sections.
        double r = config.size / 16.0 + 0.5;
        if (Math.max(x0, x1) + r > x + width || Math.max(z0, z1) + r > z + width
                || Math.max(y0, y1) + r > y + height) return;
        BlockState checked = null;
        for (int cx = x >> 4; cx <= (x + width) >> 4; cx++) {
            for (int cz = z >> 4; cz <= (z + width) >> 4; cz++) {
                if (!region.hasChunk(cx, cz)) return;
                var chunk = region.getChunk(cx, cz);
                int start = Math.max(0, chunk.getSectionIndex(y));
                int end = Math.min(chunk.getSectionsCount() - 1, chunk.getSectionIndex(y + height));
                for (int i = start; i <= end; i++) {
                    var data = chunk.getSection(i).getStates().data;
                    if (!(data.storage() instanceof ZeroBitStorage)) return;
                    var state = data.palette().valueFor(0);
                    if (state == checked) continue;
                    for (var target : config.targetStates) if (target.target.test(state, random)) return;
                    checked = state;
                }
            }
        }
        for (int i = 0; i < config.size; i++) random.nextDouble();
        cir.setReturnValue(false);
    }

    @WrapOperation(method = "doPlace", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/chunk/LevelChunkSection;setBlockState(IIILnet/minecraft/world/level/block/state/BlockState;Z)Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState altum$rockOre(LevelChunkSection section, int x, int y, int z, BlockState ore, boolean lock,
                                         Operation<BlockState> original) {
        return original.call(section, x, y, z, RockOres.swap(section.getBlockState(x, y, z), ore), lock);
    }
}
