package me.nyxia.altum.worldgen.deferred;

import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;

/**
 * Structure pieces probe short vertical runs, often just the foundation. Materialise
 * the containing slab on first access, preserving all depths, ores and aquifer rules.
 * Each query has its own mutable buffer, just like NoiseColumn.
 */
public final class StructureColumn extends NoiseColumn {
    private static final int SLAB = 64;
    private final int x, z, minY, height;
    private final RandomState random;
    private final NoiseGeneratorSettings settings;
    private final BlockState[] states;

    public StructureColumn(int x, int z, RandomState random, NoiseGeneratorSettings settings, int length) {
        this(x, z, random, settings, new BlockState[length]);
    }

    private StructureColumn(int x, int z, RandomState random, NoiseGeneratorSettings settings, BlockState[] states) {
        super(settings.noiseSettings().minY(), states);
        this.x = x;
        this.z = z;
        this.random = random;
        this.settings = settings;
        this.minY = settings.noiseSettings().minY();
        this.height = settings.noiseSettings().height();
        this.states = states;
        if (states.length > height) java.util.Arrays.fill(states, height, states.length, Blocks.AIR.defaultBlockState());
    }

    private void ensure(int y) {
        int index = y - minY;
        if (index < 0 || index >= height || states[index] != null) return;
        int offset = index & -SLAB;
        DeepNoise.sampleColumn(random, settings, x, z, minY + offset, minY + Math.min(height, offset + SLAB), null, states);
    }

    @Override public BlockState getBlock(int y) {
        ensure(y);
        return super.getBlock(y);
    }

    @Override public void setBlock(int y, BlockState state) {
        ensure(y);
        super.setBlock(y, state);
    }
}
