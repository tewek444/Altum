package me.nyxia.altum.worldgen.deferred;

import net.minecraft.util.BitStorage;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.util.ZeroBitStorage;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;

/**
 * One writer per originally empty section of the rock pass. Each position is written once
 * while the noise task owns the section. Avoid fetching the (known air) previous block and
 * looking up the palette id again for adjacent blocks of the same stratum.
 */
final class NoiseWriter {
    private final LevelChunkSection section;
    private final PalettedContainer<BlockState> states;
    private BlockState previous;
    private BitStorage storage;
    private long[] nibbles;
    private int id;
    // At most 4096 additions: the three 16-bit counters cannot carry into each other.
    private long counts, increment;

    private NoiseWriter(LevelChunkSection section) {
        this.section = section;
        this.states = section.getStates();
    }

    static NoiseWriter[] create(LevelChunkSection[] sections, int first, int end) {
        var writers = new NoiseWriter[sections.length];
        for (int i = first; i < end; i++) {
            var section = sections[i];
            var data = section.getStates().data;
            if (!section.hasOnlyAir() || !(data.storage() instanceof ZeroBitStorage)
                    || data.palette().valueFor(0) != Blocks.AIR.defaultBlockState()) return null;
            writers[i] = new NoiseWriter(section);
        }
        return writers;
    }

    void put(int index, BlockState state) {
        if (state != previous) select(state);
        // id 0 is the original air. In a four-bit section an entire row is a single long.
        if (nibbles != null) nibbles[index >> 4] |= (long) id << ((index & 15) * 4);
        else storage.set(index, id);
        counts += increment;
    }

    void finish() {
        section.nonEmptyBlockCount += (short) counts;
        section.tickingBlockCount += (short) (counts >>> 16);
        section.tickingFluidCount += (short) (counts >>> 32);
    }

    private void select(BlockState state) {
        previous = state;
        id = states.data.palette().idFor(state);
        // idFor may have replaced the backing storage.
        storage = states.data.storage();
        nibbles = storage instanceof SimpleBitStorage && storage.getBits() == 4 ? storage.getRaw() : null;
        increment = state.isEmpty() ? 0L : state.isRandomlyTicking() ? 0x10001L : 1L;
        if (!state.getFluidState().isEmpty()) increment |= 1L << 32;
    }
}
