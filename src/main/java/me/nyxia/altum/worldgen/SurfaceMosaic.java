package me.nyxia.altum.worldgen;

import me.nyxia.altum.block.ModBlocks;
import me.nyxia.altum.worldgen.noise.Hash;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;

/** Ground cover before features. Sample the engine only, never the state of neighbouring chunks. */
public final class SurfaceMosaic {
    private SurfaceMosaic() {}

    private static final int STEP = 8, RADIUS = 24, SIDE = (16 + 2 * RADIUS) / STEP + 1;
    private static final int SPAN = 2 * RADIUS / STEP;
    private static final int SAND = 1, GRASS = 2, WATER = 4, WOOD = 8, SNOW = 16;
    private static final int DESERT = BiomeCatalog.index("desert");
    private static final int RIVER = BiomeCatalog.index("river");
    private static final int LAKE = BiomeCatalog.index("lake");

    /** Same circular footprint for every chunk. Keep the original accumulation order. */
    private record Kernel(int[] indices, double[] weights, double total) {
        static Kernel at(int dx, int dz) {
            int length = (SPAN + 1) * (SPAN + 1);
            int[] indices = new int[length];
            double[] weights = new double[length];
            int n = 0;
            double sum = 0;
            for (int j = dz / STEP; j <= dz / STEP + SPAN; j++) {
                for (int i = dx / STEP; i <= dx / STEP + SPAN; i++) {
                    int u = i * STEP - RADIUS - dx, v = j * STEP - RADIUS - dz;
                    double f = 1 - (u * u + v * v) / (double) (RADIUS * RADIUS);
                    if (f <= 0) continue;
                    indices[n] = j * SIDE + i;
                    weights[n++] = f;
                    sum += f;
                }
            }
            return new Kernel(java.util.Arrays.copyOf(indices, n), java.util.Arrays.copyOf(weights, n), sum);
        }
    }

    private static final Kernel[] KERNELS = new Kernel[256];
    static {
        for (int i = 0; i < 256; i++) KERNELS[i] = Kernel.at(i & 15, i >> 4);
    }

    private static int kind(TerrainEngine engine, TerrainEngine.Column c) {
        if (!c.dryBed && c.height < Math.max(engine.sea, c.lakeLevel)) return WATER;
        return switch (BiomeCatalog.get(c.biome).path()) {
            case "desert", "beach", "stony_shore" -> SAND;
            case "grove", "snowy_slopes", "snowy_taiga", "frozen_peaks", "jagged_peaks" -> SNOW;
            case "forest", "birch_forest", "old_growth_birch_forest", "dark_forest", "flower_forest", "cherry_grove",
                    "jungle", "sparse_jungle", "bamboo_jungle", "taiga", "old_growth_pine_taiga",
                    "old_growth_spruce_taiga" -> GRASS | WOOD;
            case "plains", "sunflower_plains", "savanna", "savanna_plateau", "meadow", "windswept_savanna" -> GRASS;
            default -> 0;
        };
    }

    private static boolean boulder(TerrainEngine engine, ChunkAccess chunk, BlockPos.MutableBlockPos pos,
                                    int x, int y, int z, double rock) {
        int i = Math.floorDiv(x, 12), j = Math.floorDiv(z, 12);
        long key = Hash.cell(engine.seed, i, j, 5210);
        if (Hash.unit(key, 0) > rock * 0.55) return false;
        int cx = i * 12 + 3 + (int) (6 * Hash.unit(key, 1));
        int cz = j * 12 + 3 + (int) (6 * Hash.unit(key, 2));
        double r = 1.3 + 1.6 * Hash.unit(key, 3);
        double cap = r * r - (x - cx) * (x - cx) - 1.3 * (z - cz) * (z - cz);
        if (cap <= 0) return false;
        int top = (int) Math.floor(engine.column(cx, cz).height + 0.85 * Math.sqrt(cap));
        if (top < y || top > y + 3 || top >= chunk.getMaxBuildHeight()) return false;
        var block = Hash.unit(key, 4) < 0.45 ? Blocks.ANDESITE : Blocks.STONE;
        for (int k = y; k <= top; k++) {
            if (k > y && !chunk.getBlockState(pos.set(x, k, z)).isAir()) break;
            chunk.setBlockState(pos, block.defaultBlockState(), false);
        }
        return true;
    }

