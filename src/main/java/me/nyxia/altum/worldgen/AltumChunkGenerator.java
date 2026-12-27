package me.nyxia.altum.worldgen;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import me.nyxia.altum.worldgen.deferred.DeepNoise;
import me.nyxia.altum.worldgen.deferred.StructureColumn;
import me.nyxia.altum.worldgen.deferred.DeferState;
import me.nyxia.altum.worldgen.deferred.DeferredDepth;

/**
 * The vanilla noise generator plus the parts Minecraft's density functions cannot express:
 * water in lakes above sea level, and smoothing towards chunks made by an earlier generator.
 */
public class AltumChunkGenerator extends NoiseBasedChunkGenerator {
    public static final MapCodec<AltumChunkGenerator> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
            BiomeSource.CODEC.fieldOf("biome_source").forGetter(g -> g.biomeSource),
            NoiseGeneratorSettings.CODEC.fieldOf("settings").forGetter(NoiseBasedChunkGenerator::generatorSettings)
    ).apply(i, AltumChunkGenerator::new));

    private static final Map<RandomState, TerrainEngine> ENGINES = new WeakHashMap<>();

    public AltumChunkGenerator(BiomeSource biomeSource, Holder<NoiseGeneratorSettings> settings) {
        super(biomeSource, settings);
    }

    @Override
    protected MapCodec<? extends ChunkGenerator> codec() {
        return CODEC;
    }

    @Nullable
    public static TerrainEngine engine(RandomState state) {
        synchronized (ENGINES) {
            return ENGINES.computeIfAbsent(state, s -> AltumDensity.find(s.router().continents()));
        }
    }

    @Override
    public CompletableFuture<ChunkAccess> createBiomes(RandomState random, Blender blender,
                                                       StructureManager structures, ChunkAccess chunk) {
        if (blender != Blender.empty() || chunk.isUpgrading() || !(biomeSource instanceof AltumBiomeSource source)
                || !(random.sampler().weirdness() instanceof AltumDensity density)
                || density.output() != AltumDensity.Output.BIOME || density.engine() == null
                || !me.nyxia.altum.config.AltumPerformance.fastGeneration()) {
            return super.createBiomes(random, blender, structures, chunk);
        }
        return CompletableFuture.supplyAsync(net.minecraft.Util.wrapThreadWithTaskName("init_biomes", () -> {
            source.fill(chunk, density.engine(), structures.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.BIOME));
            return chunk;
        }), net.minecraft.Util.backgroundExecutor());
    }

    @Override
    public CompletableFuture<ChunkAccess> fillFromNoise(Blender blender, RandomState randomState,
                                                        StructureManager structureManager, ChunkAccess chunk) {
        CompletableFuture<ChunkAccess> noise = fillTopOnly(blender, randomState, structureManager, chunk);
        if (noise == null) noise = super.fillFromNoise(blender, randomState, structureManager, chunk);
        return noise.thenApply(filled -> {
            TerrainEngine engine = engine(randomState);
            if (engine != null) {
                int[] water = LegacyBlending.apply(this, engine, randomState, filled);
                fillLakes(engine, filled, water);
                GenerationStamp.mark(filled, engine);
            }
            return filled;
        });
    }

    /**
     * Altum's own noise fill (vanilla's {@code doFill} on a range), or null to use vanilla's (blending near old
     * chunks, upgrades). Fills from the deferred top ({@link DeferredDepth}, experiment) or the bottom of the world, and
     * only up to {@link #solidTop}: everything above it is air in a vanilla fill too.
     */
    @Nullable
    private CompletableFuture<ChunkAccess> fillTopOnly(Blender blender, RandomState randomState,
                                                       StructureManager structureManager, ChunkAccess chunk) {
        if (blender != Blender.empty()) return null;
        if (!(chunk instanceof net.minecraft.world.level.chunk.ProtoChunk proto) || proto.isUpgrading()) return null;
        TerrainEngine engine = engine(randomState);
        if (engine == null || LegacyBlending.nearLegacy(engine, chunk.getPos())) return null;
        var settings = generatorSettings().value();
        int noiseMin = settings.noiseSettings().minY();
        int noiseTop = noiseMin + settings.noiseSettings().height();
        if (noiseMin != chunk.getMinBuildHeight() || noiseTop > chunk.getMaxBuildHeight()) return null;
        boolean defer = DeferredDepth.enabled();
        return CompletableFuture.supplyAsync(net.minecraft.Util.wrapThreadWithTaskName("wgen_fill_noise", () -> {
            // Column cache misses on the outer two rows must not hold up the worldgen mailbox.
            int top = defer ? DeferredDepth.deferTop(engine, chunk.getPos()) : Integer.MIN_VALUE;
            if (top >= noiseTop) top = Integer.MIN_VALUE;
            int from = top == Integer.MIN_VALUE ? noiseMin : top;
            var beardifier = net.minecraft.world.level.levelgen.Beardifier.forStructuresInChunk(structureManager, chunk.getPos());
            int to = Math.min(noiseTop, solidTop(engine, chunk.getPos(), beardifier, randomState, settings));
            if (to > from) {
                var sections = new java.util.ArrayList<net.minecraft.world.level.chunk.LevelChunkSection>();
                for (int i = chunk.getSectionIndex(from); i <= chunk.getSectionIndex(to - 1); i++) {
                    var section = chunk.getSection(i);
                    section.acquire();
                    sections.add(section);
                }
                try {
                    var noise = DeepNoise.noiseChunk(chunk, randomState, settings, simplify(beardifier), DeepNoise.fluids(settings),
                            blender, from, to);
                    DeepNoise.fillWithRocks(chunk, noise, settings, from, to, engine);
                } finally {
                    for (var section : sections) section.release();
                }
            }
            if (top != Integer.MIN_VALUE) {
                DeferredDepth.placeholder(chunk, top);
            }
            return chunk;
        }), net.minecraft.Util.backgroundExecutor());
    }

    /** {@code performance.fast_generation}, or {@code -Daltum.solidTop} (false fills the whole noise range, like vanilla). */
    private static boolean solidTopEnabled() {
        String override = System.getProperty("altum.solidTop");
        return override != null ? Boolean.parseBoolean(override) : me.nyxia.altum.config.AltumPerformance.fastGeneration();
    }

    /**
     * A cell-aligned height above which a vanilla fill of this chunk places only air. Above it:
     * <ul>
     *   <li>the density is negative: terrain plus the jagged relief (at most {@code 0.65 * jag^2 * max(jagged noise)}),
     *   and caves, noodles and tunnels only lower it. Rock formations have a separate upper bound.
     *   Structure beards add density up to 12 blocks around their pieces.</li>
     *   <li>the aquifer gives air: at least 6 blocks above the sea and above every local fluid level, which never exceed
     *   the preliminary surface (at most the terrain height) of aquifer cells within 21 blocks, no fluid status is water
     *   at that height and the barrier pressure stays negative (see {@code Aquifer.NoiseBasedAquifer}).</li>
     * </ul>
     */
    public static int solidTop(TerrainEngine engine, net.minecraft.world.level.ChunkPos pos,
                                net.minecraft.world.level.levelgen.Beardifier beardifier, RandomState random,
                                NoiseGeneratorSettings settings) {
        int noiseTop = settings.noiseSettings().minY() + settings.noiseSettings().height();
        if (!solidTopEnabled()) return noiseTop;
        double reliefPerJag = 0.65 * random.getOrCreateNoise(net.minecraft.world.level.levelgen.Noises.JAGGED).maxValue() / AltumDensity.SCALE;
        double top = engine.sea + 6;
        int x0 = pos.getMinBlockX();
        int z0 = pos.getMinBlockZ();
        // Density: the interpolation corners of this chunk (and a cell around).
        for (int dx = -4; dx <= 20; dx += 4) {
            for (int dz = -4; dz <= 20; dz += 4) {
                var column = engine.column(x0 + dx, z0 + dz);
                if (column.pillars > 0.02) top = Math.max(top, engine.formationCeiling(x0 + dx, z0 + dz));
                top = Math.max(top, column.height + reliefPerJag * column.jag * column.jag + 2);
            }
        }
        // Aquifer: preliminary surfaces of the aquifer cells that can be nearest to a block of this chunk.
        for (int dx = -24; dx <= 40; dx += 8) {
            for (int dz = -24; dz <= 40; dz += 8) {
                top = Math.max(top, engine.column(x0 + dx, z0 + dz).height + 6);
            }
        }
        if (beardifier == null) return (int) Math.ceil(top / 16) * 16 + 16;
        beardifier.pieceIterator.back(Integer.MAX_VALUE);
        while (beardifier.pieceIterator.hasNext()) top = Math.max(top, beardifier.pieceIterator.next().box().maxY() + 13);
        beardifier.pieceIterator.back(Integer.MAX_VALUE);
        beardifier.junctionIterator.back(Integer.MAX_VALUE);
        while (beardifier.junctionIterator.hasNext()) top = Math.max(top, beardifier.junctionIterator.next().getSourceGroundY() + 13);
        beardifier.junctionIterator.back(Integer.MAX_VALUE);
        // Noise ranges must be whole sections (NoiseSettings), which also keeps a cell of margin.
        return (int) Math.ceil(top / 16) * 16 + 16;
    }

    /** A beardifier without pieces adds nothing: the marker computes 0 without iterating. */
    private static net.minecraft.world.level.levelgen.DensityFunctions.BeardifierOrMarker simplify(
            net.minecraft.world.level.levelgen.Beardifier beardifier) {
        beardifier.pieceIterator.back(Integer.MAX_VALUE);
        beardifier.junctionIterator.back(Integer.MAX_VALUE);
        if (beardifier.pieceIterator.hasNext() || beardifier.junctionIterator.hasNext()) return beardifier;
        return net.minecraft.world.level.levelgen.DensityFunctions.BeardifierMarker.INSTANCE;
    }

    /** Carvers run over the whole height; under a deferred top they only cut the placeholder, which is restored. */
    @Override
    public void applyCarvers(net.minecraft.server.level.WorldGenRegion level, long seed, RandomState random,
                             net.minecraft.world.level.biome.BiomeManager biomeManager, StructureManager structureManager,
                             ChunkAccess chunk, net.minecraft.world.level.levelgen.GenerationStep.Carving step) {
        super.applyCarvers(level, seed, random, biomeManager, structureManager, chunk, step);
        DeferState state = DeferredDepth.state(chunk);
        if (state.deferred() && state.stage() == DeferState.Stage.PLACEHOLDER) DeferredDepth.placeholder(chunk, state.top());
    }

    @Override
    public void buildSurface(net.minecraft.server.level.WorldGenRegion region, StructureManager structureManager,
                             RandomState randomState, ChunkAccess chunk) {
        super.buildSurface(region, structureManager, randomState, chunk);
        TerrainEngine engine = engine(randomState);
        if (engine != null) {
            SurfaceMosaic.apply(engine, chunk);
            LegacyBlending.rockFaces(engine, chunk);
        }
    }

    @Override
    public void applyBiomeDecoration(net.minecraft.world.level.WorldGenLevel level, ChunkAccess chunk,
                                     StructureManager structureManager) {
        super.applyBiomeDecoration(level, chunk, structureManager);
        if (level instanceof net.minecraft.server.level.WorldGenRegion region) {
            TerrainEngine engine = engine(region.getLevel().getChunkSource().randomState());
            if (engine != null) {
                LegacyBlending.sealSprings(engine, chunk);
                // Not in the deep pass of a deferred depth: that chunk is live, its surface may be a player's.
                if (!DeferredDepth.DEEP_PASS.get()) {
                    sealDryBeds(engine, chunk);
                    ForestFeatures.copses(engine, region, this, chunk, structureManager);
                }
            }
        }
    }

    /**
     * After features, around dried-up riverbeds: springs (a water source in a cave wall or a bank) are filled in and
     * water in the bed itself is removed, or it ran down into the dry bed and spread there once the chunk was done.
     */
    public static void sealDryBeds(TerrainEngine engine, ChunkAccess chunk) {
        int baseX = chunk.getPos().getMinBlockX();
        int baseZ = chunk.getPos().getMinBlockZ();
        // Most chunks have no dry bed near: a coarse look first.
        boolean any = false;
        for (int dx = -8; dx <= 24 && !any; dx += 4) {
            for (int dz = -8; dz <= 24 && !any; dz += 4) any = engine.column(baseX + dx, baseZ + dz).dryBed;
        }
        if (!any) return;
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();
        var pos = new BlockPos.MutableBlockPos();
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = baseX + dx;
                int z = baseZ + dz;
                var column = engine.column(x, z);
                boolean bed = column.dryBed;
                boolean near = bed;
                for (int ox = -6; ox <= 6 && !near; ox += 3) {
                    for (int oz = -6; oz <= 6 && !near; oz += 3) near = engine.column(x + ox, z + oz).dryBed;
                }
                if (!near) continue;
                // Water next to the dry bed (a cave pool or a puddle that opens into it) is walled off.
                boolean borders = false;
                // (Not a river's own water: at the end of a river it flows on into the dry bed.)
                if (!bed && column.riverChannels == 0 && column.lakeLevel == Integer.MIN_VALUE) {
                    for (int[] side : SIDES) borders |= engine.column(x + side[0], z + side[1]).dryBed;
                }
                for (int y = engine.sea - 24; y <= engine.sea + 48; y++) {
                    BlockState state = chunk.getBlockState(pos.set(x, y, z));
                    if (!state.is(Blocks.WATER)) continue;
                    if (bed && y < engine.sea + 2) {
                        chunk.setBlockState(pos, air, false);
                    } else if ((borders && y < engine.sea + 2)
                            || (state.getFluidState().isSource() && chunk.getBlockState(pos.set(x, y + 1, z)).isSolid())) {
                        BlockState below = chunk.getBlockState(pos.set(x, y - 1, z));
                        chunk.setBlockState(pos.set(x, y, z), below.isSolid() && below.getFluidState().isEmpty() ? below : stone, false);
                    }
                }
            }
        }
    }

    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /**
     * Makes every water surface self-contained, judged on the real blocks (which are interpolated from 4-block cells
     * and may sit a block or two below the engine's height near banks):
     * <ul>
     *   <li>Sea level: all sky-open air below sea level becomes water, like vanilla oceans. Any land lower than the
     *   water is then water too, so nothing can spill sideways.</li>
     *   <li>Lakes above sea level: a column next to a lake that is lower than the lake surface is raised to it (a natural
     *   dam). Each chunk decides only about its own columns from engine data, so neighbouring chunks agree.</li>
     * </ul>
     * Filling stops at the first solid block, so caves under a lake or river bed stay dry. Near old chunks
     * {@code waterOverride} (from {@link LegacyBlending}, may be null) replaces the sea level per column.
     */
    public static void fillLakes(TerrainEngine engine, ChunkAccess chunk, @Nullable int[] waterOverride) {
        BlockState water = Blocks.WATER.defaultBlockState();
        BlockState dam = Blocks.STONE.defaultBlockState();
        var pos = new BlockPos.MutableBlockPos();
        int baseX = chunk.getPos().getMinBlockX();
        int baseZ = chunk.getPos().getMinBlockZ();
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = baseX + dx;
                int z = baseZ + dz;
                var column = engine.column(x, z);
                int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, dx, dz);
                if (column.lakeLevel == Integer.MIN_VALUE) {
                    int damTo = Integer.MIN_VALUE;
                    for (int[] side : SIDES) {
                        int level = engine.column(x + side[0], z + side[1]).lakeLevel;
                        if (level != Integer.MIN_VALUE && level > top) damTo = Math.max(damTo, level);
                    }
                    for (int y = top + 1; y <= damTo; y++) chunk.setBlockState(pos.set(x, y, z), dam, false);
                }
                if (column.dryBed) {
                    drain(engine, chunk, x, z, column, top, pos);
                    continue;
                }
                // Water at the end of a river, next to the dried-up channel that continues it: let it flow in (a fluid
                // tick when the chunk is done) instead of standing in a wall.
                for (int[] side : SIDES) {
                    if (column.riverChannels == 0 || !engine.column(x + side[0], z + side[1]).dryBed) continue;
                    for (int y = top; y > chunk.getMinBuildHeight() && chunk.getBlockState(pos.set(x, y, z)).is(Blocks.WATER); y--) {
                        chunk.markPosForPostprocessing(pos);
                    }
                    break;
                }
                int sea = engine.sea - 1;
                if (waterOverride != null && waterOverride[dx + 16 * dz] != LegacyBlending.DEFAULT_WATER) {
                    sea = waterOverride[dx + 16 * dz];
                }
                int surface = Math.max(sea, column.lakeLevel);
                if (surface == LegacyBlending.NO_WATER) continue;
                for (int y = surface; y > chunk.getMinBuildHeight(); y--) {
                    pos.set(x, y, z);
                    BlockState state = chunk.getBlockState(pos);
                    if (state.is(Blocks.WATER)) continue;
                    if (!state.isAir()) {
                        if (aboveLakeBed(column, y)) continue;
                        break;
                    }
                    chunk.setBlockState(pos, water, false);
                }
            }
        }
    }

    /**
     * Removes the water of a dried-up river's channel, open or in its tunnel, and of the caves under it near the water
     * level (their water ran out into the dry bed where a cave opens into it).
     */
    private static void drain(TerrainEngine engine, ChunkAccess chunk, int x, int z, TerrainEngine.Column column, int top,
                              BlockPos.MutableBlockPos pos) {
        BlockState air = Blocks.AIR.defaultBlockState();
        for (int y = Math.max(top, engine.sea + 2); y > Math.max(chunk.getMinBuildHeight(), engine.sea - 24); y--) {
            if (chunk.getBlockState(pos.set(x, y, z)).is(Blocks.WATER)) chunk.setBlockState(pos, air, false);
        }
        if (column.tunnelKind > 0) {
            for (int y = (int) Math.ceil(column.tunnelTop); y >= (int) Math.floor(column.tunnelFloor); y--) {
                if (chunk.getBlockState(pos.set(x, y, z)).is(Blocks.WATER)) chunk.setBlockState(pos, air, false);
            }
        }
    }

    // Rock formations can cross a lake above its bed. Leave the rock intact
    // and continue the fill underneath it. Stop at solid terrain below the bed as usual.
    private static boolean aboveLakeBed(TerrainEngine.Column column, int y) {
        return column.lakeLevel != Integer.MIN_VALUE && column.pillars > 0.02 && y >= column.height;
    }

    /** Highest water block the generator guarantees in a column, or {@link Integer#MIN_VALUE}. */
    private static int waterSurface(TerrainEngine engine, TerrainEngine.Column column) {
        if (column.lakeLevel != Integer.MIN_VALUE) return column.lakeLevel;
        return column.height < engine.sea && !column.dryBed ? engine.sea - 1 : Integer.MIN_VALUE;
    }

    // Jigsaw placement probes nearby positions many times, sometimes from different workers.
    // Reuse only full-height queries for the same random state and heightmap predicate.
    private final Map<RandomState, HeightQueries> heights = new WeakHashMap<>();

    private static final class HeightQueries {
        final TerrainEngine.SharedCache<Integer> ceilings = new TerrainEngine.SharedCache<>(32, 32);
        final TerrainEngine.SharedCache<Integer> probes = new TerrainEngine.SharedCache<>(64, 64, Heightmap.Types.values().length);
    }

    private int structureHeight(int x, int z, Heightmap.Types type, LevelHeightAccessor level,
                                RandomState random, TerrainEngine engine) {
        var settings = generatorSettings().value();
        var base = settings.noiseSettings();
        int bottom = base.minY();
        int limit = bottom + base.height();
        if (level.getMinBuildHeight() > bottom || level.getMaxBuildHeight() < limit
                || base.getCellWidth() != 4 || 16 % base.getCellHeight() != 0) {
            return super.getBaseHeight(x, z, type, level, random);
        }
        HeightQueries queries;
        synchronized (heights) {
            queries = heights.computeIfAbsent(random, ignored -> new HeightQueries());
        }
        var cached = queries.probes.get(x, z, type.ordinal());
        if (cached != null) return cached.value();
        int cx = x >> 4;
        int cz = z >> 4;
        var ceiling = queries.ceilings.get(cx, cz);
        int to;
        if (ceiling != null) {
            to = ceiling.value();
        } else {
            to = Math.min(limit, solidTop(engine, new net.minecraft.world.level.ChunkPos(cx, cz), null, random, settings));
            queries.ceilings.put(cx, cz, to);
        }
        int from = Math.max(bottom, ((int) Math.floor(engine.column(x, z).height) - 32) & ~15);
        int hit = from < to ? DeepNoise.probeHeight(random, settings, x, z, type, from, to) : Integer.MIN_VALUE;
        if (hit == Integer.MIN_VALUE) return super.getBaseHeight(x, z, type, level, random);
        queries.probes.put(x, z, type.ordinal(), hit);
        return hit;
    }

    @Override
    public int getBaseHeight(int x, int z, Heightmap.Types type, LevelHeightAccessor level, RandomState random) {
        TerrainEngine engine = engine(random);
        int height = engine != null && solidTopEnabled() ? structureHeight(x, z, type, level, random, engine)
                : super.getBaseHeight(x, z, type, level, random);
        if (engine != null && type.isOpaque().test(Blocks.WATER.defaultBlockState())) {
            int surface = waterSurface(engine, engine.column(x, z));
            if (surface != Integer.MIN_VALUE) height = Math.max(height, surface + 1);
        }
        return height;
    }

    @Override
    public NoiseColumn getBaseColumn(int x, int z, LevelHeightAccessor height, RandomState random) {
        TerrainEngine engine = engine(random);
        if (engine == null) return super.getBaseColumn(x, z, height, random);
        var terrain = engine.column(x, z);
        int surface = waterSurface(engine, terrain);
        var settings = generatorSettings().value();
        var base = settings.noiseSettings();
        int bottom = height.getMinBuildHeight();
        int top = height.getMaxBuildHeight();
        NoiseColumn column;
        if (me.nyxia.altum.config.AltumPerformance.fastGeneration()
                && random.sampler().weirdness() instanceof AltumDensity density && density.engine() == engine
                && bottom == base.minY() && top >= bottom + base.height()
                && base.getCellWidth() == 4 && base.getCellHeight() == 8) {
            int length = surface == Integer.MIN_VALUE ? base.height() : height.getHeight();
            column = new StructureColumn(x, z, random, settings, length);
        } else {
            column = super.getBaseColumn(x, z, height, random);
            if (surface != Integer.MIN_VALUE) {
                BlockState[] states = new BlockState[height.getHeight()];
                for (int i = 0; i < states.length; i++) states[i] = column.getBlock(bottom + i);
                column = new NoiseColumn(bottom, states);
            }
        }
        for (int y = Math.min(surface, top - 1); y > bottom; y--) {
            BlockState state = column.getBlock(y);
            if (state.is(Blocks.WATER)) continue;
            if (!state.isAir()) {
                if (aboveLakeBed(terrain, y)) continue;
                break;
            }
            column.setBlock(y, Blocks.WATER.defaultBlockState());
        }
        return column;
    }
}
