package me.nyxia.altum.mixin;

import java.util.List;
import me.nyxia.altum.config.AltumPerformance;
import me.nyxia.altum.worldgen.AltumDensity;
import me.nyxia.altum.worldgen.deferred.LazySlices;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.NoiseChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Surface and carver contexts still need the full aquifer and preliminary surface.
 * Their interpolation rows, however, are used only if a caller actually starts
 * interpolation. Allocate the rows just before the first fill, including when a
 * pack or another mod decides to reuse this context for a full noise pass.
 */
@Mixin(NoiseChunk.class)
public abstract class NoiseChunkMixin implements LazySlices {
    @Shadow @Final private List<NoiseChunk.NoiseInterpolator> interpolators;
    @Shadow @Final private int cellCountY;
    @Unique private boolean altum$lazy;

    @ModifyExpressionValue(method = "<init>", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/RandomState;router()Lnet/minecraft/world/level/levelgen/NoiseRouter;"))
    private NoiseRouter altum$deferSlices(NoiseRouter router, @Local(argsOnly = true) RandomState random) {
        altum$lazy = cellCountY >= 64 && random.sampler().weirdness() instanceof AltumDensity
                && AltumPerformance.fastGeneration();
        return router;
    }

    @Override public boolean altum$lazySlices() {
        return altum$lazy;
    }

    @Inject(method = "initializeForFirstCellX", at = @At("HEAD"))
    private void altum$ensureSlices(CallbackInfo ci) {
        if (!altum$lazy) return;
        for (var n : interpolators) {
            for (int i = 0; i < n.slice0.length; i++) {
                if (n.slice0[i] == null) n.slice0[i] = new double[cellCountY + 1];
                if (n.slice1[i] == null) n.slice1[i] = new double[cellCountY + 1];
            }
        }
        altum$lazy = false;
    }
}
