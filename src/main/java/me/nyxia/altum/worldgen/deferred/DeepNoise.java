package me.nyxia.altum.worldgen.deferred;

import me.nyxia.altum.config.AltumPerformance;
import me.nyxia.altum.worldgen.AltumChunkGenerator;
import me.nyxia.altum.worldgen.TerrainEngine;
import me.nyxia.altum.worldgen.GeologyFill;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;

/**
 * Vanilla's noise fill ({@code NoiseBasedChunkGenerator#doFill}) for a vertical slice of a chunk only. Every density
 * function is a function of the block position, and cell corners are aligned to the cell grid, so filling
 * {@code [a, b)} and {@code [b, c)} separately gives exactly the blocks of one fill of {@code [a, c)}.
 */
public final class DeepNoise {
    private DeepNoise() {}

    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    /** The fluid picker of {@code NoiseBasedChunkGenerator#createFluidPicker}. */
    public static Aquifer.FluidPicker fluids(NoiseGeneratorSettings settings) {
        var lava = new Aquifer.FluidStatus(-54, Blocks.LAVA.defaultBlockState());
        int sea = settings.seaLevel();
        var water = new Aquifer.FluidStatus(sea, settings.defaultFluid());
        return (x, y, z) -> y < Math.min(-54, sea) ? lava : water;
    }

    /** Biomes of the sections in {@code [fromY, toY)} only (section-aligned), like {@code ChunkAccess#fillBiomesFromNoise}. */
    public static void fillBiomes(ChunkAccess chunk, net.minecraft.world.level.biome.BiomeResolver resolver,
                                  net.minecraft.world.level.biome.Climate.Sampler sampler, int fromY, int toY) {
        int qx = net.minecraft.core.QuartPos.fromBlock(chunk.getPos().getMinBlockX());
        int qz = net.minecraft.core.QuartPos.fromBlock(chunk.getPos().getMinBlockZ());
        for (int sy = Math.max(chunk.getMinSection(), fromY >> 4); sy < Math.min(chunk.getMaxSection(), toY >> 4); sy++) {
            chunk.getSection(chunk.getSectionIndexFromSectionY(sy)).fillBiomesFromNoise(resolver, sampler, qx,
                    net.minecraft.core.QuartPos.fromSection(sy), qz);
        }
    }

    /** A noise chunk covering only {@code [fromY, toY)}; both must be multiples of the cell height. */
    public static NoiseChunk noiseChunk(ChunkAccess chunk, RandomState random, NoiseGeneratorSettings settings,
                                        DensityFunctions.BeardifierOrMarker beardifier, Aquifer.FluidPicker fluids,
                                        Blender blender, int fromY, int toY) {
        var base = settings.noiseSettings();
        var range = NoiseSettings.create(fromY, toY - fromY, base.noiseSizeHorizontal(), base.noiseSizeVertical());
        return new RangeNoiseChunk(16 / range.getCellWidth(), random, chunk.getPos().getMinBlockX(), chunk.getPos().getMinBlockZ(),
                range, beardifier, settings, fluids, blender);
    }

    /**
     * Aquifers decide water levels from the preliminary surface, which vanilla searches for only inside the noise
     * chunk's own range. A partial range would never find the real surface, so search the whole world range here.
     */
    private static final class RangeNoiseChunk extends NoiseChunk {
        private final it.unimi.dsi.fastutil.longs.Long2IntMap surface = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
        private final net.minecraft.world.level.levelgen.DensityFunction initial;
        private final TerrainEngine engine;
        private final double[] density;
        private final int minY;
        private final int height;
        private final int cellHeight;

