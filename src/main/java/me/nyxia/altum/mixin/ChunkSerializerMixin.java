package me.nyxia.altum.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import java.util.Set;
import net.minecraft.core.Registry;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.blending.BlendingData;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.ticks.ProtoChunkTicks;
import me.nyxia.altum.config.AltumPerformance;
import me.nyxia.altum.worldgen.AltumChunkGenerator;
import me.nyxia.altum.worldgen.ProtoSections;
import me.nyxia.altum.worldgen.StructureProtoChunk;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.storage.ChunkSerializer;
import net.minecraft.world.level.levelgen.Heightmap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ChunkSerializer.class)
public abstract class ChunkSerializerMixin {
    /**
     * A structure start usually carries no section data yet. Write the vanilla representation of
     * missing sections. The loop in ChunkSerializer still saves light arrays at their original Y.
     */
    @WrapOperation(method = "write", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/chunk/ChunkAccess;getSections()[Lnet/minecraft/world/level/chunk/LevelChunkSection;"))
    private static LevelChunkSection[] altum$sparseStarts(ChunkAccess chunk, Operation<LevelChunkSection[]> original,
                                                               ServerLevel level, ChunkAccess saved) {
        if (chunk.getPersistedStatus().isBefore(ChunkStatus.BIOMES)
                && chunk.getBlendingData() == null && !chunk.isUpgrading()
                && level.getChunkSource().getGenerator() instanceof AltumChunkGenerator
                && AltumPerformance.fastGeneration()) {
            if (chunk instanceof StructureProtoChunk start && start.untouched()) return new LevelChunkSection[0];
            return ProtoSections.forStorage(original.call(chunk));
        }
        return original.call(chunk);
    }

    /** A disk neighbour may be just a structure start from an earlier visit. The serializer
     * still reads all metadata, ticks and structure pieces and posts its ordinary load event. */
    @WrapOperation(method = "read", at = @At(value = "NEW", target = "net/minecraft/world/level/chunk/ProtoChunk"))
    private static ProtoChunk altum$loadStart(ChunkPos pos, UpgradeData upgrade, LevelChunkSection[] sections,
            ProtoChunkTicks<Block> blocks, ProtoChunkTicks<Fluid> fluids, LevelHeightAccessor height,
            Registry<Biome> biomes, BlendingData blending, Operation<ProtoChunk> original,
            @Local(argsOnly = true) CompoundTag tag) {
        if (upgrade == UpgradeData.EMPTY && blending == null && !tag.contains("below_zero_retrogen")
                && height instanceof ServerLevel level && level.getChunkSource().getGenerator() instanceof AltumChunkGenerator
                && AltumPerformance.fastGeneration() && tag.getList("sections", 10).isEmpty()
                && ChunkStatus.byName(tag.getString("Status")) == ChunkStatus.STRUCTURE_STARTS) {
            for (var section : sections) if (section != null) {
                return original.call(pos, upgrade, sections, blocks, fluids, height, biomes, blending);
            }
            return new StructureProtoChunk(pos, height, biomes, blocks, fluids);
        }
        return original.call(pos, upgrade, sections, blocks, fluids, height, biomes, blending);
    }

    /** Vanilla walks 256 columns even if all requested height maps came from disk. */
    @WrapOperation(method = "read", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/levelgen/Heightmap;primeHeightmaps(Lnet/minecraft/world/level/chunk/ChunkAccess;Ljava/util/Set;)V"))
    private static void altum$missingMaps(ChunkAccess chunk, Set<Heightmap.Types> missing, Operation<Void> original) {
        if (missing.isEmpty()) return;
        if (chunk instanceof StructureProtoChunk start && start.untouched()) {
            // An empty column's first available block is minBuildHeight (the stored zero).
            for (var type : missing) chunk.getOrCreateHeightmapUnprimed(type);
        } else {
            original.call(chunk, missing);
        }
    }
}
