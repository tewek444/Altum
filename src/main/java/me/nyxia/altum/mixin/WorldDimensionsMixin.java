package me.nyxia.altum.mixin;

import me.nyxia.altum.worldgen.AltumChunkGenerator;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.WorldDimensions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Minecraft flags every non-vanilla Overworld as "experimental" and asks for confirmation on each world creation and
 * load. Altum is a supported world type, so its Overworld counts as stable.
 */
@Mixin(WorldDimensions.class)
public abstract class WorldDimensionsMixin {
    @Inject(method = "isStableOverworld", at = @At("HEAD"), cancellable = true)
    private static void altum$stable(LevelStem stem, CallbackInfoReturnable<Boolean> cir) {
        if (stem.generator() instanceof AltumChunkGenerator) cir.setReturnValue(true);
    }
}
