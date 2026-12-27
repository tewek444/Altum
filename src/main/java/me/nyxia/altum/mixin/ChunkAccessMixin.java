package me.nyxia.altum.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import me.nyxia.altum.worldgen.StructureProtoChunk;
import me.nyxia.altum.worldgen.deferred.DeferredDepth;
import net.minecraft.core.Registry;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Deferred depth: features of the deep pass mark level chunks for post-processing; collect the marks instead. */
@Mixin(ChunkAccess.class)
public abstract class ChunkAccessMixin {
    /** Only the opt-in subclass owns a lazy section array. Any populated section array uses the vanilla path. */
    @WrapOperation(method = "<init>", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/chunk/ChunkAccess;replaceMissingSections(Lnet/minecraft/core/Registry;[Lnet/minecraft/world/level/chunk/LevelChunkSection;)V"))
    private void altum$sectionDefaults(Registry<Biome> biomes, LevelChunkSection[] sections, Operation<Void> original) {
        if (!((Object) this instanceof StructureProtoChunk)) original.call(biomes, sections);
    }

    @Inject(method = "markPosForPostprocessing", at = @At("HEAD"), cancellable = true)
    private void altum$deepPostProcessing(BlockPos pos, CallbackInfo ci) {
        if (!DeferredDepth.DEEP_PASS.get()) return;
        DeferredDepth.DEEP_POST_PROCESS.add(pos.immutable());
        ci.cancel();
    }
}
