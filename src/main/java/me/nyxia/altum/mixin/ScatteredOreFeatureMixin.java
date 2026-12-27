package me.nyxia.altum.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import me.nyxia.altum.block.RockOres;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Scattered ores (buried diamonds and the like) placed into our rocks become the rock's own ore. */
@Mixin(net.minecraft.world.level.levelgen.feature.ScatteredOreFeature.class)
public abstract class ScatteredOreFeatureMixin {
    @WrapOperation(method = "place", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/WorldGenLevel;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z"))
    private boolean altum$rockOre(WorldGenLevel level, BlockPos pos, BlockState ore, int flags, Operation<Boolean> original) {
        return original.call(level, pos, RockOres.swap(level.getBlockState(pos), ore), flags);
    }
}
