package me.nyxia.altum.worldgen;

import me.nyxia.altum.worldgen.noise.Fbm;
import me.nyxia.altum.worldgen.noise.Hash;

/**
 * The rocks of the underground, in four layers from the top down (absolute heights, with wavy boundaries and mixed
 * transitions):
 * <ul>
 *   <li>sedimentary (above ~200): beds of stone, andesite, diorite, tuff, calcite, limestone, sandstone, mudstone,
 *   shale and thin coal seams, lying in bands like a cake, gently folded and tilted;</li>
 *   <li>metamorphic (~200 to ~100): deepslate becoming more common with depth, schist, marble, quartzite, phyllite and
 *   gneiss in thicker, wavier bands;</li>
 *   <li>crystalline basement (~100 to ~0): large bodies of dark granite, gabbro, amphibolite and migmatite;</li>
 *   <li>mantle (below ~0): peridotite with eclogite bodies, and kimberlite pipes rising from the bottom, with diamonds.</li>
 * </ul>
 * Only the default stone is replaced, and only some blocks below the surface, so grass, sand and the other surface
 * blocks stay as the surface rules make them. A pure function of the position: the same rock for every chunk path.
 */
public final class Geology {
    public enum Rock {
        STONE(0x7F7F7F), ANDESITE(0x888888), DIORITE(0xBCBCBC), TUFF(0x6C6D64), CALCITE(0xDFE0DC), LIMESTONE(0xCCC2A6),
        BEDDED_SANDSTONE(0xB8A684), MUDSTONE(0x8A6C5E), SHALE(0x4A4C54), COAL_ORE(0x2E2E2E),
        DEEPSLATE(0x505055), SCHIST(0x969692), MARBLE(0xECEAE4), QUARTZITE(0xE2D4CE), PHYLLITE(0x768274), GNEISS(0xA8A49C),
        DARK_GRANITE(0x625A58), GABBRO(0x363A36), AMPHIBOLITE(0x2C3E30), MIGMATITE(0x9C9894),
        PERIDOTITE(0x76843E), ECLOGITE(0x547052), KIMBERLITE(0x4E5E64), DIAMOND_ORE(0x5DE8E0);

        /** Colour for previews. */
        public final int color;

        Rock(int color) {
            this.color = color;
        }
    }

    /** Blocks under the surface that stay stone (the surface rules work on stone). */
    public static final int SURFACE_KEEP = 12;

    private final long seed;
    private final Fbm boundaries;
    private final Fbm folds;
    private final Fbm facies;
    private final Fbm bodies;

    public Geology(long seed) {
        this.seed = seed;
        int salt = 7000;
        boundaries = new Fbm(Hash.mix(seed, ++salt), 3, 0.5);
        folds = new Fbm(Hash.mix(seed, ++salt), 3, 0.5);
        facies = new Fbm(Hash.mix(seed, ++salt), 2, 0.5);
        bodies = new Fbm(Hash.mix(seed, ++salt), 2, 0.5);
    }

    /**
     * Broad exposures on eroded faces. Projecting each thin underground bed onto a tall cliff
     * produces hundreds of stripes, so group them by the dominant local rock and regional facies.
     * Never surface an ore or an unstable block here.
     */
    Rock outcrop(int x, int y, int z, double stand, double patch) {
        double fold = 42 * folds.sample(x, z, 460) + 10 * stand + 4 * patch;
        double level = y + fold;
        double unit = bodies.sample(x + 0.52 * level, z - 1.12 * level, 375);
        double bed = bodies.sample(x - 1.4 * level, z + 1.95 * level, 190);
        double seam = 0.73 * unit + 0.43 * bed + 0.07 * patch;
        if (seam > 0.22) {
            double lime = facies.sample(x + 8000, z - 8000, 6000);
            return seam + 0.21 * lime > 0.36 ? Rock.LIMESTONE : Rock.ANDESITE;
        }
        if (seam < -0.23) return seam < -0.385 ? Rock.SHALE : Rock.TUFF;
        return stand + 0.32 * patch > 0.28 ? Rock.ANDESITE : Rock.STONE;
    }

    /** What a column needs once: layer boundaries, fold offsets, the regional facies and the nearest kimberlite pipe. */
    public static final class ColumnData {
        double sedimentaryBase;
        double metamorphicBase;
        double basementBase;
        double sedimentaryFold;
        double metamorphicFold;
        double sandstoneWeight;
        double limestoneWeight;
        double sedimentaryTotal;
        double pipeDistance = Double.MAX_VALUE;
        double pipeTop;
        double pipeRadius;
        double pipePhase;
    }

    public ColumnData column(int x, int z) {
        return column(x, z, Integer.MIN_VALUE);
    }

