package me.nyxia.altum.worldgen;

import net.minecraft.util.ZeroBitStorage;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;

/** A missing section decodes as air and plains in ChunkAccess.replaceMissingSections. */
public final class ProtoSections {
    private static final LevelChunkSection[] EMPTY = new LevelChunkSection[0];

    private ProtoSections() {}

    public static LevelChunkSection[] forStorage(LevelChunkSection[] sections) {
        for (LevelChunkSection section : sections) {
            // hasOnlyAir() alone would also accept cave air and modded states. Require the exact
            // vanilla defaults in both palettes, including any early edits by other worldgen mods.
            if (!(section.getStates().data.storage() instanceof ZeroBitStorage)
                    || section.getStates().get(0, 0, 0) != Blocks.AIR.defaultBlockState()
                    || !(section.getBiomes() instanceof PalettedContainer<?> biomes)
                    || !(biomes.data.storage() instanceof ZeroBitStorage)
                    || !section.getBiomes().get(0, 0, 0).is(Biomes.PLAINS)) return sections;
        }
        return EMPTY;
    }
}