    /** Dress the actual surface, including the first submerged block. All reads stay in this column. */
    private static void riverBank(TerrainEngine engine, TerrainEngine.Column col, ChunkAccess chunk,
                                  BlockPos.MutableBlockPos pos, int x, int y, int z, boolean submerged) {
        int rise = y - engine.sea + 1;
        if (rise < -1 || rise > 5 || Math.abs(y - col.height) > 4) return;
        var old = chunk.getBlockState(pos.set(x, y, z));
        if (!old.is(Blocks.GRASS_BLOCK) && !old.is(Blocks.SAND) && !old.is(Blocks.GRAVEL)
                && !old.is(Blocks.DIRT) && !old.is(Blocks.STONE) && !old.is(Blocks.MUD)
                && !old.is(Blocks.CLAY) && !old.is(Blocks.PODZOL)) return;
        double patch = engine.groundPatch(x, z);
        double cover = col.riverBank * (1 - 0.15 * Math.max(0, rise));
        if (cover + 0.3 * patch < 0.36) return;
        String biome = BiomeCatalog.get(col.biome).path();
        boolean marsh = col.swamp > 0.2 || biome.endsWith("swamp");
        boolean jungle = biome.endsWith("jungle");
        boolean taiga = biome.endsWith("taiga");
        boolean beach = biome.endsWith("beach") || biome.equals("desert");
        boolean humid = marsh || jungle || (!beach && col.humidity > 0.43);
        boolean rocky = col.mountain > 0.22 || taiga || col.temperature < -0.5;
        boolean bar = col.riverBend * 0.48 - patch > 0.23 && rise <= 2;
        boolean cut = col.riverBend < -0.38 || col.bankErosion > 0.52;
        long seed = Hash.cell(engine.seed, x, z, 5240);
        Block soil = old.getBlock();
        if (marsh && patch > -0.12 && rise < 2) {
            soil = submerged && patch > 0.37 ? Blocks.CLAY : Blocks.MUD;
        } else if (bar && !cut) {
            soil = rocky ? Blocks.GRAVEL : Blocks.SAND;
        } else if (beach) {
            soil = patch > (cut ? 0.12 : 0.37) ? Blocks.GRAVEL : Blocks.SAND;
        } else if (rocky && (cut || patch > 0.2)) {
            if (!submerged && rise >= 0 && boulder(engine, chunk, pos, x, y, z, 0.56)) return;
            soil = patch > 0.36 || col.mountain > 0.36 ? Blocks.STONE : Blocks.GRAVEL;
        } else if (taiga && rise >= 0 && patch < -0.1) {
            soil = Blocks.PODZOL;
        } else if (humid && patch > 0.18 && rise < 2 && !cut) {
            soil = jungle && rise > 0 ? Blocks.ROOTED_DIRT : Blocks.MUD;
        } else if (cut && rise <= 2) {
            soil = patch > 0.04 ? Blocks.GRAVEL : Blocks.COARSE_DIRT;
        } else if (submerged && old.is(Blocks.GRASS_BLOCK)) {
            soil = Blocks.DIRT;
        }
        if (soil != old.getBlock()) {
            if ((soil == Blocks.SAND || soil == Blocks.GRAVEL) && !chunk.getBlockState(pos.below()).isSolid()) return;
            chunk.setBlockState(pos, soil.defaultBlockState(), false);
        }
        if (col.temperature < -0.34 || y + 2 >= chunk.getMaxBuildHeight()) return;
        double pick = Hash.unit(seed, 0);
        if (humid && rise <= 0 && patch > 0.12 && pick < (marsh ? 0.32 : 0.17)
                && (soil == Blocks.MUD || soil == Blocks.CLAY || soil == Blocks.GRASS_BLOCK)
                && chunk.getBlockState(pos.above(2)).isAir()
                && (submerged || chunk.getBlockState(pos.above()).isAir())) {
            var reed = (Hash.unit(seed, 1) < 0.72 ? ModBlocks.REED : ModBlocks.CATTAIL).get().defaultBlockState();
            chunk.setBlockState(pos.above(), reed.setValue(BlockStateProperties.WATERLOGGED, submerged), false);
            chunk.setBlockState(pos.above(2), reed.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER), false);
        } else if (!submerged && (soil == Blocks.GRASS_BLOCK || soil == Blocks.PODZOL || soil == Blocks.ROOTED_DIRT)
                && pick < (humid ? 0.30 : 0.14) * cover && chunk.getBlockState(pos.above()).isAir()) {
            Block plant = taiga || humid ? Blocks.FERN
                    : biome.endsWith("plains") && patch > 0.22 ? Blocks.OXEYE_DAISY : Blocks.SHORT_GRASS;
            chunk.setBlockState(pos.above(), plant.defaultBlockState(), false);
        }
    }

    // Interpolate the gradient of the same 8-block grid on either side of every chunk seam.
    private static double gradient(double[] heights, int cell, int step, double u, double v) {
        double a = heights[cell + step] - heights[cell - step];
        double b = heights[cell + 1 + step] - heights[cell + 1 - step];
        double c = heights[cell + SIDE + step] - heights[cell + SIDE - step];
        double d = heights[cell + SIDE + 1 + step] - heights[cell + SIDE + 1 - step];
        return ((a + u * (b - a)) * (1 - v) + (c + u * (d - c)) * v) / (2 * STEP);
    }

    private static double slope(double[] heights, int dx, int dz) {
        int cell = (RADIUS + dz) / STEP * SIDE + (RADIUS + dx) / STEP;
        double u = (dx % STEP) / (double) STEP, v = (dz % STEP) / (double) STEP;
        double sx = gradient(heights, cell, 1, u, v);
        double sz = gradient(heights, cell, SIDE, u, v);
        return Math.sqrt(sx * sx + sz * sz);
    }

    /** A lake or an open, wet channel. An estuary, a drained bed and a river in a tunnel do not qualify. */
    private static int freshLevel(TerrainEngine engine, TerrainEngine.Column c) {
        if (c.dryBed || c.dryRiver || c.tunnelKind != 0
                || (c.biome != LAKE && (!c.river || c.biome != RIVER)) || c.land <= 0.025) return Integer.MIN_VALUE;
        int level = Math.max(engine.sea, c.lakeLevel);
        return c.height < level - 0.5 ? level : Integer.MIN_VALUE;
    }

    static boolean dryBank(TerrainEngine.Column c) {
        return c.biome == DESERT && !c.river && !c.dryBed && !c.dryRiver && c.tunnelKind == 0
                && c.lakeLevel == Integer.MIN_VALUE && c.land > 0.025
                && c.bankErosion < 0.48 && Math.abs(c.shoreDistance) > 48;
    }

    // Both passes sample the same world-aligned grid. During the surface pass it is already cached.
    // For the few potential trees on grass, query the engine directly, never the neighbouring chunks.
    static double freshWater(TerrainEngine engine, int x, int y, int z, int[] levels) {
        int dx = x & 15, dz = z & 15;
        double water = 0;
        var kernel = KERNELS[dx + (dz << 4)];
        for (int i = 0; i < kernel.indices.length; i++) {
            int index = kernel.indices[i];
            int level = levels == null ? freshLevel(engine, engine.column(x - dx + (index % SIDE) * STEP - RADIUS,
                    z - dz + (index / SIDE) * STEP - RADIUS)) : levels[index];
            if (level > y || level < y - 8) continue;
            water += kernel.weights[i] * (1 - (y - level) / 9.0);
        }
        return Math.min(1, water / 3.5);
    }

    private static boolean fertileSand(TerrainEngine engine, ChunkAccess chunk, BlockPos.MutableBlockPos pos,
                                        int x, int y, int z, double grade, int[] levels) {
        if (grade >= 0.48 || y < engine.sea || y + 1 >= chunk.getMaxBuildHeight()) return false;
        var c = engine.column(x, z);
        if (!dryBank(c) || Math.abs(c.height - y) > 2.5) return false;
        double water = freshWater(engine, x, y, z, levels);
        if (water <= 0.015) return false;
        double patch = engine.groundPatch(x, z);
        double life = 0.54 * engine.standPatch(x, z) + 0.24 * patch + 0.40 * engine.landCover.grovePatch(x, z)
                + 0.47 * water - 0.27 * grade;
        if (life < 0.14 || !chunk.getBlockState(pos.below()).isSolid()) return false;
        Block soil = life < 0.24 ? Blocks.COARSE_DIRT : Blocks.GRASS_BLOCK;
        chunk.setBlockState(pos, soil.defaultBlockState(), false);
        if (soil == Blocks.GRASS_BLOCK && chunk.getBlockState(pos.above()).isAir()
                && Hash.unit(Hash.cell(engine.seed, x, z, 6489), 0) < Math.min(0.55, life * 0.63)) {
            Block plant = water > 0.55 && patch > 0.06 ? Blocks.FERN : Blocks.SHORT_GRASS;
            chunk.setBlockState(pos.above(), plant.defaultBlockState(), false);
        }
        return true;
    }

    /** Keep the silhouette. Replace the soil of steep faces, including the dirt behind the grass lip. */
    private static void outcrop(TerrainEngine engine, ChunkAccess chunk, BlockPos.MutableBlockPos pos,
                                int x, int y, int z, double stand, double patch) {
        var rock = GeologyFill.state(engine.geology.outcrop(x, y, z, stand, patch));
        for (int k = y; k >= y - 3 && k >= chunk.getMinBuildHeight(); k--) {
            var state = chunk.getBlockState(pos.set(x, k, z));
            if (!state.is(Blocks.GRASS_BLOCK) && !state.is(Blocks.DIRT) && !state.is(Blocks.STONE)
                    && !state.is(Blocks.SNOW_BLOCK) && !state.is(Blocks.POWDER_SNOW)) break;
            chunk.setBlockState(pos, rock, false);
        }
    }

    /** A sunlit forest floor. Ferns colonise the shaded lip, with grass and flower beds in the clearing. */
    private static boolean glade(TerrainEngine engine, TerrainEngine.Column c, ChunkAccess chunk,
                                 BlockPos.MutableBlockPos pos, int x, int y, int z, double grade) {
        if (c.glade < 0.18 || grade >= 0.48 || c.riverBank > 0 || c.tunnelKind != 0
                || c.lakeLevel != Integer.MIN_VALUE || Math.abs(c.height - y) > 3
                || y < engine.sea + 5 || y + 1 >= chunk.getMaxBuildHeight()) return false;
        double patch = engine.groundPatch(x, z);
        double light = c.glade + 0.3 * patch - 0.4 * grade;
        if (light < 0.38) return false;
        boolean bright = light > 0.66;
        if (bright && !chunk.getBlockState(pos).is(Blocks.GRASS_BLOCK)) {
            chunk.setBlockState(pos, Blocks.GRASS_BLOCK.defaultBlockState(), false);
        }
        double chance = Hash.unit(Hash.cell(engine.seed, x, z, 6263), 0);
        if (chance < 0.33 && chunk.getBlockState(pos.above()).isAir()) {
            Block plant = bright ? Blocks.SHORT_GRASS : Blocks.FERN;
            if (bright && patch > 0.18 && chance < 0.13) {
                boolean taiga = BiomeCatalog.get(c.biome).path().endsWith("taiga");
                plant = taiga ? Blocks.OXEYE_DAISY : Blocks.AZURE_BLUET;
            }
            chunk.setBlockState(pos.above(), plant.defaultBlockState(), false);
        }
        return true;
    }

    /** Connected beds of a single ground cover, with the largest changes between shade and clearings. */
    private static void understory(TerrainEngine engine, TerrainEngine.Column col, ChunkAccess chunk,
                                  BlockPos.MutableBlockPos pos, int x, int y, int z,
                                  boolean wood, double grade, double patch, long hash) {
        double stand = engine.standPatch(x, z);
        String path = BiomeCatalog.get(col.biome).path();
        boolean dark = path.equals("dark_forest");
        boolean taiga = path.endsWith("taiga");
        boolean jungle = path.endsWith("jungle");
        boolean birch = path.endsWith("birch_forest");
        double bed = 0.66 * patch + 0.48 * stand;
        double shade = col.woodland * col.edge;
        Block ground = Blocks.GRASS_BLOCK;
        if (wood && !path.equals("cherry_grove")) {
            double litter = bed + 0.21 * shade;
            if ((dark || jungle) && litter > 0.50) ground = Blocks.MOSS_BLOCK;
            else if (jungle && litter > 0.36) ground = Blocks.ROOTED_DIRT;
            else if ((dark && litter > 0.30) || (taiga && litter > 0.26) || (!birch && litter > 0.56))
                ground = Blocks.PODZOL;
            if (ground != Blocks.GRASS_BLOCK) chunk.setBlockState(pos.set(x, y, z), ground.defaultBlockState(), false);
        }
        if (y + 1 >= chunk.getMaxBuildHeight() || !chunk.getBlockState(pos.set(x, y + 1, z)).isAir()) return;
        double chance = Hash.unit(hash, 2);
        boolean lawn = path.equals("meadow") || path.equals("plains") || (birch && shade < 0.74);
        Block plant = null;
        if (ground == Blocks.MOSS_BLOCK && chance < 0.34) {
            plant = chance < 0.18 ? Blocks.MOSS_CARPET : Blocks.FERN;
        } else if (lawn && grade < 0.39 && bed < -0.38 && chance < 0.19 && ground == Blocks.GRASS_BLOCK) {
            plant = stand < -0.37 ? Blocks.CORNFLOWER : Blocks.OXEYE_DAISY;
        } else if ((dark || jungle || taiga) && bed < -0.14 && chance < (jungle ? 0.32 : 0.24)) {
            plant = Blocks.FERN;
        } else if (col.temperature > -0.5 && patch < -0.12 && chance < 0.12 + 0.15 * col.fringe) {
            plant = Blocks.SHORT_GRASS;
        }
        if (plant != null) chunk.setBlockState(pos, plant.defaultBlockState(), false);
    }

    public static void apply(TerrainEngine engine, ChunkAccess chunk) {
        if (LegacyBlending.nearLegacy(engine, chunk.getPos())) return;
        int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ();
        int[] nearby = new int[SIDE * SIDE];
        double[] heights = new double[SIDE * SIDE];
        int[] fresh = null;
        int all = 0;
        boolean banks = false;
        for (int j = 0; j < SIDE; j++) for (int i = 0; i < SIDE; i++) {
            var c = engine.column(x0 + STEP * i - RADIUS, z0 + STEP * j - RADIUS);
            banks |= c.riverBank > 0;
            heights[j * SIDE + i] = c.height;
            int level = freshLevel(engine, c);
            if (level != Integer.MIN_VALUE) {
                if (fresh == null) {
                    fresh = new int[SIDE * SIDE];
                    java.util.Arrays.fill(fresh, Integer.MIN_VALUE);
                }
                fresh[j * SIDE + i] = level;
            }
            all |= nearby[j * SIDE + i] = kind(engine, c);
        }
        if (!banks && (all & (GRASS | SAND | SNOW)) == 0) return;
        var pos = new BlockPos.MutableBlockPos();
        for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
            int x = x0 + dx, z = z0 + dz;
            int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, dx, dz);
            var state = chunk.getBlockState(pos.set(x, y, z));
            if (fresh != null && state.is(Blocks.SAND)
                    && fertileSand(engine, chunk, pos, x, y, z, slope(heights, dx, dz), fresh)) continue;
            if (banks && y >= engine.sea - 1 && y <= engine.sea + 4) {
                var c = engine.column(x, z);
                if (c.riverBank > 0.12 && !c.dryBed && c.tunnelKind == 0 && c.lakeLevel == Integer.MIN_VALUE
                        && c.land > 0.025) {
                    boolean water = state.is(Blocks.WATER) && state.getFluidState().isSource();
                    riverBank(engine, c, chunk, pos, x, water ? y - 1 : y, z, water);
                    continue;
                }
            }
            boolean sand = state.is(Blocks.SAND);
            boolean stone = state.is(Blocks.STONE) || state.is(Blocks.GRAVEL);
            boolean snow = state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.POWDER_SNOW);
            boolean litter = state.is(Blocks.PODZOL) || state.is(Blocks.COARSE_DIRT);
            if (!sand && !stone && !snow && !litter && !state.is(Blocks.GRASS_BLOCK)) continue;
            var col = engine.column(x, z);
            int local = kind(engine, col);
            if (Math.abs(y - col.height) > 5) continue;
            // A dry block flush with the water can be assigned an ocean biome by the quart grid.
            if (local == WATER && y == engine.sea - 1 && Math.abs(col.shoreDistance) < 14
                    && !col.river && !col.dryBed && col.lakeLevel == Integer.MIN_VALUE) {
                double shingle = col.rockCoast + engine.groundPatch(x, z);
                if (shingle > 0.38) chunk.setBlockState(pos, Blocks.GRAVEL.defaultBlockState(), false);
                else if (col.swamp < 0.2 && !stone && !sand)
                    chunk.setBlockState(pos, Blocks.SAND.defaultBlockState(), false);
                continue;
            }
            if (local == 0 || local == WATER) continue;
            double grade = slope(heights, dx, dz);
            if (col.glade > 0 && (local & WOOD) != 0 && (litter || state.is(Blocks.GRASS_BLOCK))
                    && glade(engine, col, chunk, pos, x, y, z, grade)) continue;
            if (litter) continue;
            if ((local & (GRASS | SNOW)) != 0 && grade > 0.55 && y > engine.sea + 14
                    && !sand && !state.is(Blocks.GRAVEL) && col.tunnelKind == 0 && col.riverBank == 0
                    && col.lakeLevel == Integer.MIN_VALUE && !col.river && !col.dryBed) {
                double stand = engine.standPatch(x, z);
                double patch = engine.groundPatch(x, z);
                // Snow clings to sheltered slopes longer than soil, but the same outcrop continues
                // across the biome line. Leave irregular pockets of turf on the gentler ledges.
                double threshold = snow ? 1.32 : 1.12;
                if (grade + 0.73 * stand + 0.26 * patch > threshold) {
                    outcrop(engine, chunk, pos, x, y, z, stand, patch);
                    continue;
                }
            }
            if (snow || local == SNOW) continue;
            if (Math.abs(col.shoreDistance) < 52 && !col.river && !col.dryBed
                    && col.lakeLevel == Integer.MIN_VALUE && y >= engine.sea - 1 && y < engine.sea + 14) {
                double patch = engine.groundPatch(x, z);
                double rock = col.rockCoast;
                double edge = col.shoreDistance;
                // A boulder belongs to a world-space cell. Its cap can span chunk boundaries.
                if (rock > 0.32 && edge < 19 && boulder(engine, chunk, pos, x, y, z, rock)) continue;
                if (stone && !BiomeCatalog.get(col.biome).path().equals("stony_shore")) continue;
                if (edge < 11 && patch + 0.7 * rock > 0.32) {
                    chunk.setBlockState(pos, Blocks.GRAVEL.defaultBlockState(), false);
                } else if (sand && edge > 7 && col.humidity > -0.3 && patch < -0.32 && y >= engine.sea) {
                    chunk.setBlockState(pos, Blocks.GRASS_BLOCK.defaultBlockState(), false);
                    var plant = col.humidity > 0.36 ? Blocks.FERN : Blocks.SHORT_GRASS;
                    if (Hash.unit(Hash.cell(engine.seed, x, z, 5206), 0) < 0.32
                            && chunk.getBlockState(pos.above()).isAir())
                        chunk.setBlockState(pos.above(), plant.defaultBlockState(), false);
                } else if (!sand && !stone && edge < 6 && patch < -0.22) {
                    chunk.setBlockState(pos, (col.humidity > 0.4 ? Blocks.MUD : Blocks.COARSE_DIRT).defaultBlockState(), false);
                }
                if (stone || sand || edge < 8) continue;
            }
            if (stone) continue;
            int wanted = sand ? GRASS : SAND;
            double mix = 0, water = 0;
            if ((all & (wanted | WATER)) != 0) {
                var kernel = KERNELS[dx + (dz << 4)];
                double opposite = 0, wet = 0;
                for (int i = 0; i < kernel.indices.length; i++) {
                    int k = nearby[kernel.indices[i]];
                    if ((k & wanted) != 0) opposite += kernel.weights[i];
                    if (k == WATER) wet += kernel.weights[i];
                }
                mix = opposite / kernel.total;
                water = wet / kernel.total;
            } else if (sand) continue;
            double patch = engine.groundPatch(x, z);
            long hash = Hash.cell(engine.seed, x, z, 5205);
            double pick = Hash.unit(hash, 0) * 0.44 + 0.28 + 0.45 * patch;
            if (mix > 0 && pick < mix * 1.5) {
                // A shared band of soil also lets sparse vegetation cross the sand line.
                var soil = pick < mix * 0.46 && sand ? Blocks.GRASS_BLOCK : Blocks.COARSE_DIRT;
                chunk.setBlockState(pos, soil.defaultBlockState(), false);
            } else if (water > 0.08 && pick < water && !col.dryBed) {
                var soil = sand ? Blocks.GRAVEL : col.humidity > 0.45 ? Blocks.MUD : Blocks.COARSE_DIRT;
                chunk.setBlockState(pos, soil.defaultBlockState(), false);
            } else if (!sand) {
                understory(engine, col, chunk, pos, x, y, z, (local & WOOD) != 0, grade, patch, hash);
            }
        }
    }
}