        @Override protected DensityFunction wrap(DensityFunction function) {
            var wrapped = super.wrap(function);
            if (cellWidth() != 4 || cellHeight() != 8) return wrapped;
            if (wrapped instanceof DensityFunctions.BlendDensity) return new TerrainCorners(wrapped);
            // The cave selector first evaluates terrain + relief for the whole column,
            // then its two branches ask again for the same values. Share the slice.
            if (wrapped instanceof DensityFunctions.TwoArgumentSimpleFunction sum
                    && sum.type() == DensityFunctions.TwoArgumentSimpleFunction.Type.ADD
                    && sum.argument1() instanceof me.nyxia.altum.worldgen.AltumDensity base
                    && base.output() == me.nyxia.altum.worldgen.AltumDensity.Output.TERRAIN
                    && AltumPerformance.fastGeneration()) {
                return super.wrap(DensityFunctions.cacheOnce(wrapped));
            }
            if (wrapped instanceof DensityFunctions.Noise noise) {
                if (noise.yScale() == 0) return new TerrainCorners.Horizontal(noise);
                if (AltumPerformance.fastGeneration()) return DensityNoise.plan(noise);
            }
            return CellBlend.plan(wrapped);
        }

        RangeNoiseChunk(int cells, RandomState random, int x, int z, NoiseSettings range,
                        DensityFunctions.BeardifierOrMarker beardifier, NoiseGeneratorSettings settings,
                        Aquifer.FluidPicker fluids, Blender blender) {
            super(cells, random, x, z, range, beardifier, settings, fluids, blender);
            this.engine = AltumPerformance.fastGeneration() ? AltumChunkGenerator.engine(random) : null;
            // Last (and normally only) cell cache is finalDensity + beardifier, in descending Y, X, Z order.
            this.density = engine != null && usesCellBlend(this) ? cellCaches.getFirst().values : null;
            if (density != null && blender == Blender.empty()) {
                ((CellBlend) cellCaches.getFirst().wrapped()).shareCorners(random);
            }
            this.initial = random.router().initialDensityWithoutJaggedness();
            this.minY = settings.noiseSettings().minY();
            this.height = settings.noiseSettings().height();
            this.cellHeight = settings.noiseSettings().getCellHeight();
        }

        @Override
        public int preliminarySurfaceLevel(int x, int z) {
            int qx = net.minecraft.core.QuartPos.toBlock(net.minecraft.core.QuartPos.fromBlock(x));
            int qz = net.minecraft.core.QuartPos.toBlock(net.minecraft.core.QuartPos.fromBlock(z));
            long key = net.minecraft.server.level.ColumnPos.asLong(qx, qz);
            if (surface.containsKey(key)) return surface.get(key);
            int found = Integer.MAX_VALUE;
            int start = minY + height;
            // SURFACE_TERRAIN can only lower the terrain height (ocean floor/tunnel).
            // Both fade constants are below the aquifer threshold. Keep the actual noise
            // comparison for the boundary and for the fades near the world limits.
            if (engine != null) {
                int surfaceCell = (int) Math.ceil(engine.column(qx, qz).height / cellHeight);
                start = Math.min(start, surfaceCell * cellHeight);
            }
            for (int y = start; y >= minY; y -= cellHeight) {
                if (initial.compute(new net.minecraft.world.level.levelgen.DensityFunction.SinglePointContext(qx, y, qz)) > 0.390625) {
                    found = y;
                    break;
                }
            }
            surface.put(key, found);
            return found;
        }
    }

    /** Only consume a cell cache directly if it belongs to our recognized terminal blend. */
    public static boolean usesCellBlend(NoiseChunk chunk) {
        return chunk.cellCaches.size() == 1 && chunk.cellCaches.getFirst().wrapped() instanceof CellBlend;
    }

    /**
     * Probe just the surface band for structure placement. As in a normal column query, interpolate
     * only the four corners around the requested block. The aquifer still sees the full preliminary
     * surface via RangeNoiseChunk. A failed search is a cache miss, never an estimate of the height.
     */
    public static int probeHeight(RandomState random, NoiseGeneratorSettings settings, int x, int z,
                                  Heightmap.Types type, int from, int to) {
        return sampleColumn(random, settings, x, z, from, to, type.isOpaque(), null);
    }

