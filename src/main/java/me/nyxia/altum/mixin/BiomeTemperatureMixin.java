package me.nyxia.altum.mixin;

import me.nyxia.altum.worldgen.SnowLine;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/** Biomes cool with height from {@link SnowLine#start} instead of vanilla's Y 80 (snow cover, falling snow). */
@Mixin(Biome.class)
public abstract class BiomeTemperatureMixin {
    @ModifyConstant(method = "getHeightAdjustedTemperature", constant = @Constant(intValue = 80))
    private int altum$startInt(int vanilla) {
        return SnowLine.start;
    }

    @ModifyConstant(method = "getHeightAdjustedTemperature", constant = @Constant(floatValue = 80.0F))
    private float altum$startFloat(float vanilla) {
        return SnowLine.start;
    }
}
