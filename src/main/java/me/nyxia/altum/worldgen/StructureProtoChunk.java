package me.nyxia.altum.worldgen;

import net.minecraft.core.Registry;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.ticks.ProtoChunkTicks;

/**
 * An initially empty, structure-only neighbour. The structure manager reads and writes starts
 * without ever asking for blocks. Postpone allocating the actual section palettes until a
 * consumer asks for them. Each chunk and each section retains its own mutable state.
 */
public final class StructureProtoChunk extends ProtoChunk {
    private volatile Registry<Biome> pending;

    public StructureProtoChunk(ChunkPos pos, LevelHeightAccessor level, Registry<Biome> biomes) {
        this(pos, level, biomes, new ProtoChunkTicks<>(), new ProtoChunkTicks<>());
    }

    /** Also used for a saved start with no serialized sections. Retain all scheduled ticks. */
    public StructureProtoChunk(ChunkPos pos, LevelHeightAccessor level, Registry<Biome> biomes,
                               ProtoChunkTicks<Block> blocks, ProtoChunkTicks<Fluid> fluids) {
        super(pos, UpgradeData.EMPTY, null, blocks, fluids, level, biomes, null);
        pending = biomes;
    }

    public boolean untouched() {
        return pending != null;
    }

    @Override
    public LevelChunkSection[] getSections() {
        if (pending != null) materialize();
        return super.getSections();
    }

    // ChunkAccess.getNoiseBiome can read the field directly after BIOMES is published.
    @Override
    public void setPersistedStatus(ChunkStatus status) {
        if (status.isOrAfter(ChunkStatus.BIOMES) && pending != null) materialize();
        super.setPersistedStatus(status);
    }

    private synchronized void materialize() {
        Registry<Biome> biomes = pending;
        if (biomes == null) return;
        for (int i = 0; i < sections.length; i++) {
            if (sections[i] == null) sections[i] = new LevelChunkSection(biomes);
        }
        pending = null;
    }
}