    /** The same column sampler supports both a stopping predicate and a material query. */
    static int sampleColumn(RandomState random, NoiseGeneratorSettings settings, int x, int z, int from, int to,
                            @javax.annotation.Nullable java.util.function.Predicate<BlockState> opaque,
                            @javax.annotation.Nullable BlockState[] states) {
        var base = settings.noiseSettings();
        int w = base.getCellWidth();
        int h = base.getCellHeight();
        var range = NoiseSettings.create(from, to - from, base.noiseSizeHorizontal(), base.noiseSizeVertical());
        int sx = Math.floorDiv(x, w) * w;
        int sz = Math.floorDiv(z, w) * w;
        var noise = new RangeNoiseChunk(1, random, sx, sz, range, DensityFunctions.BeardifierMarker.INSTANCE,
                settings, fluids(settings), Blender.empty());
        double dx = (double) (x - sx) / w;
        double dz = (double) (z - sz) / w;
        if (noise.density != null) ((CellBlend) noise.cellCaches.getFirst().wrapped()).singleColumn(x, z);
        noise.initializeForFirstCellX();
        noise.advanceCellX(0);
        try {
            for (int cy = (to - from) / h - 1; cy >= 0; cy--) {
                noise.selectCellYZ(cy, 0);
                for (int dy = h - 1; dy >= 0; dy--) {
                    int y = from + cy * h + dy;
                    noise.updateForY(y, (double) dy / h);
                    noise.updateForX(x, dx);
                    noise.updateForZ(z, dz);
                    var state = noise.getInterpolatedState();
                    if (state == null) state = settings.defaultBlock();
                    if (states != null) states[y - base.minY()] = state;
                    if (opaque != null && opaque.test(state)) return y + 1;
                }
            }
            return Integer.MIN_VALUE;
        } finally {
            noise.stopInterpolation();
        }
    }

    /**
     * Fills {@code [fromY, toY)} of {@code chunk} like vanilla does (blocks, worldgen heightmaps, fluid post-processing),
     * using a noise chunk made by {@link #noiseChunk} for the same range.
     */
    public static void fill(ChunkAccess chunk, NoiseChunk noise, NoiseGeneratorSettings settings, int fromY, int toY) {
        fill(chunk, noise, settings, fromY, toY, null);
    }

    /** The normal and Voxy passes start from empty sections. In an unmodified Altum noise
     * range, rock layers replace only solid stone and leave both heightmap predicates unchanged. */
    public static void fillWithRocks(ChunkAccess chunk, NoiseChunk noise, NoiseGeneratorSettings settings,
                                     int fromY, int toY, TerrainEngine engine) {
        // Full-depth passes also bake lava channels after stone placement. Keep that
        // ordering whenever the interval can touch the lava layer.
        if (engine == null || fromY <= engine.lavaLevel() + 60 || !AltumPerformance.fastGeneration()
                || settings.defaultBlock() != Blocks.STONE.defaultBlockState()) {
            fill(chunk, noise, settings, fromY, toY);
            if (engine != null) GeologyFill.apply(engine, chunk, fromY, toY);
            return;
        }
        fill(chunk, noise, settings, fromY, toY, new GeologyFill.Layer(engine, chunk, fromY));
    }

