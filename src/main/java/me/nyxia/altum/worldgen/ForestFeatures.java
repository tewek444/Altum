package me.nyxia.altum.worldgen;

import me.nyxia.altum.worldgen.noise.Hash;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.features.TreeFeatures;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import net.minecraft.world.level.levelgen.feature.configurations.FeatureConfiguration;

/** Rules for the crowns that are actually placed, including the surface pass used by distant terrain. */
public final class ForestFeatures {
    private ForestFeatures() {}

    private enum Stand { OAK, DARK, BIRCH, SPRUCE, CHERRY, OTHER }

    private static Stand stand(int biome) {
        return switch (BiomeCatalog.get(biome).path()) {
            case "forest", "flower_forest" -> Stand.OAK;
            case "dark_forest" -> Stand.DARK;
            case "birch_forest", "old_growth_birch_forest" -> Stand.BIRCH;
            case "taiga", "old_growth_spruce_taiga", "old_growth_pine_taiga" -> Stand.SPRUCE;
            case "cherry_grove" -> Stand.CHERRY;
            default -> Stand.OTHER;
        };
    }

    private static boolean giantMushroom(Feature<?> feature) {
        return feature == Feature.HUGE_RED_MUSHROOM || feature == Feature.HUGE_BROWN_MUSHROOM;
    }

    public static boolean handles(Feature<?> feature) {
        return feature instanceof TreeFeature || giantMushroom(feature)
                || feature == Feature.FLOWER || feature == Feature.NO_BONEMEAL_FLOWER;
    }

    /** Null leaves the original placement unchanged. All decisions use position hashes, never the feature's RNG. */
    public static Boolean decorate(TerrainEngine engine, ConfiguredFeature<?, ?> configured, WorldGenLevel level,
                                   ChunkGenerator generator, RandomSource random, BlockPos pos) {
        int x = pos.getX(), z = pos.getZ();
        var column = engine.column(x, z);
        var feature = configured.feature();
        boolean surface = Math.abs(column.height - pos.getY()) < 12 && !column.river && column.tunnelKind == 0
                && column.riverBank <= 0.12 && column.lakeLevel == Integer.MIN_VALUE;
        long key = Hash.cell(engine.seed, x, z, pos.getY() + 6151);
        double keep = 0.2 + 0.8 * column.edge;
        if (giantMushroom(feature)) {
            if (!surface || stand(column.biome) != Stand.DARK) return null;
            // Pockets in the humid understory, away from exposed rock and open meadow margins.
            double dx = engine.column(x + 6, z).height - engine.column(x - 6, z).height;
            double dz = engine.column(x, z + 6).height - engine.column(x, z - 6).height;
            double flat = Math.clamp(1.3 - (dx * dx + dz * dz) / 58, 0, 1);
            double shade = Math.clamp(0.35 + 1.45 * engine.standPatch(x, z), 0.025, 1);
            keep *= column.woodland * flat * shade;
        } else if (surface && feature instanceof TreeFeature) {
            keep *= column.woodland;
        }
        if (Hash.unit(key, 0) > keep) return false;
        if (surface && feature == Feature.TREE && Hash.unit(key, 1) < 0.60) {
            Stand here = stand(column.biome);
            if (here == Stand.OTHER) return null;
            // Sample one possible donor across a soft, irregular edge. No reads from adjacent chunks.
            double radius = 12 + 44 * Hash.unit(key, 2);
            double angle = 2 * Math.PI * Hash.unit(key, 3);
            var donor = engine.column(x + (int) Math.round(radius * Math.cos(angle)),
                    z + (int) Math.round(radius * Math.sin(angle)));
            Stand there = stand(donor.biome);
            if (here == there || there == Stand.OTHER || Math.abs(donor.height - column.height) > 24) return null;
            var registry = level.registryAccess().registryOrThrow(Registries.CONFIGURED_FEATURE);
            var source = registry.getKey(configured);
            if (source == null || !source.getNamespace().equals("minecraft") || !commonTree(source.getPath())) return null;
            ResourceKey<ConfiguredFeature<?, ?>> tree = switch (there) {
                case BIRCH -> TreeFeatures.BIRCH;
                case SPRUCE -> TreeFeatures.SPRUCE;
                case CHERRY -> TreeFeatures.CHERRY;
                case DARK -> TreeFeatures.DARK_OAK;
                default -> TreeFeatures.OAK;
            };
            var replacement = registry.get(tree);
            if (replacement != null && replacement != configured && replacement.feature() == Feature.TREE) {
                return place(replacement, level, generator, random, pos);
            }
        }
        return null;
    }

