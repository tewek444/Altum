package me.nyxia.altum.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import me.nyxia.altum.worldgen.SurfaceBand;
import net.minecraft.core.Registry;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.WorldGenerationContext;
import me.nyxia.altum.worldgen.SurfaceFilter;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.SurfaceRules;
import net.minecraft.world.level.levelgen.SurfaceSystem;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Eroded badlands hoodoos and frozen-ocean icebergs are hard-coded to vanilla biome keys; include the Altum copies. */
@Mixin(SurfaceSystem.class)
public abstract class SurfaceSystemMixin {
    @Shadow @Final private BlockState defaultBlock;

    @WrapMethod(method = "buildSurface")
    private void altum$localRules(RandomState random, BiomeManager biomes, Registry<Biome> registry,
                                      boolean legacy, WorldGenerationContext world, ChunkAccess chunk, NoiseChunk noise,
                                      SurfaceRules.RuleSource rules, Operation<Void> original) {
        var selection = SurfaceFilter.select(rules, biomes, chunk, world);
        if (selection != null && selection.surfaceOnly()) {
            SurfaceBand.apply((SurfaceSystem) (Object) this, random, selection.biomes(), registry, world, chunk,
                    noise, selection.rules(), defaultBlock);
        } else {
            original.call(random, biomes, registry, legacy, world, chunk, noise, selection == null ? rules : selection.rules());
        }
    }

    @WrapOperation(method = "buildSurface", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/core/Holder;is(Lnet/minecraft/resources/ResourceKey;)Z"))
    private boolean altum$counterpart(Holder<?> holder, ResourceKey<?> key, Operation<Boolean> original) {
        if (original.call(holder, key)) return true;
        if (!key.registry().equals(Registries.BIOME.location()) || !key.location().getNamespace().equals("minecraft")) return false;
        @SuppressWarnings("unchecked") var biome = (Holder<net.minecraft.world.level.biome.Biome>) holder;
        return biome.is(ResourceKey.create(Registries.BIOME, ResourceLocation.fromNamespaceAndPath("altum", key.location().getPath())));
    }
}