    /** The top-only pass cannot reach deep folds or pipes if even the lowest jittered Y is sedimentary. */
    ColumnData column(int x, int z, int fromY) {
        var c = new ColumnData();
        c.sedimentaryBase = 200 + 16 * boundaries.sample(x, z, 900);
        c.sedimentaryFold = 7 * folds.sample(x, z, 280) + 3 * folds.sample(x + 900, z, 90) + 0.012 * (x * 0.6 + z * 0.8);
        // Only two weights vary by column. Retain the original left-to-right addition order.
        c.sandstoneWeight = Math.max(0, 12 * (1 + facies.sample(x, z, 6000)));
        c.limestoneWeight = Math.max(0, 14 * (1 + facies.sample(x + 8000, z - 8000, 6000)));
        c.sedimentaryTotal = 26 + 8 + 5 + 6 + 3 + c.limestoneWeight + c.sandstoneWeight + 11 + 10 + 3;
        if (fromY - 3.0 >= c.sedimentaryBase) return c;
        c.metamorphicBase = 100 + 14 * boundaries.sample(x + 5000, z - 3000, 800);
        c.basementBase = 2 + 9 * boundaries.sample(x - 7000, z + 4000, 700);
        c.metamorphicFold = 12 * folds.sample(x - 3000, z + 2000, 200) + 4 * folds.sample(x, z - 700, 60);
        pipe(x, z, c);
        return c;
    }

    private static final double PIPE_CELL = 112;

