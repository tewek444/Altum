package me.nyxia.altum.worldgen.deferred;

import me.nyxia.altum.config.AltumPerformance;
import me.nyxia.altum.worldgen.AltumDensity;
import me.nyxia.altum.worldgen.TerrainEngine;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.DensityFunctions.TwoArgumentSimpleFunction;
import net.minecraft.world.level.levelgen.NoiseChunk;

import static net.minecraft.world.level.levelgen.DensityFunctions.TwoArgumentSimpleFunction.Type.*;

/**
 * An evaluation plan for the last, per-block part of TerrainRouter. Installed only inside one
 * range noise chunk. The interpolators, noises, aquifer and structure inputs are still vanilla's.
 * For any other router, including a replacement supplied by a pack, leave the generic graph alone.
 */
final class CellBlend implements DensityFunction.SimpleFunction {
    private final DensityFunction original, surface, noodles, rocks, structures;
    private final TerrainEngine engine;
    private final TerrainEngine.Column[] columns = new TerrainEngine.Column[16];
    private int startX = Integer.MIN_VALUE, startZ;
    private boolean pillars, tunnels;
    private double highest;
    private int single = -1;

    /** A structure probe reads only one X/Z from every noise cell. */
    void singleColumn(int x, int z) {
        single = ((x & 3) << 2) | (z & 3);
    }

    void shareCorners(net.minecraft.world.level.levelgen.RandomState random) {
        if (fast != null && fast.terrain().wrapped() instanceof TerrainCorners corners) corners.enable(random);
    }

    private DryAquifer aquifer;
    private int sea;
    private boolean empty;

    void enableSkip(DryAquifer aquifer, int sea) {
        this.aquifer = aquifer;
        this.sea = sea;
        aquifer.altum$enableDryBounds();
    }

    boolean empty() {
        return empty;
    }
    private final FastCell fast;
    private int beardBottom = Integer.MAX_VALUE;
    private int beardTop = Integer.MIN_VALUE;

    private CellBlend(DensityFunction original, DensityFunction surface, DensityFunction noodles,
                      DensityFunction rocks, DensityFunction structures, TerrainEngine engine) {
        this.original = original;
        this.surface = surface;
        this.noodles = noodles;
        this.rocks = rocks;
        this.structures = structures;
        this.engine = engine;
        this.fast = FastCell.recognize(surface, noodles);
        // All vanilla adjustments have support within twelve blocks of a piece or junction.
        if (structures instanceof net.minecraft.world.level.levelgen.Beardifier beard) {
            var pieces = beard.pieceIterator;
            pieces.back(Integer.MAX_VALUE);
            while (pieces.hasNext()) {
                var piece = pieces.next();
                int ground = piece.box().minY() + piece.groundLevelDelta();
                beardBottom = Math.min(beardBottom, Math.min(ground, piece.box().minY()) - 12);
                beardTop = Math.max(beardTop, Math.max(ground, piece.box().maxY()) + 12);
            }
            pieces.back(Integer.MAX_VALUE);
            var junctions = beard.junctionIterator;
            junctions.back(Integer.MAX_VALUE);
            while (junctions.hasNext()) {
                int y = junctions.next().getSourceGroundY();
                beardBottom = Math.min(beardBottom, y - 12);
                beardTop = Math.max(beardTop, y + 12);
            }
            junctions.back(Integer.MAX_VALUE);
        } else if (structures != DensityFunctions.BeardifierMarker.INSTANCE) {
            beardBottom = Integer.MIN_VALUE;
            beardTop = Integer.MAX_VALUE;
        }
    }

    static DensityFunction plan(DensityFunction input) {
        // Recognize add(max(min(min(surface, noodles), tunnels), interpolated rocks), structure beard).
        if (!(input instanceof TwoArgumentSimpleFunction add) || add.type() != ADD
                || !(add.argument2() instanceof DensityFunctions.BeardifierOrMarker)
                || !(add.argument1() instanceof TwoArgumentSimpleFunction max) || max.type() != MAX
                || !(max.argument2() instanceof NoiseChunk.NoiseInterpolator rocks)
                || !(rocks.wrapped() instanceof AltumDensity rock) || rock.output() != AltumDensity.Output.ROCKS
                || !(max.argument1() instanceof TwoArgumentSimpleFunction min) || min.type() != MIN
                || !(min.argument2() instanceof AltumDensity tunnel) || tunnel.output() != AltumDensity.Output.TUNNEL
                || !(min.argument1() instanceof TwoArgumentSimpleFunction base) || base.type() != MIN
                || !(base.argument2() instanceof DensityFunctions.RangeChoice cut)
                || !(cut.input() instanceof AltumDensity depth) || depth.output() != AltumDensity.Output.DEPTH
                || cut.minInclusive() > depth.minValue() || cut.maxExclusive() != 10.0 / 128
                || cut.whenInRange().minValue() != 64 || cut.whenInRange().maxValue() != 64
                || depth.engine() == null || depth.engine() != rock.engine() || depth.engine() != tunnel.engine()
                || !AltumPerformance.fastGeneration()) return input;
        return new CellBlend(input, base.argument1(), cut.whenOutOfRange(), rocks, add.argument2(), depth.engine());
    }