    private static boolean commonTree(String name) {
        return switch (name) {
            case "oak", "fancy_oak", "birch", "spruce", "pine", "dark_oak", "cherry" -> true;
            default -> false;
        };
    }

    /**
     * A few related trees on the sunny side of the margin. A continuous field decides whether they
     * grow together, while the central sight line across a broad valley stays largely clear.
     */
    static void copses(TerrainEngine engine, WorldGenLevel level, ChunkGenerator generator, ChunkAccess chunk,
                       StructureManager structures) {
        var cp = chunk.getPos();
        long seed = Hash.cell(engine.seed, cp.x, cp.z, 6183);
        for (int i = 0; i < 3; i++) {
            long k = Hash.mix(seed, i);
            int x = cp.getMinBlockX() + (int) (16 * Hash.unit(k, 0));
            int z = cp.getMinBlockZ() + (int) (16 * Hash.unit(k, 1));
            var c = engine.column(x, z);
            boolean oasis = SurfaceMosaic.dryBank(c);
            if (!oasis) {
                if (c.copse == 0 || c.tunnelKind != 0 || c.riverBank > 0 || c.lakeLevel != Integer.MIN_VALUE
                        || c.height < engine.sea + 6 || Math.abs(c.shoreDistance) < 52) continue;
                if (Hash.unit(k, 2) >= c.copse) continue;
            }
            int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x & 15, z & 15);
            if (Math.abs(y - c.height) > 2.5 || y + 18 >= chunk.getMaxBuildHeight()) continue;
            var ground = new BlockPos(x, y, z);
            if (!chunk.getBlockState(ground).is(Blocks.GRASS_BLOCK) || LegacyBlending.nearLegacy(engine, cp)
                    || structures.hasAnyStructureAt(ground) || closeToLava(level, ground)) continue;
            if (oasis && SurfaceMosaic.freshWater(engine, x, y, z, null) < 0.09) continue;
            var trees = level.registryAccess().registryOrThrow(Registries.CONFIGURED_FEATURE);
            var key = oasis ? TreeFeatures.ACACIA : copseTree(engine, c, x, z, k);
            var tree = trees.get(key);
            if (tree != null && tree.feature() == Feature.TREE) {
                tree.place(level, generator, RandomSource.create(k), ground.above());
            }
        }
    }

    /** Continue the nearest stand into a clearing, without consulting the generation state of adjacent chunks. */
    private static ResourceKey<ConfiguredFeature<?, ?>> copseTree(TerrainEngine engine, TerrainEngine.Column field,
                                                                  int x, int z, long key) {
        double angle = 2 * Math.PI * Hash.unit(key, 3);
        double dx = Math.cos(angle), dz = Math.sin(angle);
        for (int r = 22; r <= 50; r += 28) {
            for (int i = 0; i < 4; i++) {
                var donor = engine.column(x + (int) Math.round(r * dx), z + (int) Math.round(r * dz));
                double prev = dx;
                dx = -dz;
                dz = prev;
                if (Math.abs(donor.height - field.height) > 18 || donor.river || donor.tunnelKind != 0
                        || donor.lakeLevel != Integer.MIN_VALUE) continue;
                switch (stand(donor.biome)) {
                    case BIRCH -> { return TreeFeatures.BIRCH; }
                    case SPRUCE -> { return TreeFeatures.SPRUCE; }
                    case CHERRY -> { return TreeFeatures.CHERRY; }
                    case OAK, DARK -> { return TreeFeatures.FANCY_OAK; }
                    default -> { }
                }
            }
        }
        return field.temperature < -0.38 ? TreeFeatures.PINE
                : engine.groundPatch(x, z) > 0.22 ? TreeFeatures.BIRCH : TreeFeatures.FANCY_OAK;
    }

    private static boolean closeToLava(WorldGenLevel level, BlockPos ground) {
        // A surface lava pool can be present by the time vegetation is placed. Search within the
        // same decoration neighbourhood as the crown to keep the new trees out of fire range.
        for (var pos : BlockPos.betweenClosed(ground.offset(-5, -2, -5), ground.offset(5, 1, 5))) {
            if (level.getFluidState(pos).is(FluidTags.LAVA)) return true;
        }
        return false;
    }

    // Invoke the feature once, bypassing a second configured-feature selection at the same origin.
    private static <C extends FeatureConfiguration> boolean place(ConfiguredFeature<C, ?> configured,
            WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos pos) {
        return configured.feature().place(configured.config(), level, generator, random, pos);
    }
}