    private void pipe(int x, int z, ColumnData c) {
        int gx = (int) Math.floor(x / PIPE_CELL);
        int gz = (int) Math.floor(z / PIPE_CELL);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                long h = Hash.cell(seed, gx + dx, gz + dz, 7101);
                if (Hash.unit(h, 0) > 0.3) continue;
                double px = (gx + dx + 0.2 + 0.6 * Hash.unit(h, 1)) * PIPE_CELL;
                double pz = (gz + dz + 0.2 + 0.6 * Hash.unit(h, 2)) * PIPE_CELL;
                double d = Math.hypot(x - px, z - pz);
                if (d < c.pipeDistance) {
                    c.pipeDistance = d;
                    c.pipeTop = 20 + 70 * Hash.unit(h, 3);
                    c.pipeRadius = 2.5 + 2 * Hash.unit(h, 4);
                    c.pipePhase = Hash.unit(h, 5) * Math.PI * 2;
                }
            }
        }
    }

    private static double fold(double u) {
        return (u + 2.2 * Math.sin(u * 0.37)) / 4.0;
    }

    // Wider than a typical deferred slice including the folded terrain and the
    // jitter at both ends. Retain the table across chunk fills on this worker.
    // The lookup does not retain the engine and cannot leak a seed between worlds.
    private static final class BedLookup {
        final int[] keys = new int[1024];
        final double[] rolls = new double[keys.length];
    }
    private final ThreadLocal<BedLookup> bedLookup = ThreadLocal.withInitial(BedLookup::new);

    /**
     * Local to a single noise fill. A bed depends only on the integer part of
     * fold(u). Its derivative is (1 + 0.814 cos(0.37u)) / 4, strictly positive.
     * Cache the random roll only for intervals strictly inside one bed, with
     * a margin for floating-point rounding. Boundaries and coal seams use the
     * original equation at the exact position.
     */
    final class Beds {
        private int lastX = Integer.MIN_VALUE, lastY;
        private long lastHash;

        // The rock writer visits four Z values per X before advancing.
        long cell(int x, int y, int z) {
            if (x != lastX || y != lastY) {
                lastX = x;
                lastY = y;
                lastHash = Hash.mix(Hash.mix(seed, y), x);
            }
            return Hash.mix(lastHash, z);
        }

        private final BedLookup table = bedLookup.get();
        private final int[] keys = table.keys;
        private final double[] rolls = table.rolls;

        private final int[] bins = new int[1024];
        private final Rock[] uniform = new Rock[1024];
        private double minTotal, maxTotal, minLimestone, maxLimestone, minSandstone, maxSandstone;
        private int bottom = Integer.MAX_VALUE;

        // Called once for the current 16x16 fill, before the first block is written.
        void prepare(ColumnData[] columns) {
            minTotal = minLimestone = minSandstone = Double.POSITIVE_INFINITY;
            maxTotal = maxLimestone = maxSandstone = Double.NEGATIVE_INFINITY;
            double start = Double.NEGATIVE_INFINITY;
            for (ColumnData c : columns) {
                if (c == null) continue;
                minTotal = Math.min(minTotal, c.sedimentaryTotal);
                maxTotal = Math.max(maxTotal, c.sedimentaryTotal);
                minLimestone = Math.min(minLimestone, c.limestoneWeight);
                maxLimestone = Math.max(maxLimestone, c.limestoneWeight);
                minSandstone = Math.min(minSandstone, c.sandstoneWeight);
                maxSandstone = Math.max(maxSandstone, c.sandstoneWeight);
                start = Math.max(start, c.sedimentaryBase + 3.0);
            }
            bottom = (int) Math.ceil(start);
        }

        // Test a conservative interval, including the full +/-0.4 offset of a jittered block.
        private Rock sameBed(int bin) {
            double left = fold(bin * 0.125 - 0.4000001);
            double right = fold((bin + 1) * 0.125 + 0.4000001);
            long band = (long) Math.floor(left - 1e-8);
            if (right >= band + 1.0 - 1e-8) return null;
            double r = Hash.unit(Hash.mix(seed + 7201, band), 0);
            // Bound every intermediate result in exactly the same subtraction order.
            // If either extreme crosses a boundary or a coal seam, run the usual code.
            Rock low = layer(r * minTotal, maxLimestone, maxSandstone, false);
            if (low == null) return null;
            Rock high = layer(r * maxTotal, minLimestone, minSandstone, false);
            return low == high ? low : null;
        }

        Rock material(int x, int y, int z, ColumnData c) {
            if (y >= bottom) {
                int bin = (int) Math.floor((y + c.sedimentaryFold) * 8);
                int i = bin & (bins.length - 1);
                int key = bin ^ Integer.MIN_VALUE;
                if (bins[i] != key) {
                    bins[i] = key;
                    uniform[i] = sameBed(bin);
                }
                Rock rock = uniform[i];
                if (rock != null) return rock;
            }
            return rock(x, y, z, c, this);
        }

        double roll(double u) {
            int bin = (int) Math.floor(u * 8);
            int i = bin & (keys.length - 1);
            if (keys[i] != (bin ^ Integer.MIN_VALUE)) {
                double left = fold(bin * 0.125);
                double right = fold((bin + 1) * 0.125);
                long band = (long) Math.floor(left - 1e-8);
                rolls[i] = right < band + 1.0 - 1e-8 ? Hash.unit(Hash.mix(seed + 7201, band), 0) : Double.NaN;
                keys[i] = bin ^ Integer.MIN_VALUE;
            }
            double value = rolls[i];
            if (Double.isNaN(value)) return Hash.unit(Hash.mix(seed + 7201, (long) Math.floor(fold(u))), 0);
            return value;
        }
    }

    public Rock rock(int x, int y, int z, ColumnData c) {
        return rock(x, y, z, c, null);
    }

    Rock rock(int x, int y, int z, ColumnData c, Beds beds) {
        // A little per-block jitter roughens band edges and mixes the layers where they meet.
        long cell = beds == null ? Hash.cell(seed, x, z, y) : beds.cell(x, y, z);
        double jitter = Hash.unit(cell, 0) - 0.5;
        double ly = y + jitter * 6;
        if (ly >= c.sedimentaryBase) return sedimentary(x, y, z, c, jitter, beds);
        if (ly >= c.metamorphicBase) return metamorphic(x, y, z, c, jitter);
        // Kimberlite pipes rise from the mantle into the basement.
        if (inPipe(y, c)) return Hash.unit(Hash.cell(seed, x, z, y * 17 + 3), 2) < 0.025 ? Rock.DIAMOND_ORE : Rock.KIMBERLITE;
        if (ly >= c.basementBase) return basement(x, y, z, c);
        return mantle(x, y, z, c);
    }

    private Rock sedimentary(int x, int y, int z, ColumnData c, double jitter, Beds beds) {
        double u = y + c.sedimentaryFold + jitter * 0.8;
        // Beds 2 to 6 blocks thick: the band index advances unevenly with height.
        double roll = beds == null ? Hash.unit(Hash.mix(seed + 7201, (long) Math.floor(fold(u))), 0) : beds.roll(u);
        Rock layer = layer(roll * c.sedimentaryTotal, c.limestoneWeight, c.sandstoneWeight, true);
        if (layer != null) return layer;
        // A thin seam inside a bed of shale: coal in part of the band, patchy.
        double v = fold(u);
        if (v - Math.floor(v) > 0.4) return Rock.SHALE;
        return Hash.unit(Hash.cell(seed, x, z, y * 31 + 7), 1) < 0.55 ? Rock.COAL_ORE : Rock.SHALE;
    }

    // Each ordinary rock occurs in one interval. For a bounds check leave the seam
    // and the upper rounding fallback unresolved, so STONE cannot match both ends.
    private static Rock layer(double t, double limestone, double sandstone, boolean exact) {
        // Subtract in the same order as the weighted palette, without cloning an array for every stone block.
        if ((t -= 26) < 0) return Rock.STONE;
        if ((t -= 8) < 0) return Rock.ANDESITE;
        if ((t -= 5) < 0) return Rock.DIORITE;
        if ((t -= 6) < 0) return Rock.TUFF;
        if ((t -= 3) < 0) return Rock.CALCITE;
        if ((t -= limestone) < 0) return Rock.LIMESTONE;
        if ((t -= sandstone) < 0) return Rock.BEDDED_SANDSTONE;
        if ((t -= 11) < 0) return Rock.MUDSTONE;
        if ((t -= 10) < 0) return Rock.SHALE;
        return exact && t >= 3 ? Rock.STONE : null;
    }

    private Rock metamorphic(int x, int y, int z, ColumnData c, double jitter) {
        double depth = Math.max(0, Math.min(1, (c.sedimentaryBase - y) / Math.max(1, c.sedimentaryBase - c.metamorphicBase)));
        double u = y + c.metamorphicFold + jitter;
        long band = (long) Math.floor((u + 3 * Math.sin(u * 0.21)) / 7.0);
        double roll = Hash.unit(Hash.mix(seed + 7301, band), 0);
        double slate = 15 + 55 * depth;
        double phyllite = 14 * (1 - depth) + 4;
        double gneiss = 6 + 16 * depth;
        double t = roll * (slate + 18 + 9 + 10 + phyllite + gneiss);
        if ((t -= slate) < 0) return Rock.DEEPSLATE;
        if ((t -= 18) < 0) return Rock.SCHIST;
        if ((t -= 9) < 0) return Rock.MARBLE;
        if ((t -= 10) < 0) return Rock.QUARTZITE;
        if ((t -= phyllite) < 0) return Rock.PHYLLITE;
        if (t < gneiss) return Rock.GNEISS;
        return Rock.DEEPSLATE;
    }

    private Rock basement(int x, int y, int z, ColumnData c) {
        // Large rock bodies, tens of blocks across.
        double a = bodies3(x, y, z, 30, 1);
        double b = bodies3(x, y, z, 24, 2);
        double nearTop = c.metamorphicBase - y;
        // Migmatite (partly molten gneiss) in patches near the top of the basement, rarer with depth.
        if (nearTop < 40 && bodies3(x, y, z, 14, 3) > 0.55 + nearTop * 0.011) return Rock.MIGMATITE;
        if (a > 0.62) return Rock.GABBRO;
        if (b > 0.64) return Rock.AMPHIBOLITE;
        if (a < 0.24 && b < 0.4) return Rock.MIGMATITE;
        return Rock.DARK_GRANITE;
    }

    private Rock mantle(int x, int y, int z, ColumnData c) {
        if (bodies3(x, y, z, 18, 4) > 0.66) return Rock.ECLOGITE;
        return Rock.PERIDOTITE;
    }

    /** Kimberlite pipes also rise through the basement above the mantle. */
    public boolean inPipe(int y, ColumnData c) {
        if (c.pipeDistance >= 8 || y >= c.pipeTop) return false;
        double radius = c.pipeRadius + 1.2 * Math.sin(y * 0.11 + c.pipePhase);
        return c.pipeDistance <= radius;
    }

    /** Smooth 3D value noise in [0, 1] on a lattice of {@code cell} blocks. */
    private double bodies3(int x, int y, int z, int cell, int salt) {
        double fx = (double) x / cell;
        double fy = (double) y / cell;
        double fz = (double) z / cell;
        int ix = (int) Math.floor(fx);
        int iy = (int) Math.floor(fy);
        int iz = (int) Math.floor(fz);
        double tx = smooth(fx - ix);
        double ty = smooth(fy - iy);
        double tz = smooth(fz - iz);
        double c000 = lattice(ix, iy, iz, salt), c100 = lattice(ix + 1, iy, iz, salt);
        double c010 = lattice(ix, iy + 1, iz, salt), c110 = lattice(ix + 1, iy + 1, iz, salt);
        double c001 = lattice(ix, iy, iz + 1, salt), c101 = lattice(ix + 1, iy, iz + 1, salt);
        double c011 = lattice(ix, iy + 1, iz + 1, salt), c111 = lattice(ix + 1, iy + 1, iz + 1, salt);
        double x00 = c000 + (c100 - c000) * tx, x10 = c010 + (c110 - c010) * tx;
        double x01 = c001 + (c101 - c001) * tx, x11 = c011 + (c111 - c011) * tx;
        double y0 = x00 + (x10 - x00) * ty, y1 = x01 + (x11 - x01) * ty;
        return y0 + (y1 - y0) * tz;
    }

    private double lattice(int x, int y, int z, int salt) {
        return Hash.unit(Hash.cell(seed + salt * 7919L, x, z, y), 0);
    }

    private static double smooth(double t) {
        return t * t * (3 - 2 * t);
    }
}
