package me.nyxia.altum.worldgen;

import me.nyxia.altum.config.AltumSettings;
import me.nyxia.altum.worldgen.deferred.DeepNoise;
import net.minecraft.world.level.levelgen.Heightmap;
import me.nyxia.altum.config.SettingsToml;
import me.nyxia.altum.registry.ModRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.storage.IOWorker;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import net.minecraft.nbt.CompoundTag;
import java.nio.file.Files;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("altum")
@PrefixGameTestTemplate(false)
public final class WorldgenGameTests {
    private WorldgenGameTests() {}

    /** Generates chunks forwards, regenerates them in reverse order with a fresh state and compares every block. */
    @GameTest(template = "altum_empty", timeoutTicks = 1200)
    public static void generateAndReplayChunks(GameTestHelper helper) {
        var registry = helper.getLevel().registryAccess();
        var preset = registry.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(RuntimeWorldgen.PRESET);
        var generator = (AltumChunkGenerator) preset.overworld().orElseThrow().generator();
        var settingsHolder = registry.registryOrThrow(Registries.NOISE_SETTINGS).getHolderOrThrow(RuntimeWorldgen.SETTINGS);
        AltumSettings s = registry.registryOrThrow(ModRegistries.WORLD_SETTINGS).getOrThrow(ModRegistries.ACTIVE_SETTINGS);
        var state = RandomState.create(settingsHolder.value(), registry.lookupOrThrow(Registries.NOISE), 42);
        var bounds = LevelHeightAccessor.create(s.world().minY(), s.world().heightLimit() - s.world().minY());
        var biomes = registry.registryOrThrow(Registries.BIOME);
        var manager = helper.getLevel().structureManager();
        var positions = new ChunkPos[]{new ChunkPos(0, 0), new ChunkPos(1, 0), new ChunkPos(-100, 171), new ChunkPos(2000, -3500)};
        ProtoChunk[] forward = new ProtoChunk[positions.length];
        for (int i = 0; i < positions.length; i++) {
            forward[i] = new ProtoChunk(positions[i], UpgradeData.EMPTY, bounds, biomes, null);
            await(helper, generator.createBiomes(state, Blender.empty(), manager, forward[i]));
            forward[i].setPersistedStatus(ChunkStatus.BIOMES);
            await(helper, generator.fillFromNoise(Blender.empty(), state, manager, forward[i]));
        }
        var replayState = RandomState.create(settingsHolder.value(), registry.lookupOrThrow(Registries.NOISE), 42);
        for (int i = positions.length - 1; i >= 0; i--) {
            var replay = new ProtoChunk(positions[i], UpgradeData.EMPTY, bounds, biomes, null);
            await(helper, generator.createBiomes(replayState, Blender.empty(), manager, replay));
            replay.setPersistedStatus(ChunkStatus.BIOMES);
            await(helper, generator.fillFromNoise(Blender.empty(), replayState, manager, replay));
            var pos = new BlockPos.MutableBlockPos();
            int solid = 0;
            for (int y = s.world().minY(); y < s.world().heightLimit(); y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        pos.set(positions[i].getMinBlockX() + x, y, positions[i].getMinBlockZ() + z);
                        var block = forward[i].getBlockState(pos);
                        helper.assertTrue(block.equals(replay.getBlockState(pos)), "Chunk replay mismatch at " + pos);
                        if (!block.isAir()) solid++;
                        if (y >= s.world().height()) helper.assertTrue(block.isAir(), "Terrain exceeds upper bound at " + pos);
                    }
                }
            }
            helper.assertTrue(solid > 256, "Chunk must contain terrain");
            helper.assertTrue(forward[i].getNoiseBiome(positions[i].x * 4, s.world().seaLevel() / 4, positions[i].z * 4)
                    .unwrapKey().orElseThrow().location().getNamespace().equals("altum"), "Expected Altum biome");
        }
        helper.succeed();
    }

    /**
     * Water must never sit next to open air at the same height (it would spill when touched): checked on a river,
     * a coast and an elevated lake, on the real interpolated blocks of a 3×3 chunk area.
     */
    @GameTest(template = "altum_empty", timeoutTicks = 2400)
    public static void waterIsContained(GameTestHelper helper) {
        var registry = helper.getLevel().registryAccess();
        var generator = (AltumChunkGenerator) registry.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(RuntimeWorldgen.PRESET)
                .overworld().orElseThrow().generator();
        var settingsHolder = registry.registryOrThrow(Registries.NOISE_SETTINGS).getHolderOrThrow(RuntimeWorldgen.SETTINGS);
        AltumSettings s = registry.registryOrThrow(ModRegistries.WORLD_SETTINGS).getOrThrow(ModRegistries.ACTIVE_SETTINGS);
        var state = RandomState.create(settingsHolder.value(), registry.lookupOrThrow(Registries.NOISE), 42);
        TerrainEngine engine = AltumChunkGenerator.engine(state);
        var targets = new java.util.ArrayList<BlockPos>();
        targets.add(engine.locate(BiomeCatalog.index("river"), 0, 0, 40000));
        targets.add(engine.locate(BiomeCatalog.index("beach"), 0, 0, 40000));
        found:
        for (int r = 0; r < 60000; r += 256) {
            for (int a = 0; a < 64; a++) {
                int x = (int) (Math.cos(a * Math.PI / 32) * r);
                int z = (int) (Math.sin(a * Math.PI / 32) * r);
                if (engine.column(x, z).lakeLevel != Integer.MIN_VALUE) {
                    targets.add(new BlockPos(x, 0, z));
                    break found;
                }
            }
        }
        helper.assertTrue(targets.size() == 3 && targets.stream().allMatch(java.util.Objects::nonNull),
                "Could not find a river, a beach and an elevated lake: " + targets);
        var bounds = LevelHeightAccessor.create(s.world().minY(), s.world().heightLimit() - s.world().minY());
        var biomes = registry.registryOrThrow(Registries.BIOME);
        var manager = helper.getLevel().structureManager();
        // Lake at a chunk boundary, seed 42.
        var bridge = new BlockPos(-3728, 346, 8976);
        if (!targets.stream().anyMatch(pos -> new ChunkPos(pos).equals(new ChunkPos(bridge)))) targets.add(bridge);
        for (BlockPos target : targets) {
            var center = new ChunkPos(target);
            var chunks = new java.util.HashMap<Long, ProtoChunk>();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    var pos = new ChunkPos(center.x + dx, center.z + dz);
                    var chunk = new ProtoChunk(pos, UpgradeData.EMPTY, bounds, biomes, null);
                    await(helper, generator.createBiomes(state, Blender.empty(), manager, chunk));
                    chunk.setPersistedStatus(ChunkStatus.BIOMES);
                    await(helper, generator.fillFromNoise(Blender.empty(), state, manager, chunk));
                    chunks.put(pos.toLong(), chunk);
                }
            }
            java.util.function.Function<BlockPos, net.minecraft.world.level.block.state.BlockState> block =
                    p -> chunks.get(ChunkPos.asLong(p.getX() >> 4, p.getZ() >> 4)).getBlockState(p);
            var pos = new BlockPos.MutableBlockPos();
            int waterBlocks = 0;
            for (int x = center.getMinBlockX(); x <= center.getMaxBlockX(); x++) {
                for (int z = center.getMinBlockZ(); z <= center.getMaxBlockZ(); z++) {
                    for (int y = s.world().seaLevel() - 40; y < s.world().height(); y++) {
                        pos.set(x, y, z);
                        if (!block.apply(pos).is(net.minecraft.world.level.block.Blocks.WATER)) continue;
                        waterBlocks++;
                        for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                            BlockPos n = pos.relative(side);
                            helper.assertTrue(!block.apply(n).isAir(), "Water at " + pos + " can spill into " + n);
                        }
                    }
                }
            }
            if (waterBlocks == 0) {
                for (var chunk : chunks.values()) {
                    for (int x = 0; x < 16 && waterBlocks == 0; x++) {
                        for (int z = 0; z < 16; z++) {
                            int y = chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG, x, z);
                            if (chunk.getBlockState(new BlockPos(chunk.getPos().getBlockX(x), y, chunk.getPos().getBlockZ(z)))
                                    .is(net.minecraft.world.level.block.Blocks.WATER)) waterBlocks++;
                        }
                    }
                }
            }
            helper.assertTrue(waterBlocks > 0, "Expected water near " + target);
        }
        helper.succeed();
    }

    /** Diagnostic: real block profile across a coastline (logged; asserts nothing beyond generation working). */
    @GameTest(template = "altum_empty", timeoutTicks = 2400)
    public static void coastProfile(GameTestHelper helper) {
        var registry = helper.getLevel().registryAccess();
        var generator = (AltumChunkGenerator) registry.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(RuntimeWorldgen.PRESET)
                .overworld().orElseThrow().generator();
        var settingsHolder = registry.registryOrThrow(Registries.NOISE_SETTINGS).getHolderOrThrow(RuntimeWorldgen.SETTINGS);
        AltumSettings s = registry.registryOrThrow(ModRegistries.WORLD_SETTINGS).getOrThrow(ModRegistries.ACTIVE_SETTINGS);
        var state = RandomState.create(settingsHolder.value(), registry.lookupOrThrow(Registries.NOISE), 42);
        TerrainEngine engine = AltumChunkGenerator.engine(state);
        var bounds = LevelHeightAccessor.create(s.world().minY(), s.world().heightLimit() - s.world().minY());
        var biomes = registry.registryOrThrow(Registries.BIOME);
        var manager = helper.getLevel().structureManager();
        for (String name : new String[]{"beach", "mangrove_swamp", "swamp", "willow_swamp"}) {
            BlockPos beach = engine.locate(BiomeCatalog.index(name), 0, 0, 60000);
            if (beach == null) continue;
            int z = beach.getZ();
            var row = new StringBuilder();
            for (int cx = (beach.getX() >> 4) - 3; cx <= (beach.getX() >> 4) + 3; cx++) {
                var chunk = new ProtoChunk(new ChunkPos(cx, z >> 4), UpgradeData.EMPTY, bounds, biomes, null);
                await(helper, generator.createBiomes(state, Blender.empty(), manager, chunk));
                chunk.setPersistedStatus(ChunkStatus.BIOMES);
                await(helper, generator.fillFromNoise(Blender.empty(), state, manager, chunk));
                for (int dx = 0; dx < 16; dx++) {
                    int x = cx * 16 + dx;
                    int top = chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR_WG, dx, z & 15);
                    var col = engine.column(x, z);
                    row.append(String.format(java.util.Locale.ROOT, "%d:%d/%s ", x, top - s.world().seaLevel(),
                            BiomeCatalog.get(col.biome).path().substring(0, 3)));
                }
            }
            me.nyxia.altum.Altum.LOGGER.info("Coast profile {} z={}: {}", name, z, row);
        }
        helper.succeed();
    }

    /**
     * Budget check: biomes + noise (including Altum post-processing) for 25 fresh chunks on the server thread.
     * Logged for the README; fails only on a gross regression (more than 120 ms per chunk on average).
     */
    @GameTest(template = "altum_empty", timeoutTicks = 2400)
    public static void generationBudget(GameTestHelper helper) {
        var registry = helper.getLevel().registryAccess();
        var generator = (AltumChunkGenerator) registry.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(RuntimeWorldgen.PRESET)
                .overworld().orElseThrow().generator();
        var settingsHolder = registry.registryOrThrow(Registries.NOISE_SETTINGS).getHolderOrThrow(RuntimeWorldgen.SETTINGS);
        AltumSettings s = registry.registryOrThrow(ModRegistries.WORLD_SETTINGS).getOrThrow(ModRegistries.ACTIVE_SETTINGS);
        var state = RandomState.create(settingsHolder.value(), registry.lookupOrThrow(Registries.NOISE), 1234);
        var bounds = LevelHeightAccessor.create(s.world().minY(), s.world().heightLimit() - s.world().minY());
        var biomes = registry.registryOrThrow(Registries.BIOME);
        var manager = helper.getLevel().structureManager();
        long start = System.nanoTime();
        int count = 0;
        for (int cx = 0; cx < 5; cx++) {
            for (int cz = 0; cz < 5; cz++) {
                var chunk = new ProtoChunk(new ChunkPos(300 + cx * 7, -200 + cz * 7), UpgradeData.EMPTY, bounds, biomes, null);
                await(helper, generator.createBiomes(state, Blender.empty(), manager, chunk));
                chunk.setPersistedStatus(ChunkStatus.BIOMES);
                await(helper, generator.fillFromNoise(Blender.empty(), state, manager, chunk));
                count++;
            }
        }
        double perChunk = (System.nanoTime() - start) / 1e6 / count;
        me.nyxia.altum.Altum.LOGGER.info("Altum budget: biomes+noise {} ms per chunk (single thread)",
                String.format(java.util.Locale.ROOT, "%.1f", perChunk));
        helper.assertTrue(perChunk < 120, "Generation too slow: " + perChunk + " ms per chunk");
        helper.succeed();
    }

    /**
     * Deferred depth: filling the top and the deep part of a chunk separately must give exactly the blocks and biomes of
     * one vanilla fill. Logs how biome and noise time split between the two parts (after a warm-up round).
     */
    @GameTest(template = "altum_empty", timeoutTicks = 6000)
    public static void deferredSplitMatchesFullFill(GameTestHelper helper) {
        var registry = helper.getLevel().registryAccess();
        var generator = (AltumChunkGenerator) registry.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(RuntimeWorldgen.PRESET)
                .overworld().orElseThrow().generator();
        var settingsHolder = registry.registryOrThrow(Registries.NOISE_SETTINGS).getHolderOrThrow(RuntimeWorldgen.SETTINGS);
        var settings = settingsHolder.value();
        AltumSettings s = registry.registryOrThrow(ModRegistries.WORLD_SETTINGS).getOrThrow(ModRegistries.ACTIVE_SETTINGS);
        var state = RandomState.create(settings, registry.lookupOrThrow(Registries.NOISE), 1234);
        var engine = AltumChunkGenerator.engine(state);
        var bounds = LevelHeightAccessor.create(s.world().minY(), s.world().heightLimit() - s.world().minY());
        var biomes = registry.registryOrThrow(Registries.BIOME);
        var manager = helper.getLevel().structureManager();
        int noiseMin = settings.noiseSettings().minY();
        int noiseTop = noiseMin + settings.noiseSettings().height();
        var fluids = me.nyxia.altum.worldgen.deferred.DeepNoise.fluids(settings);
        // full biomes (cold engine), full fill, biomes top, biomes deep, noise top, noise deep
        long[] time = new long[6];
        long deepBlocks = 0;
        long allBlocks = 0;
        int count = 0;
        for (int round = 0; round < 2; round++) {
            for (int cx = 0; cx < 5; cx++) {
                for (int cz = 0; cz < 5; cz++) {
                    // Round 0 warms up the JIT on other chunks and is not counted.
                    var pos = round == 0 ? new ChunkPos(-900 + cx * 9, 700 + cz * 9) : new ChunkPos(-2000 + cx * 173 + (cz & 1) * 11, 1500 + cz * 131);
                    long[] t = new long[6];
                    var full = new ProtoChunk(pos, UpgradeData.EMPTY, bounds, biomes, null);
                    long t0 = System.nanoTime();
                    await(helper, generator.createBiomes(state, Blender.empty(), manager, full));
                    t[0] = System.nanoTime() - t0;
                    full.setPersistedStatus(ChunkStatus.BIOMES);
                    t0 = System.nanoTime();
                    me.nyxia.altum.worldgen.deferred.DeferredDepth.BYPASS.set(true);
                    try {
                        await(helper, generator.fillFromNoise(Blender.empty(), state, manager, full));
                    } finally {
                        me.nyxia.altum.worldgen.deferred.DeferredDepth.BYPASS.set(false);
                    }
                    t[1] = System.nanoTime() - t0;

                    int top = me.nyxia.altum.worldgen.deferred.DeferredDepth.deferTop(engine, pos);
                    int split = top == Integer.MIN_VALUE ? noiseMin : top;
                    var parts = new ProtoChunk(pos, UpgradeData.EMPTY, bounds, biomes, null);
                    await(helper, java.util.concurrent.CompletableFuture.runAsync(() -> {
                        var source = generator.getBiomeSource();
                        long a = System.nanoTime();
                        me.nyxia.altum.worldgen.deferred.DeepNoise.fillBiomes(parts, source, state.sampler(), split,
                                bounds.getMaxBuildHeight());
                        long b = System.nanoTime();
                        me.nyxia.altum.worldgen.deferred.DeepNoise.fillBiomes(parts, source, state.sampler(),
                                bounds.getMinBuildHeight(), split);
                        long c = System.nanoTime();
                        var beard = net.minecraft.world.level.levelgen.Beardifier.forStructuresInChunk(manager, pos);
                        long d = System.nanoTime();
                        var upper = me.nyxia.altum.worldgen.deferred.DeepNoise.noiseChunk(parts, state, settings, beard, fluids,
                                Blender.empty(), split, noiseTop);
                        DeepNoise.fillWithRocks(parts, upper, settings, split, noiseTop, engine);
                        long e = System.nanoTime();
                        if (split > noiseMin) {
                            var deep = me.nyxia.altum.worldgen.deferred.DeepNoise.noiseChunk(parts, state, settings, beard, fluids,
                                    Blender.empty(), noiseMin, split);
                            DeepNoise.fill(parts, deep, settings, noiseMin, split);
                            GeologyFill.apply(engine, parts, noiseMin, split);
                        }
                        t[2] = b - a;
                        t[3] = c - b;
                        t[4] = e - d;
                        t[5] = System.nanoTime() - e;
                    }, net.minecraft.Util.backgroundExecutor()));
                    parts.setPersistedStatus(ChunkStatus.BIOMES);
                    AltumChunkGenerator.fillLakes(engine, parts, null);
                    var p = new BlockPos.MutableBlockPos();
                    for (int y = noiseMin; y < noiseTop; y++) {
                        for (int x = 0; x < 16; x++) {
                            for (int z = 0; z < 16; z++) {
                                p.set(pos.getMinBlockX() + x, y, pos.getMinBlockZ() + z);
                                var a = full.getBlockState(p);
                                var b = parts.getBlockState(p);
                                if (a != b) {
                                    helper.fail("Split fill (at " + split + ") differs at " + p.toShortString() + ": " + a + " vs " + b);
                                    return;
                                }
                                int qx = (pos.getMinBlockX() + x) >> 2;
                                int qy = y >> 2;
                                int qz = (pos.getMinBlockZ() + z) >> 2;
                                if ((y & 3) == 0 && (x & 3) == 0 && (z & 3) == 0
                                        && !full.getNoiseBiome(qx, qy, qz).equals(parts.getNoiseBiome(qx, qy, qz))) {
                                    helper.fail("Split biomes differ at " + p.toShortString());
                                    return;
                                }
                            }
                        }
                    }
                    if (round == 0) continue;
                    for (int i = 0; i < 6; i++) time[i] += t[i];
                    deepBlocks += 256L * (split - noiseMin);
                    allBlocks += 256L * (noiseTop - noiseMin);
                    count++;
                }
            }
        }
        double ms = 1e6 * count;
        me.nyxia.altum.Altum.LOGGER.info(String.format(java.util.Locale.ROOT,
                "Altum deferred split (noise %d..%d, build limit %d): full biomes %.1f ms (cold engine), full fill %.1f ms;"
                        + " split: biomes top %.1f + deep %.1f ms, noise top %.1f + deep %.1f ms per chunk;"
                        + " deep part is %.0f%% of the noise blocks",
                noiseMin, noiseTop, bounds.getMaxBuildHeight(), time[0] / ms, time[1] / ms, time[2] / ms, time[3] / ms,
                time[4] / ms, time[5] / ms, 100.0 * deepBlocks / allBlocks));
        helper.succeed();
    }

    /** Every biome the Altum generator can place must have a consistent feature order (no "feature order cycle"). */
    @GameTest(template = "altum_empty")
    public static void featureOrderIsConsistent(GameTestHelper helper) {
        var registry = helper.getLevel().registryAccess();
        var generator = registry.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(RuntimeWorldgen.PRESET)
                .overworld().orElseThrow().generator();
        var biomes = java.util.List.copyOf(generator.getBiomeSource().possibleBiomes());
        helper.assertTrue(biomes.size() == BiomeCatalog.ENTRIES.size(), "Biome source must list every catalog biome");
        net.minecraft.world.level.biome.FeatureSorter.buildFeaturesPerStep(biomes,
                biome -> biome.value().getGenerationSettings().features(), true);
        for (var biome : biomes) {
            for (var category : net.minecraft.world.entity.MobCategory.values()) {
                for (var spawn : biome.value().getMobSettings().getMobs(category).unwrap()) {
                    var own = spawn.type.getCategory();
                    helper.assertTrue(own == category || own == net.minecraft.world.entity.MobCategory.MISC,
                            spawn.type + " spawns under " + category + " in " + biome.getRegisteredName());
                }
            }
        }
        helper.succeed();
    }

    /** Snapshot files must reproduce exactly the settings they were written from. */
    @GameTest(template = "altum_empty")
    public static void settingsRoundTrip(GameTestHelper helper) {
        var custom = new AltumSettings(new AltumSettings.World(-128, 512, 1280, 160),
                new AltumSettings.Biomes(2.5, java.util.Map.of("altum:plains", new AltumSettings.BiomeOverride(
                        java.util.Optional.of(false), java.util.Optional.of(1.5), java.util.Optional.of(7)))),
                new AltumSettings.Rivers(true, 24, 128, 0.1, false, false, false, false, 1.0),
                new AltumSettings.Lakes(false, 40, 300, 100, false, false, false),
                new AltumSettings.Oceans(true, 0.35, false, false, 180, false),
                new AltumSettings.Archipelagos(false, 20, 900),
                new AltumSettings.Compatibility(false, 64), new AltumSettings.Terrain(0.8, 1.2, 900, 1.3, 1.5, 0.5, 0.2),
                new AltumSettings.Climate(0.3, 0.5, 0.2, 1.4), new AltumSettings.Sable(false, 1.25, 300)).validate();
        for (AltumSettings settings : new AltumSettings[]{AltumSettings.DEFAULT, custom}) {
            String text = SettingsToml.write(settings, true);
            var parsed = SettingsToml.parse(text, warning -> helper.fail("Unexpected warning: " + warning));
            helper.assertTrue(parsed.equals(settings), "TOML round trip changed settings: " + parsed);
        }
        helper.assertTrue(SettingsToml.warningsOf("[world]\nmin_y = -64\nbogus = 1\n").size() == 1, "Unknown keys must be reported");
        try {
            SettingsToml.parse("[world]\nmin_y = -60\n", w -> {});
            helper.fail("min_y that is not a multiple of 16 must be rejected");
        } catch (IllegalArgumentException expected) {
            // ok
        }
        helper.succeed();
    }

    /** Terrain stays inside the vertical bounds and the engine is order independent, across settings. */
    @GameTest(template = "altum_empty", timeoutTicks = 1200)
    public static void engineBoundsAndDeterminism(GameTestHelper helper) {
        for (long seed : new long[]{1, 42, -77}) {
            var engine = TerrainEngine.get(seed, AltumSettings.DEFAULT);
            double[] heights = new double[4096];
            for (int i = 0; i < heights.length; i++) {
                int x = (i % 64) * 1531 - 50000;
                int z = (i / 64) * 1777 - 50000;
                var column = engine.column(x, z);
                heights[i] = column.height;
                helper.assertTrue(column.height > engine.minY + 8 && column.height < engine.top, "Out of bounds at " + x + "," + z);
                helper.assertTrue(engine.biomes.enabled[column.biome] || column.biome == BiomeCatalog.index("plains"),
                        "Disabled biome generated at " + x + "," + z);
            }
            // A fresh engine (no caches), queried in reverse, must agree bit for bit.
            var fresh = new java.util.concurrent.atomic.AtomicReference<TerrainEngine>();
            Thread t = new Thread(() -> fresh.set(TerrainEngine.get(seed, AltumSettings.DEFAULT)));
            t.start();
            try {
                t.join();
            } catch (InterruptedException e) {
                throw new RuntimeException(e);
            }
            double[] reverse = new double[heights.length];
            Thread reader = new Thread(() -> {
                for (int i = heights.length - 1; i >= 0; i--) {
                    reverse[i] = fresh.get().column((i % 64) * 1531 - 50000, (i / 64) * 1777 - 50000).height;
                }
            });
            reader.start();
            try {
                reader.join();
            } catch (InterruptedException e) {
                throw new RuntimeException(e);
            }
            for (int i = 0; i < heights.length; i++) {
                helper.assertTrue(Double.doubleToLongBits(heights[i]) == Double.doubleToLongBits(reverse[i]), "Order dependent terrain");
            }
        }
        helper.succeed();
    }

    @GameTest(template = "altum_empty", timeoutTicks = 1200)
    public static void alphaFiveClimate(GameTestHelper helper) {
        var registry = helper.getLevel().registryAccess().registryOrThrow(Registries.BIOME);
        var settings = AltumSettings.DEFAULT;
        TerrainEngine.get(EngineSeed.ofWorldSeed(271828), settings);
        var coast = new BlockPos(0, settings.world().seaLevel() + 1, 0);
        for (String id : new String[]{"snowy_plains", "snowy_taiga", "frozen_river", "grove"}) {
            var biome = registry.getOrThrow(RuntimeWorldgen.biomeKey(id));
            helper.assertTrue(biome.coldEnoughToSnow(coast), id + " must be cold at the coast");
        }
        var plain = registry.getOrThrow(RuntimeWorldgen.biomeKey("plains"));
        int snow = settings.terrain().snowLine();
        for (String id : new String[]{"taiga", "old_growth_pine_taiga", "old_growth_spruce_taiga"}) {
            var conifers = registry.getOrThrow(RuntimeWorldgen.biomeKey(id));
            helper.assertTrue(!conifers.coldEnoughToSnow(new BlockPos(0, snow - 360, 0))
                    && conifers.coldEnoughToSnow(new BlockPos(0, snow - 280, 0)), "Snow in lower " + id);
        }
        helper.assertTrue(!plain.coldEnoughToSnow(new BlockPos(0, snow - 35, 0))
                && plain.coldEnoughToSnow(new BlockPos(0, snow + 35, 0)), "Snow line is offset twice");
        helper.succeed();
    }

    @GameTest(template = "altum_empty")
    public static void smoothForestClimate(GameTestHelper helper) {
        // A constant climate must be independent of position inside a 96-block grid cell.
        // Using the cell offset as the centre temperature produces a very visible repeating lattice.
        var a = new LandCover.Profile(0.52, 0.1, 0.8, 320, -0.82, 0.38, 178);
        var b = new LandCover.Profile(0.37, 0.3, 0.2, 45, 0.69, -0.44, 27);
        for (int i = -48; i <= 48; i++) {
            double offset = i / 96.0;
            var sample = a.smooth(a, a, offset).smooth(a, a, -offset);
            helper.assertTrue(Math.abs(sample.temperature() - a.temperature()) < 1E-12
                    && Math.abs(sample.humidity() - a.humidity()) < 1E-12
                    && Math.abs(sample.region() - a.region()) < 1E-12
                    && Math.abs(sample.open() - a.open()) < 1E-12, "Grid-dependent climate at " + i);
        }
        helper.assertTrue(a.smooth(a, b, 0.5).equals(b.smooth(a, b, -0.5)), "Step between forest profiles");
        var e = TerrainEngine.get(EngineSeed.ofWorldSeed(1000000007L), AltumSettings.DEFAULT);
        var window = new LandCover.Window();
        var profiles = new LandCover.Profile[]{a, b, b, b, a, b, a, a, b};
        for (int i = 0; i < profiles.length; i++) window.set(i, profiles[i]);
        for (int ix = -48; ix <= 48; ix++) for (int iz = -48; iz <= 48; iz++) {
            double u = ix / 96.0, v = iz / 96.0;
            var expected = a.smooth(b, b, u).smooth(b.smooth(a, b, u), a.smooth(a, b, u), v);
            if (!window.sample(u, v).equals(expected)) helper.fail("Spline mismatch at " + ix + "," + iz);
        }
        // A humid, hot mountain with a steep temperature gradient.
        helper.assertTrue(e.column(2628, -4020).biome == BiomeCatalog.index("jungle")
                && e.column(2640, -4020).biome == BiomeCatalog.index("sparse_jungle")
                && e.column(2652, -4020).biome == BiomeCatalog.index("forest"), "Missing rainforest margin");
        helper.succeed();
    }

    @GameTest(template = "altum_empty", timeoutTicks = 1200)
    public static void valleyAndWoodland(GameTestHelper helper) {
        var s = AltumSettings.DEFAULT;
        var t = s.terrain();
        var terrain = new AltumSettings.Terrain(t.mountains(), 0.7, t.snowLine(), t.roughness(),
                t.valleyWidth(), t.plateaus(), t.biomeShapes());
        var settings = new AltumSettings(s.world(), s.biomes(), s.rivers(), s.lakes(), s.oceans(), s.archipelagos(),
                s.compatibility(), terrain, s.climate(), s.sable());
        long seed = EngineSeed.ofWorldSeed(4940237793317233649L);
        var e = TerrainEngine.get(seed, settings);
        // Just above the wetland ceiling. Build 71 used to re-roll a birch forest in this two-block band.
        var strip = e.column(-11338, 532);
        helper.assertTrue(strip.height > e.sea + 16 && strip.height < e.sea + 18
                && strip.biome == BiomeCatalog.index("dark_forest"), "Unrelated biome at the wetland limit");
        helper.assertTrue(e.column(-12592, 3288).biome == BiomeCatalog.index("swamp")
                && e.column(-12492, 3288).biome == BiomeCatalog.index("dark_forest")
                && SurfaceMosaic.freshWater(e, -12592, e.sea + 1, 3288, null) == 0,
                "Only the low marsh reaches the salt water");
        for (int dz = -96; dz <= 96; dz += 16) for (int dx = -96; dx <= 96; dx += 16) {
            var c = e.column(-9738 + dx, 2556 + dz);
            helper.assertTrue(c.biome == BiomeCatalog.index("birch_forest"), "Fragmented birch grove");
            helper.assertTrue(c.woodland >= 0 && c.woodland <= 1, "Invalid tree retention");
        }
        helper.assertTrue(e.column(-9210, 1772).biome == BiomeCatalog.index("plains")
                && e.column(-9950, 496).biome == BiomeCatalog.index("meadow")
                && e.column(-10722, 92).biome == BiomeCatalog.index("cherry_grove"), "Missing valley sequence");
        helper.assertTrue(Math.abs(e.column(-10281, -305).height - 934.61896) < 0.001
                && e.column(-11240, 1168).river, "Cover altered the mountain or river");
        var lower = e.column(-10281, 25);
        var upper = e.column(-10281, -125);
        helper.assertTrue(lower.biome == BiomeCatalog.index("grove") && lower.biome == upper.biome
                && lower.woodland > 0.7 && upper.woodland < 0.2, "Trees failed to thin below the peak");
        for (int x = -11390; x < -11230; x += 2) {
            int biome = e.column(x, -4068).biome;
            helper.assertTrue(biome == BiomeCatalog.index("sparse_jungle") || biome == BiomeCatalog.index("forest"),
                    "Unrelated woodland between rainforest and hill forest");
        }
        int birches = 0;
        for (int x = -9890; x < -9450; x += 16) for (int z = 2110; z < 2620; z += 16) {
            var c = e.column(x, z);
            if (c.biome != BiomeCatalog.index("birch_forest")) continue;
            birches++;
            helper.assertTrue(c.woodland >= 0.34, "Birch stand used the former forest's density");
        }
        helper.assertTrue(birches > 100, "Missing birch stands");
        var vault = e.column(-12417, -1378);
        helper.assertTrue(vault.tunnelKind == TerrainEngine.TUNNEL_GLOWWORMS
                && Math.abs(vault.tunnelFloor - 299.84456) < 0.001 && Math.abs(vault.tunnelTop - 316.18256) < 0.001
                && vault.height > vault.tunnelTop + 5, "Glowing river tunnel changed under the forest");

        var disabled = new AltumSettings.BiomeOverride(java.util.Optional.of(false), java.util.Optional.empty(),
                java.util.Optional.empty());
        var limited = new AltumSettings.Biomes(1, java.util.Map.of("altum:cherry_grove", disabled,
                "altum:birch_forest", disabled, "altum:plains", disabled, "altum:meadow", disabled));
        var other = TerrainEngine.get(seed, new AltumSettings(s.world(), limited, s.rivers(), s.lakes(), s.oceans(),
                s.archipelagos(), s.compatibility(), terrain, s.climate(), s.sable()).validate());
        for (int[] point : new int[][]{{-9738, 2556}, {-9210, 1772}, {-9950, 496}, {-10722, 92}}) {
            var c = other.column(point[0], point[1]);
            helper.assertTrue(other.biomes.enabled[c.biome] && c.copse == 0, "Opening ignored a biome override");
            helper.assertTrue(c.height == e.column(point[0], point[1]).height, "Biome override changed the valley");
        }
        helper.succeed();
    }

    @GameTest(template = "altum_empty")
    public static void mountainWoodland(GameTestHelper helper) {
        var e = TerrainEngine.get(EngineSeed.ofWorldSeed(718281828L), AltumSettings.DEFAULT);
        // A damp slope that used to jump directly from dark oaks to deep snow at Y 596.
        helper.assertTrue(e.column(1056, -2400).biome == BiomeCatalog.index("dark_forest")
                && e.column(1056, -2670).biome == BiomeCatalog.index("grove"), "Missing mountain forest");
        for (int z = -2450; z >= -2570; z -= 4) {
            helper.assertTrue(e.column(1056, z).biome == BiomeCatalog.index("taiga"), "Broken conifer zone " + z);
        }
        var dry = TerrainEngine.get(EngineSeed.ofWorldSeed(424242L), AltumSettings.DEFAULT);
        helper.assertTrue(dry.column(4524, 2250).biome == BiomeCatalog.index("meadow"), "Snow on a dry foothill");
        helper.succeed();
    }

    @GameTest(template = "altum_empty")
    public static void savannaMargins(GameTestHelper helper) {
        var e = TerrainEngine.get(EngineSeed.ofWorldSeed(1000000007L), AltumSettings.DEFAULT);
        // Two small reversals at the same climate boundary. Keep the original dunes underneath.
        for (int dx = -16; dx <= 16; dx++) {
            helper.assertTrue(e.column(-1644 + dx, 468).biome == BiomeCatalog.index("desert")
                    && e.column(-1848 + dx, -408).biome == BiomeCatalog.index("savanna"), "Fragmented savanna");
        }
        helper.assertTrue(Math.abs(e.column(-1644, 468).height - 365.593) < 0.001
                && Math.abs(e.column(-1848, -408).height - 364.075) < 0.001, "Moving cover moved the dunes");
        var mountain = TerrainEngine.get(EngineSeed.ofWorldSeed(2012969274L), AltumSettings.DEFAULT);
        helper.assertTrue(mountain.column(-4266, 21326).biome == BiomeCatalog.index("savanna_plateau"),
                "Lost warm plateau above a low valley floor");
        helper.succeed();
    }

    @GameTest(template = "altum_empty")
    public static void woodlandGlades(GameTestHelper helper) {
        var e = TerrainEngine.get(EngineSeed.ofWorldSeed(120034L), AltumSettings.DEFAULT);
        int spruce = BiomeCatalog.index("old_growth_spruce_taiga");
        int snowy = BiomeCatalog.index("snowy_taiga");
        int transitions = 0, last = snowy;
        // A low ridge that used to cross the same snow boundary seven times.
        for (int x = 3200; x <= 3900; x += 2) {
            int biome = e.column(x, 240).biome;
            helper.assertTrue(biome == snowy || biome == spruce, "Foreign biome in a conifer belt");
            if (biome != last) transitions++;
            last = biome;
        }
        helper.assertTrue(transitions == 1 && last == spruce, "Fragmented lowland snow front");
        var open = e.column(4409, 290);
        var trees = e.column(4150, 292);
        helper.assertTrue(open.biome == spruce && trees.biome == spruce && open.glade > 0.85
                && open.woodland < 0.12 && trees.glade == 0 && trees.woodland > 0.75,
                "A clearing should keep the biome of the surrounding forest");
        var plains = TerrainEngine.get(EngineSeed.ofWorldSeed(1), AltumSettings.DEFAULT);
        var stand = plains.column(-3896, -4314);
        var field = plains.column(-4100, -4120);
        helper.assertTrue(stand.biome == BiomeCatalog.index("plains") && field.biome == stand.biome
                && stand.copse > 0.75 && field.copse == 0 && field.glade == 0, "Uniform pasture cover");
        helper.succeed();
    }

    @GameTest(template = "altum_empty")
    public static void desertWater(GameTestHelper helper) {
        var e = TerrainEngine.get(EngineSeed.ofWorldSeed(-80808L), AltumSettings.DEFAULT);
        helper.assertTrue(SurfaceMosaic.dryBank(e.column(-2032, 5562))
                && SurfaceMosaic.freshWater(e, -2032, 305, 5562, null) > 0.50
                && SurfaceMosaic.freshWater(e, -2032, 313, 5562, null) == 0
                && SurfaceMosaic.freshWater(e, -1984, 308, 5562, null) == 0,
                "Desert riparian vegetation escaped the low bank");
        helper.assertTrue(SurfaceMosaic.freshWater(e, 912, 304, -2822, null) > 0.50
                && SurfaceMosaic.freshWater(e, 912, 306, -2798, null) == 0, "Incorrect lake margin");
        var bed = e.column(752, -2909);
        helper.assertTrue(bed.biome == BiomeCatalog.index("dry_riverbed") && !SurfaceMosaic.dryBank(bed)
                && SurfaceMosaic.freshWater(e, 752, e.sea, -2909, null) == 0, "Dry river supplied fresh water");
        helper.succeed();
    }

    @GameTest(template = "altum_empty", timeoutTicks = 1200)
    public static void alphaFiveTerrain(GameTestHelper helper) {
        var engine = TerrainEngine.get(EngineSeed.ofWorldSeed(8675309), AltumSettings.DEFAULT);
        // Alpha 4 had a 33-block wall through this willow swamp and closely spaced rock fins
        // where a changing noise wavelength amplified the absolute world coordinates.
        for (int[] site : new int[][]{{35478, 36485}, {43474, 27608}}) {
            double steepest = 0;
            for (int z = site[1] - 16; z <= site[1] + 16; z++) {
                for (int x = site[0] - 16; x <= site[0] + 16; x++) {
                    var c = engine.column(x, z);
                    steepest = Math.max(steepest, Math.abs(c.height - engine.column(x + 1, z).height));
                }
            }
            helper.assertTrue(steepest < 6, "Unexpected terrain step at " + site[0] + ": " + steepest);
        }
        helper.succeed();
    }

    @GameTest(template = "altum_empty", timeoutTicks = 1200)
    public static void atchafalayaRiverPassesThroughFloodplain(GameTestHelper helper) {
        var engine = TerrainEngine.get(EngineSeed.ofWorldSeed(42), AltumSettings.DEFAULT);
        int swamp = BiomeCatalog.index("willow_swamp");
        int river = BiomeCatalog.index("river");
        int originX = 64680, originZ = -25800;
        int spacing = 8, width = 194, length = 81;
        int[][] points = {
                {66216, -25416, river}, {64704, -25744, river},
                {65432, -25488, swamp}, {65448, -25704, swamp}, {65416, -25240, swamp}
        };
        for (int[] point : points) {
            var c = engine.column(point[0], point[1]);
            helper.assertTrue(c.biome == point[2] && c.river && c.height <= engine.sea - 2,
                    "Expected a wet river or swamp channel at " + point[0] + ", " + point[1]);
        }
        // The first boat trial hit a buttress upstream of the forks. Even trees on
        // the adjacent banks must keep their five-block roots clear of the route.
        for (int[] p : new int[][]{{65846, -25477}, {65431, -25488}, {65043, -25551},
                {65448, -25704}, {65416, -25240}}) {
            for (int dx = -6; dx <= 6; dx += 2) {
                for (int dz = -6; dz <= 6; dz += 2) {
                    var c = engine.column(p[0] + dx, p[1] + dz);
                    helper.assertTrue(c.grove == 0 && c.height <= engine.sea - 2,
                            "Obstruction in the Atchafalaya boat lane near " + p[0] + ", " + p[1]);
                }
            }
        }
        for (int arm = 3; arm <= 4; arm++) {
            boolean island = false;
            for (int i = 1; i < 16; i++) {
                int x = points[2][0] + (points[arm][0] - points[2][0]) * i / 16;
                int z = points[2][1] + (points[arm][1] - points[2][1]) * i / 16;
                var c = engine.column(x, z);
                if (c.biome == swamp && c.height >= engine.sea - 1) island = true;
            }
            helper.assertTrue(island, "Side channel " + arm + " is not separated from the main river by land");
        }

        // Flood-fill water at two blocks of modeled depth from outside the swamp.
        boolean[] visited = new boolean[width * length];
        var pending = new java.util.ArrayDeque<Integer>();
        int start = (points[0][0] - originX) / spacing + width * ((points[0][1] - originZ) / spacing);
        pending.add(start);
        visited[start] = true;
        int[][] neighbors = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
        while (!pending.isEmpty()) {
            int id = pending.remove();
            for (int[] offset : neighbors) {
                int x = id % width + offset[0], z = id / width + offset[1];
                if (x < 0 || z < 0 || x >= width || z >= length) continue;
                int next = x + width * z;
                if (visited[next]) continue;
                var c = engine.column(originX + x * spacing, originZ + z * spacing);
                if (!c.river || c.dryBed || c.height > engine.sea - 2) continue;
                visited[next] = true;
                pending.add(next);
            }
        }
        for (int[] point : points) {
            int id = (point[0] - originX) / spacing + width * ((point[1] - originZ) / spacing);
            helper.assertTrue(visited[id], "Disconnected river or swamp channel at " + point[0] + ", " + point[1]);
        }

        // Minecraft interpolates density between samples. Check water and overhead clearance in real chunk blocks.
        var registry = helper.getLevel().registryAccess();
        var generator = (AltumChunkGenerator) registry.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(RuntimeWorldgen.PRESET)
                .overworld().orElseThrow().generator();
        var noise = registry.registryOrThrow(Registries.NOISE_SETTINGS).getHolderOrThrow(RuntimeWorldgen.SETTINGS);
        var state = RandomState.create(noise.value(), registry.lookupOrThrow(Registries.NOISE), 42);
        var bounds = LevelHeightAccessor.create(engine.minY, AltumSettings.DEFAULT.world().heightLimit() - engine.minY);
        var biomes = registry.registryOrThrow(Registries.BIOME);
        var manager = helper.getLevel().structureManager();
        for (int[] point : points) {
            var waterline = new BlockPos(point[0], engine.sea - 1, point[1]);
            var chunk = new ProtoChunk(new ChunkPos(waterline), UpgradeData.EMPTY, bounds, biomes, null);
            await(helper, generator.createBiomes(state, Blender.empty(), manager, chunk));
            chunk.setPersistedStatus(ChunkStatus.BIOMES);
            await(helper, generator.fillFromNoise(Blender.empty(), state, manager, chunk));
            helper.assertTrue(chunk.getFluidState(waterline).is(net.minecraft.world.level.material.Fluids.WATER)
                            && chunk.getBlockState(waterline.above()).isAir()
                            && chunk.getBlockState(waterline.above(2)).isAir(),
                    "No open water for a boat at " + point[0] + ", " + point[1]);
        }
        helper.succeed();
    }

    @GameTest(template = "altum_empty", timeoutTicks = 1200)
    public static void atchafalayaHasFloodedGrovesAndOpenReaches(GameTestHelper helper) {
        for (int[] site : new int[][]{{42, 65431, -25488}, {2026, -82563, -99064}, {1, 83977, -104514}}) {
            var engine = TerrainEngine.get(EngineSeed.ofWorldSeed(site[0]), AltumSettings.DEFAULT);
            int dense = 0, open = 0;
            for (int x = -144; x <= 144; x += 8) {
                for (int z = -144; z <= 144; z += 8) {
                    var c = engine.column(site[1] + x, site[2] + z);
                    if (c.biome != BiomeCatalog.index("willow_swamp") || c.dryBed || c.height >= engine.sea - 1) continue;
                    if (c.height >= engine.sea - 6 && c.grove > 0.5) dense++;
                    if (c.grove < 0.08) open++;
                }
            }
            helper.assertTrue(dense > 20 && open > 20, "Missing flooded groves or open water on seed " + site[0]
                    + " (grove samples " + dense + ", open samples " + open + ")");
        }
        helper.succeed();
    }

    @GameTest(template = "altum_empty", timeoutTicks = 1200)
    public static void continuousBeach(GameTestHelper helper) {
        var engine = TerrainEngine.get(EngineSeed.ofWorldSeed(4940237793317233649L), AltumSettings.DEFAULT);
        // The beach by the wreck used to jump from +1.3 to -2.5 in a single sample.
        int x = -5208;
        double previous = engine.column(x, 5984).height;
        int shallow = 0;
        for (int z = 5985; z <= 6065; z++) {
            double h = engine.column(x, z).height;
            helper.assertTrue(Math.abs(h - previous) < 1.0, "Abrupt beach at z=" + z);
            if (h < engine.sea - 1 && h >= engine.sea - 3) shallow++;
            previous = h;
        }
        helper.assertTrue(shallow >= 5, "Shallows missing at the beach by the wreck");
        helper.succeed();
    }

    @GameTest(template = "altum_empty", timeoutTicks = 1200)
    public static void riverBanks(GameTestHelper helper) {
        var engine = TerrainEngine.get(EngineSeed.ofWorldSeed(4940237793317233649L), AltumSettings.DEFAULT);
        // The west bank used to follow x + 1.14 z = 62838 for 1.4 km to within two blocks.
        // Walk from open water toward land, so backwaters do not count as a bend in the main channel.
        double low = Double.POSITIVE_INFINITY, high = Double.NEGATIVE_INFINITY;
        int pools = 0;
        for (int z = 26960; z <= 27877; z += 16) {
            int axis = (int) Math.round(62840 - 1.14 * z);
            int x = axis + 64;
            helper.assertTrue(engine.column(x, z).river, "Missing main river at z=" + z);
            while (x > axis - 64 && engine.column(x, z).height < engine.sea - 1) x--;
            helper.assertTrue(x > axis - 64, "No dry bank at z=" + z);
            double step = engine.column(x, z).height - engine.column(x + 1, z).height;
            helper.assertTrue(step < 1, "River ledge at z=" + z + ", step=" + step);
            low = Math.min(low, x - axis);
            high = Math.max(high, x - axis);
            for (int i = 4; i <= 46; i++) {
                var c = engine.column(x - i, z);
                if (c.river && c.height < engine.sea - 1.5) {
                    pools++;
                    break;
                }
            }
        }
        helper.assertTrue(high - low > 14, "Straight river margin");
        helper.assertTrue(pools >= 2 && pools < 35, "Missing or continuous floodplain channel: " + pools);
        var flat = engine.column(31522, 27459);
        helper.assertTrue(flat.height >= engine.sea - 1 && !BiomeCatalog.get(flat.biome).path().endsWith("ocean"),
                "Dry floodplain classified as ocean");

        // The inside changes sides between these two turns of a swamp stream.
        for (int[] turn : new int[][]{{1218, -11228, -11204}, {1298, -11220, -11246}}) {
            var inner = engine.column(turn[1], turn[0]);
            var outer = engine.column(turn[2], turn[0]);
            helper.assertTrue(inner.height >= engine.sea - 1 && inner.height + 0.6 < outer.height,
                    "Lost the inner bar at z=" + turn[0]);
        }
        var dry = TerrainEngine.get(EngineSeed.ofWorldSeed(8675309), AltumSettings.DEFAULT);
        for (int[] site : new int[][]{{-3429, 5799}, {-4385, 5707}}) {
            var bank = dry.column(site[0], site[1]);
            helper.assertTrue(bank.dryBed && !bank.river && bank.biome == BiomeCatalog.index("dry_riverbed"),
                    "Dry margin classified as water at " + site[0] + ", " + site[1]);
        }
        helper.succeed();
    }

    /** Alpha6 uses an upper bound and the cell's cached density. Compare with an unbounded
     * NoiseChunk using the ordinary material rules, including water ticks and structure probes. */
    @GameTest(template = "altum_empty", timeoutTicks = 2400)
    public static void optimizedNoiseMatchesFullRange(GameTestHelper helper) {
        var registry = helper.getLevel().registryAccess();
        var generator = (AltumChunkGenerator) registry.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(RuntimeWorldgen.PRESET)
                .overworld().orElseThrow().generator();
        var holder = generator.generatorSettings();
        var settings = holder.value();
        var reference = new net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator(generator.getBiomeSource(), holder);
        var world = registry.registryOrThrow(ModRegistries.WORLD_SETTINGS).getOrThrow(ModRegistries.ACTIVE_SETTINGS).world();
        var bounds = LevelHeightAccessor.create(world.minY(), world.heightLimit() - world.minY());
        var biomes = registry.registryOrThrow(Registries.BIOME);
        var base = settings.noiseSettings();
        var fluids = DeepNoise.fluids(settings);
        var marker = net.minecraft.world.level.levelgen.DensityFunctions.BeardifierMarker.INSTANCE;
        var block = new BlockPos.MutableBlockPos();
        var positions = new ChunkPos[]{new ChunkPos(336, -467), new ChunkPos(306, -375), new ChunkPos(193, -317),
                new ChunkPos(-157, 511), new ChunkPos(-156, 529), new ChunkPos(84, -263), new ChunkPos(-165, 8),
                new ChunkPos(723, -841), new ChunkPos(389, 685), new ChunkPos(-657, -480), new ChunkPos(-1, -1)};
        for (long seed : new long[]{42L, -86429L}) {
            var random = RandomState.create(settings, registry.lookupOrThrow(Registries.NOISE), seed);
            var engine = AltumChunkGenerator.engine(random);
            for (var pos : positions) {
                var full = new ProtoChunk(pos, UpgradeData.EMPTY, bounds, biomes, null);
                var fast = new ProtoChunk(pos, UpgradeData.EMPTY, bounds, biomes, null);
                int from = base.minY();
                int top = from + base.height();
                int to = Math.min(top, AltumChunkGenerator.solidTop(engine, pos, null, random, settings));
                var vanilla = new net.minecraft.world.level.levelgen.NoiseChunk(16 / base.getCellWidth(), random,
                        pos.getMinBlockX(), pos.getMinBlockZ(), base, marker, settings, fluids, Blender.empty());
                var slices = (me.nyxia.altum.worldgen.deferred.LazySlices) vanilla;
                if (me.nyxia.altum.config.AltumPerformance.fastGeneration() && base.height() / base.getCellHeight() >= 64) {
                    helper.assertTrue(slices.altum$lazySlices(), "Full-height buffers allocated before use");
                }
                DeepNoise.fill(full, vanilla, settings, from, top);
                helper.assertTrue(!slices.altum$lazySlices(), "Missing interpolation buffers");
                var limited = DeepNoise.noiseChunk(fast, random, settings, marker, fluids, Blender.empty(), from, to);
                GeologyFill.apply(engine, full, from, top);
                if (me.nyxia.altum.config.AltumPerformance.fastGeneration()) {
                    helper.assertTrue(DeepNoise.usesCellBlend(limited), "Expected optimized Altum cell blend");
                }
                DeepNoise.fillWithRocks(fast, limited, settings, from, to, engine);
                for (int x = pos.getMinBlockX(); x <= pos.getMaxBlockX(); x++) {
                    for (int z = pos.getMinBlockZ(); z <= pos.getMaxBlockZ(); z++) {
                        for (int y = from; y < top; y++) {
                            block.set(x, y, z);
                            if (full.getBlockState(block) != fast.getBlockState(block)) {
                                helper.fail("Density mismatch at " + block.toShortString() + " seed " + seed);
                                return;
                            }
                        }
                        if ((x & 7) != (z & 7) || (x & 3) != 1) continue;
                        for (var type : new Heightmap.Types[]{Heightmap.Types.OCEAN_FLOOR_WG, Heightmap.Types.WORLD_SURFACE_WG}) {
                            int expected = reference.getBaseHeight(x, z, type, bounds, random);
                            var c = engine.column(x, z);
                            if (type == Heightmap.Types.WORLD_SURFACE_WG) {
                                if (c.lakeLevel != Integer.MIN_VALUE) expected = Math.max(expected, c.lakeLevel + 1);
                                else if (c.height < engine.sea && !c.dryBed) expected = Math.max(expected, engine.sea);
                            }
                            int actual = generator.getBaseHeight(x, z, type, bounds, random);
                            helper.assertTrue(actual == expected, "Height at " + x + "," + z + " seed " + seed
                                    + " " + type + " expected " + expected + " got " + actual);
                        }
                    }
                }
                helper.assertTrue(java.util.Arrays.equals(full.getPostProcessing(), fast.getPostProcessing()),
                        "Fluid ticks at " + pos + " seed " + seed);
            }
        }
        helper.succeed();
    }

    /** Exercise the bed cache across wraparound, negative bins and the far edges of the world. */
    @GameTest(template = "altum_empty")
    public static void foldedBedsMatchPointSamples(GameTestHelper helper) {
        var random = new java.util.SplittableRandom(1061);
        for (long seed : new long[]{42L, 203667L, -86429L}) {
            var geology = new Geology(seed);
            var beds = geology.new Beds();
            for (int i = 0; i < 96; i++) {
                int x = random.nextInt(-29_999_900, 29_999_900);
                int z = random.nextInt(-29_999_900, 29_999_900);
                var columns = new Geology.ColumnData[4];
                for (int j = 0; j < 4; j++) columns[j] = geology.column(x, z + j);
                var prepared = geology.new Beds();
                prepared.prepare(columns);
                for (int y = 1600; y >= 128; y--) {
                    for (int j = 0; j < 4; j++) {
                        var reference = geology.rock(x, y, z + j, columns[j]);
                        if (reference != geology.rock(x, y, z + j, columns[j], beds)
                                || reference != prepared.material(x, y, z + j, columns[j])) {
                            helper.fail("Rock mismatch at " + x + "," + y + "," + (z + j) + " seed " + seed);
                            return;
                        }
                    }
                }
            }
        }
        helper.succeed();
    }

    /** Exercise the surface writer separately from the full-depth path, which also handles lava. */
    @GameTest(template = "altum_empty", timeoutTicks = 2400)
    public static void fastSurfaceAndBiomesMatchReference(GameTestHelper helper) {
        var registry = helper.getLevel().registryAccess();
        var generator = (AltumChunkGenerator) registry.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(RuntimeWorldgen.PRESET)
                .overworld().orElseThrow().generator();
        var holder = generator.generatorSettings();
        var settings = holder.value();
        var source = (AltumBiomeSource) generator.getBiomeSource();
        var vanilla = new net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator(source, holder);
        var world = registry.registryOrThrow(ModRegistries.WORLD_SETTINGS).getOrThrow(ModRegistries.ACTIVE_SETTINGS).world();
        var bounds = LevelHeightAccessor.create(world.minY(), world.heightLimit() - world.minY());
        var biomes = registry.registryOrThrow(Registries.BIOME);
        var base = settings.noiseSettings();
        var marker = net.minecraft.world.level.levelgen.DensityFunctions.BeardifierMarker.INSTANCE;
        var pos = new BlockPos.MutableBlockPos();
        var sites = new ChunkPos[]{new ChunkPos(4089, -1593), new ChunkPos(-165, 8), new ChunkPos(288, -375),
                new ChunkPos(-157, 511), new ChunkPos(723, -841), new ChunkPos(-657, -480), new ChunkPos(-1, -1)};
        int checkedSurfaces = 0;
        for (long seed : new long[]{42L, 203667L}) {
            var random = RandomState.create(settings, registry.lookupOrThrow(Registries.NOISE), seed);
            var engine = AltumChunkGenerator.engine(random);
            for (var site : sites) {
                var expected = new ProtoChunk(site, UpgradeData.EMPTY, bounds, biomes, null);
                var actual = new ProtoChunk(site, UpgradeData.EMPTY, bounds, biomes, null);
                expected.fillBiomesFromNoise(source, random.sampler());
                source.fill(actual, engine, biomes);
                for (int i = 0; i < actual.getSectionsCount(); i++) {
                    var a = expected.getSection(i);
                    var b = actual.getSection(i);
                    for (int q = 0; q < 64; q++) {
                        int x = q & 3, z = (q >> 2) & 3, y = q >> 4;
                        if (a.getNoiseBiome(x, y, z) != b.getNoiseBiome(x, y, z)) {
                            helper.fail("Quart biome changed at " + site + " section " + i + " seed " + seed);
                            return;
                        }
                    }
                }
                int from = Math.max(64, me.nyxia.altum.worldgen.deferred.DeferredDepth.deferTop(engine, site));
                int to = Math.min(base.minY() + base.height(), AltumChunkGenerator.solidTop(engine, site, null, random, settings));
                var reference = DeepNoise.noiseChunk(expected, random, settings, marker, DeepNoise.fluids(settings), Blender.empty(), from, to);
                var optimized = DeepNoise.noiseChunk(actual, random, settings, marker, DeepNoise.fluids(settings), Blender.empty(), from, to);
                DeepNoise.fill(expected, reference, settings, from, to);
                GeologyFill.apply(engine, expected, from, to);
                DeepNoise.fillWithRocks(actual, optimized, settings, from, to, engine);
                for (int dx = 0; dx < 16; dx++) for (int dz = 0; dz < 16; dz++) {
                    for (int y = from; y < to; y++) {
                        pos.set(site.getBlockX(dx), y, site.getBlockZ(dz));
                        if (expected.getBlockState(pos) != actual.getBlockState(pos)) {
                            helper.fail("Rock pass changed at " + pos.toShortString() + " seed " + seed);
                            return;
                        }
                    }
                    for (var type : new Heightmap.Types[]{Heightmap.Types.OCEAN_FLOOR_WG, Heightmap.Types.WORLD_SURFACE_WG}) {
                        helper.assertTrue(expected.getHeight(type, dx, dz) == actual.getHeight(type, dx, dz), "Heightmap " + type + " at " + site);
                    }
                }
                for (int i = actual.getSectionIndex(from); i <= actual.getSectionIndex(to - 1); i++) {
                    var a = expected.getSection(i);
                    var b = actual.getSection(i);
                    helper.assertTrue(a.nonEmptyBlockCount == b.nonEmptyBlockCount && a.tickingBlockCount == b.tickingBlockCount
                            && a.tickingFluidCount == b.tickingFluidCount, "Section counts at " + site + " index " + i);
                }
                helper.assertTrue(java.util.Arrays.equals(expected.getPostProcessing(), actual.getPostProcessing()),
                        "Fluid ticks at " + site + " seed " + seed);
                // Supply the same quart source on both sides, without a WorldGenRegion,
                // to force the original SurfaceSystem loop on the reference side.
                var context = new net.minecraft.world.level.levelgen.WorldGenerationContext(generator, bounds);
                var manager = new net.minecraft.world.level.biome.BiomeManager(
                        (qx, qy, qz) -> source.getNoiseBiome(qx, qy, qz, random.sampler()), seed);
                var rules = settings.surfaceRule();
                helper.assertTrue(SurfaceBand.supported(rules, from, context), "Surface rules outside the expected band");
                boolean extension = false;
                for (int dx = 0; dx < 16; dx++) for (int dz = 0; dz < 16; dz++) {
                    int y = expected.getHeight(Heightmap.Types.WORLD_SURFACE_WG, dx, dz) + 1;
                    var biome = manager.getBiome(pos.set(site.getBlockX(dx), y, site.getBlockZ(dz)));
                    switch (biome.unwrapKey().orElseThrow().location().getPath()) {
                        case "eroded_badlands", "frozen_ocean", "deep_frozen_ocean" -> extension = true;
                    }
                }
                if (!extension) {
                    checkedSurfaces++;
                    me.nyxia.altum.worldgen.deferred.DeferredDepth.placeholder(expected, from);
                    me.nyxia.altum.worldgen.deferred.DeferredDepth.placeholder(actual, from);
                    random.surfaceSystem().buildSurface(random, manager, biomes, false, context, expected, reference, rules);
                    SurfaceBand.apply(random.surfaceSystem(), random, manager::getBiome, biomes, context, actual,
                            optimized, rules, settings.defaultBlock());
                    for (int dx = 0; dx < 16; dx++) for (int dz = 0; dz < 16; dz++) {
                        for (int y = from - 1; y <= to; y++) {
                            pos.set(site.getBlockX(dx), y, site.getBlockZ(dz));
                            if (expected.getBlockState(pos) != actual.getBlockState(pos)) {
                                helper.fail("Surface rule changed at " + pos.toShortString() + " seed " + seed);
                                return;
                            }
                        }
                    }
                    helper.assertTrue(java.util.Arrays.equals(expected.getPostProcessing(), actual.getPostProcessing()),
                            "Surface fluid ticks at " + site + " seed " + seed);
                }
                int x = site.getBlockX(3), z = site.getBlockZ(10);
                var full = vanilla.getBaseColumn(x, z, bounds, random);
                var sliced = new me.nyxia.altum.worldgen.deferred.StructureColumn(x, z, random, settings, base.height());
                for (int y = base.minY() + base.height(); y >= base.minY() - 1; y--) {
                    if (sliced.getBlock(y) != full.getBlock(y)) {
                        helper.fail("Structure column at " + x + "," + y + "," + z + " seed " + seed);
                        return;
                    }
                }
                var replacement = net.minecraft.world.level.block.Blocks.GOLD_BLOCK.defaultBlockState();
                sliced.setBlock(0, replacement);
                helper.assertTrue(sliced.getBlock(0) == replacement && full.getBlock(0) != replacement, "Column edits must be local");
            }
        }
        helper.assertTrue(checkedSurfaces >= sites.length, "Too few surface comparisons ran");
        helper.succeed();
    }

    /** Check both disk and pending storage, including a region boundary at negative X. */
    @GameTest(template = "altum_empty")
    public static void blendingDetectsOldAndQueuedChunks(GameTestHelper helper) throws java.io.IOException {
        var info = new RegionStorageInfo("altum_test", net.minecraft.world.level.Level.OVERWORLD, "chunk");
        var dir = Files.createTempDirectory(java.nio.file.Path.of("."), "altum-blending-");
        var old = new ChunkPos(-1, 0);
        var modern = new ChunkPos(0, 0);
        var blending = new ChunkPos(1, 0);
        try {
            try (var writer = new IOWorker(info, dir, false) {}) {
                var chunk = new CompoundTag();
                chunk.putInt("DataVersion", 3000);
                writer.store(old, chunk).join();
                var current = new CompoundTag();
                current.putInt("DataVersion", 3955);
                writer.store(modern, current).join();
                writer.synchronize(true).join();
            }
            try (var reader = new IOWorker(info, dir, false) {}) {
                var mixed = new CompoundTag();
                mixed.putInt("DataVersion", 3955);
                mixed.put("blending_data", new CompoundTag());
                var pending = reader.store(blending, mixed);
                helper.assertTrue(reader.isOldChunkAround(blending, 0), "Pending blending tag was missed");
                helper.assertTrue(!reader.isOldChunkAround(modern, 0), "New chunk classified as old");
                helper.assertTrue(reader.isOldChunkAround(old, 0), "Old chunk at negative X was missed");
                helper.assertTrue(reader.isOldChunkAround(new ChunkPos(-2, 1), 1), "Old chunk at edge of radius was missed");
                helper.assertTrue(!reader.isOldChunkAround(new ChunkPos(32, 0), 0), "Empty region classified as old");
                pending.join();
                reader.synchronize(true).join();
            }
        } finally {
            for (int rx = -1; rx <= 1; rx++) Files.deleteIfExists(dir.resolve("r." + rx + ".0.mca"));
            Files.deleteIfExists(dir);
        }
        helper.succeed();
    }

    @GameTest(template = "altum_empty")
    public static void spatialCachesKeepNeighbours(GameTestHelper helper) {
        var cache = new TerrainEngine.SharedCache<Integer>(32, 32, 2);
        // These two lake cells previously mapped to the same bucket on every probe in the taiga.
        cache.put(3, -4, 17);
        cache.put(3, -3, null);
        cache.put(3, -4, 1, 21);
        helper.assertTrue(cache.get(3, -4).value() == 17 && cache.get(3, -3).value() == null
                && cache.get(3, -4, 1).value() == 21, "Adjacent sites or layers evicted each other");
        cache.put(3 + 32, -4, 6);
        helper.assertTrue(cache.get(3, -4) == null && cache.get(3, -4, 1).value() == 21, "Stale coordinate hit");
        helper.succeed();
    }

    /** The preview starts from a Minecraft seed. Verify the isolated engine against the live noise router. */
    @GameTest(template = "altum_empty", timeoutTicks = 600)
    public static void seedPreviewMatchesGenerator(GameTestHelper helper) {
        var registry = helper.getLevel().registryAccess();
        var settings = registry.registryOrThrow(ModRegistries.WORLD_SETTINGS).getOrThrow(ModRegistries.ACTIVE_SETTINGS);
        var noise = registry.registryOrThrow(Registries.NOISE_SETTINGS).getOrThrow(RuntimeWorldgen.SETTINGS);
        for (long seed : new long[]{42L, -9223372036854775807L, 203667L}) {
            var state = RandomState.create(noise, registry.lookupOrThrow(Registries.NOISE), seed);
            var real = AltumChunkGenerator.engine(state);
            var preview = TerrainEngine.preview(seed, settings);
            helper.assertTrue(real != preview, "Preview shares live caches");
            for (int i = -63; i <= 63; i++) {
                int x = i * 271, z = (i * 197 + 92) % 7541;
                var point = preview.samplePreview(x, z);
                var actual = real.column(x, z);
                helper.assertTrue(point.biome == actual.biome && point.height == actual.height
                                && point.temperature == actual.temperature && point.humidity == actual.humidity
                                && point.lakeLevel == actual.lakeLevel && point.tunnelKind == actual.tunnelKind,
                        "Seed map mismatch at " + x + " " + z + " seed " + seed);
            }
            helper.assertTrue(real.findSpawn().equals(preview.findSpawn()), "Spawn estimate for " + seed);
        }
        helper.succeed();
    }

    private static void await(GameTestHelper helper, java.util.concurrent.CompletableFuture<?> future) {
        // Noise generation asks the test level for structure-reference chunks, which only the server thread can
        // provide. MinecraftServer#managedBlock stops polling chunk tasks once the tick is over budget, so pump the
        // chunk source explicitly instead of a plain join.
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(60);
        var server = helper.getLevel().getServer();
        while (!future.isDone() && System.nanoTime() < deadline) {
            boolean worked = helper.getLevel().getChunkSource().pollTask();
            worked |= server.pollTask();
            if (!worked) java.util.concurrent.locks.LockSupport.parkNanos(200_000);
        }
        helper.assertTrue(future.isDone(), "World generation exceeded 60 seconds");
        future.join();
    }

}