    private void select(int x, int z) {
        if (x == startX && z == startZ) return;
        startX = x;
        startZ = z;
        if (single >= 0) {
            columns[single] = engine.column(x + (single >> 2), z + (single & 3));
        } else {
            highest = Double.NEGATIVE_INFINITY;
            tunnels = false;
            for (int i = 0; i < columns.length; i++) {
                var col = columns[i] = engine.column(x + (i >> 2), z + (i & 3));
                highest = Math.max(highest, col.height);
                tunnels |= col.tunnelKind > 0 || col.river || col.lavaCeiling > col.lavaFloor;
            }
        }
        // With no pillar at any horizontal interpolation corner, both Y slices are exactly -1.
        pillars = engine.column(x, z).pillars > 0.02 || engine.column(x + 4, z).pillars > 0.02
                || engine.column(x, z + 4).pillars > 0.02 || engine.column(x + 4, z + 4).pillars > 0.02;
    }

    @Override public void fillArray(double[] values, ContextProvider context) {
        if (values.length != 128 || !(context instanceof NoiseChunk)) {
            original.fillArray(values, context);
            return;
        }
        var first = context.forIndex(0);
        int ceiling = first.blockY();
        select(first.blockX(), first.blockZ());
        boolean beard = ceiling >= beardBottom && ceiling - 7 <= beardTop;
        // Interpolation cannot turn eight negative corners positive. Noodles and tunnels
        // can only remove stone. Pillars, changes near structures and aquifers are separate.
        empty = aquifer != null && !beard && !pillars && ceiling - 7 >= sea
                && fast != null && FastCell.negative(fast.terrain())
                && aquifer.altum$dryCell(startX, ceiling - 7, startZ);
        if (empty) return;
        boolean noodlesPossible = (single >= 0 || highest - (ceiling - 7) >= 10)
                && (fast == null || !FastCell.negative(fast.toggle()) || fast.toggle().minValue() < -999999);
        // Only the direct rock writer requests this shortcut. Above the vein range
        // a positive density is always the default rock. Pillars can only add to it.
        if (aquifer != null && !beard && !tunnels && fast != null && fast.solid(noodlesPossible)) {
            java.util.Arrays.fill(values, 1.0);
            return;
        }
        if (fast == null) surface.fillArray(values, context);
        else if (single < 0) FastCell.interpolate(fast.terrain(), values);
        // A cell is eight layers of 4x4 positions, traversed in descending Y, then X, then Z.
        int stride = single < 0 ? 1 : 16;
        for (int i = single < 0 ? 0 : single; i < 128; i += stride) {
            int y = ceiling - (i >> 4);
            var col = columns[i & 15];
            double v = single < 0 || fast == null ? values[i] : FastCell.value(fast.terrain(), i);
            if (fast != null) {
                double d = Math.clamp(v * 0.64, -1.0, 1.0);
                v = d / 2.0 - d * d * d / 24.0;
                if (noodlesPossible && col.height - y >= 10) v = fast.carve(i, v);
            } else if (col.height - y >= 10) {
                v = Math.min(v, noodles.compute(context.forIndex(i)));
            }
            if (tunnels || single >= 0) v = Math.min(v, AltumDensity.tunnel(engine, col, y));
            v = Math.max(v, pillars ? rocks.compute(context.forIndex(i)) : -1);
            if (beard) v += structures.compute(context.forIndex(i));
            values[i] = v;
        }
    }

    @Override public double compute(FunctionContext context) { return original.compute(context); }
    @Override public double minValue() { return original.minValue(); }
    @Override public double maxValue() { return original.maxValue(); }
    @Override public KeyDispatchDataCodec<? extends DensityFunction> codec() { return original.codec(); }
}