    private static void fill(ChunkAccess chunk, NoiseChunk noise, NoiseGeneratorSettings settings,
                             int fromY, int toY, @javax.annotation.Nullable GeologyFill.Layer rocks) {
        var base = settings.noiseSettings();
        int cellWidth = base.getCellWidth();
        int cellHeight = base.getCellHeight();
        int minCellY = Mth.floorDiv(fromY, cellHeight);
        int cellCountY = (toY - fromY) / cellHeight;
        Heightmap oceanFloor = chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.OCEAN_FLOOR_WG);
        Heightmap surface = chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.WORLD_SURFACE_WG);
        int baseX = chunk.getPos().getMinBlockX();
        int baseZ = chunk.getPos().getMinBlockZ();
        Aquifer aquifer = noise.aquifer();
        BlockState fallback = settings.defaultBlock();
        double[] density = noise instanceof RangeNoiseChunk range ? range.density : null;
        var pos = new BlockPos.MutableBlockPos();
        int cells = 16 / cellWidth;
        var writers = rocks != null && density != null && fromY > 50
                ? NoiseWriter.create(chunk.getSections(), chunk.getSectionIndex(fromY), chunk.getSectionIndex(toY - 1) + 1)
                : null;
        CellBlend plan = writers == null ? null : (CellBlend) noise.cellCaches.getFirst().wrapped();
        if (plan != null && aquifer instanceof DryAquifer dry) plan.enableSkip(dry, settings.seaLevel());
        noise.initializeForFirstCellX();
        for (int cx = 0; cx < cells; cx++) {
            noise.advanceCellX(cx);
            for (int cz = 0; cz < cells; cz++) {
                int surfaceMask = 0, floorMask = 0;
                int sectionIndex = chunk.getSectionsCount() - 1;
                LevelChunkSection section = chunk.getSection(sectionIndex);
                for (int cy = cellCountY - 1; cy >= 0; cy--) {
                    noise.selectCellYZ(cy, cz);
                    if (plan != null && plan.empty()) continue;
                    // The cell cache already contains the exact interpolated density including
                    // structure beards. Above the highest copper vein the aquifer is the only
                    // other material rule. Its barrier noise is sampled directly, not interpolated.
                    boolean direct = density != null && (minCellY + cy) * cellHeight > 50;
                    int entry = 0;
                    for (int dy = cellHeight - 1; dy >= 0; dy--) {
                        int y = (minCellY + cy) * cellHeight + dy;
                        int index = chunk.getSectionIndex(y);
                        if (index != sectionIndex) {
                            sectionIndex = index;
                            section = chunk.getSection(index);
                        }
                        if (!direct) noise.updateForY(y, (double) dy / cellHeight);
                        for (int dx = 0; dx < cellWidth; dx++) {
                            int x = baseX + cx * cellWidth + dx;
                            if (!direct) noise.updateForX(x, (double) dx / cellWidth);
                            for (int dz = 0; dz < cellWidth; dz++) {
                                int z = baseZ + cz * cellWidth + dz;
                                BlockState state;
                                if (direct) {
                                    double value = density[entry];
                                    state = value > 0 ? null : aquifer.computeSubstance(noise.forIndex(entry), value);
                                    entry++;
                                } else {
                                    noise.updateForZ(z, (double) dz / cellWidth);
                                    state = noise.getInterpolatedState();
                                }
                                if (state == null) state = fallback;
                                if (state == AIR) continue;
                                BlockState material = rocks != null && state == fallback ? rocks.stone(x, y, z) : state;
                                if (writers != null) {
                                    writers[index].put(((y & 15) << 8) | ((z & 15) << 4) | (x & 15), material);
                                    // Columns are visited from the sky down. Once a predicate succeeds
                                    // the rest of that column cannot change this heightmap.
                                    int bit = 1 << (dx * 4 + dz);
                                    if ((surfaceMask & bit) == 0 && !material.isAir()) {
                                        surface.update(x & 15, y, z & 15, material);
                                        surfaceMask |= bit;
                                    }
                                    if ((floorMask & bit) == 0 && material.blocksMotion()) {
                                        oceanFloor.update(x & 15, y, z & 15, material);
                                        floorMask |= bit;
                                    }
                                } else {
                                    section.setBlockState(x & 15, y & 15, z & 15, material, false);
                                    oceanFloor.update(x & 15, y, z & 15, material);
                                    surface.update(x & 15, y, z & 15, material);
                                }
                                if (state != fallback && aquifer.shouldScheduleFluidUpdate() && !state.getFluidState().isEmpty()) {
                                    chunk.markPosForPostprocessing(pos.set(x, y, z));
                                }
                            }
                        }
                    }
                }
            }
            noise.swapSlices();
        }
        noise.stopInterpolation();
        if (writers != null) {
            for (var writer : writers) if (writer != null) writer.finish();
        }
    }
}
