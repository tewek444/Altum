package me.nyxia.altum.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import me.nyxia.altum.worldgen.deferred.LazySlices;
import net.minecraft.world.level.levelgen.NoiseChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(NoiseChunk.NoiseInterpolator.class)
public abstract class NoiseInterpolatorMixin {
    @WrapOperation(method = "<init>", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/NoiseChunk$NoiseInterpolator;allocateSlice(II)[[D"))
    private double[][] altum$slice(NoiseChunk.NoiseInterpolator instance, int height, int width,
                                        Operation<double[][]> original, @Local(argsOnly = true) NoiseChunk owner) {
        if (((LazySlices) owner).altum$lazySlices()) return new double[width + 1][];
        return original.call(instance, height, width);
    }
}
