package me.nyxia.altum.worldgen.deferred;

import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.RandomState;

/**
 * Five-by-five noise grids on adjacent chunks share their outer rows. The terrain
 * input (before any beard, aquifer or per-block operation) is a pure sample on this
 * grid when the blender is empty. Keep a bounded window per random state. Concurrent
 * misses may repeat work but never publish a partially filled column.
 */
final class TerrainCorners implements DensityFunction.SimpleFunction {
    private static final int WIDTH = 128;
    private static final int MAX_SAMPLES = 64;
    private static final WeakHashMap<RandomState, AtomicReferenceArray<Column>> GRIDS = new WeakHashMap<>();

    private record Column(int x, int z, int first, double[] values) {}

    private final DensityFunction input;
    private AtomicReferenceArray<Column> grid;

    TerrainCorners(DensityFunction input) {
        this.input = input;
    }

    void enable(RandomState random) {
        synchronized (GRIDS) {
            grid = GRIDS.computeIfAbsent(random, ignored -> new AtomicReferenceArray<>(WIDTH * WIDTH));
        }
    }

    @Override public void fillArray(double[] values, ContextProvider context) {
        if (grid == null || values.length > MAX_SAMPLES) {
            input.fillArray(values, context);
            return;
        }
        var first = context.forIndex(0);
        int x = first.blockX(), z = first.blockZ(), y = first.blockY() >> 3;
        int slot = ((x >> 2) & (WIDTH - 1)) + WIDTH * ((z >> 2) & (WIDTH - 1));
        var stored = grid.get(slot);
        if (stored != null && stored.x == x && stored.z == z) {
            int from = Math.max(y, stored.first);
            int to = Math.min(y + values.length, stored.first + stored.values.length);
            if (from < to) {
                System.arraycopy(stored.values, from - stored.first, values, from - y, to - from);
                if (from == y && to == y + values.length) return;
                for (int i = 0; i < from - y; i++) values[i] = input.compute(context.forIndex(i));
                for (int i = to - y; i < values.length; i++) values[i] = input.compute(context.forIndex(i));
                grid.set(slot, new Column(x, z, y, values.clone()));
                return;
            }
        }
        input.fillArray(values, context);
        grid.set(slot, new Column(x, z, y, values.clone()));
    }

    @Override public double compute(FunctionContext context) { return input.compute(context); }
    @Override public double minValue() { return input.minValue(); }
    @Override public double maxValue() { return input.maxValue(); }
    @Override public KeyDispatchDataCodec<? extends DensityFunction> codec() { return input.codec(); }

    /** Exact 2D inputs, e.g. the cave entrance mask sampled at Y scale zero. */
    static final class Horizontal implements DensityFunction.SimpleFunction {
        private final DensityFunction input;
        private int x, z;
        private double value = Double.NaN;

        Horizontal(DensityFunction input) {
            this.input = input;
        }

        @Override public double compute(FunctionContext context) {
            if (x != context.blockX() || z != context.blockZ() || Double.isNaN(value)) {
                x = context.blockX();
                z = context.blockZ();
                value = input.compute(context);
            }
            return value;
        }

        @Override public double minValue() { return input.minValue(); }
        @Override public double maxValue() { return input.maxValue(); }
        @Override public KeyDispatchDataCodec<? extends DensityFunction> codec() { return input.codec(); }
    }
}
