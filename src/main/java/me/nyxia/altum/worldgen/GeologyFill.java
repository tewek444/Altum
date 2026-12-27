package me.nyxia.altum.worldgen;

import me.nyxia.altum.block.ModBlocks;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;

/** Puts the rocks of {@link Geology} into a chunk: replaces the default stone some blocks below the surface. */
public final class GeologyFill {
    private GeologyFill() {}

    private static volatile BlockState[] states;

    static BlockState state(Geology.Rock rock) {
        return states()[rock.ordinal()];
    }

    private static BlockState[] states() {
        BlockState[] s = states;
        if (s != null) return s;
        var rocks = Geology.Rock.values();
        s = new BlockState[rocks.length];
        for (var rock : rocks) {
            s[rock.ordinal()] = switch (rock) {
                case STONE -> Blocks.STONE.defaultBlockState();
                case ANDESITE -> Blocks.ANDESITE.defaultBlockState();
                case DIORITE -> Blocks.DIORITE.defaultBlockState();
                case TUFF -> Blocks.TUFF.defaultBlockState();
                case CALCITE -> Blocks.CALCITE.defaultBlockState();
                case LIMESTONE -> ModBlocks.LIMESTONE.get().defaultBlockState();
                case BEDDED_SANDSTONE -> ModBlocks.BEDDED_SANDSTONE.get().defaultBlockState();
                case MUDSTONE -> ModBlocks.MUDSTONE.get().defaultBlockState();
                case SHALE -> ModBlocks.SHALE.get().defaultBlockState();
                case COAL_ORE -> ModBlocks.ROCK_ORES.get("shale").get(me.nyxia.altum.block.RockOres.Kind.COAL).get().defaultBlockState();
                case DEEPSLATE -> Blocks.DEEPSLATE.defaultBlockState();
                case SCHIST -> ModBlocks.SCHIST.get().defaultBlockState();
                case MARBLE -> ModBlocks.MARBLE.get().defaultBlockState();
                case QUARTZITE -> ModBlocks.QUARTZITE.get().defaultBlockState();
                case PHYLLITE -> ModBlocks.PHYLLITE.get().defaultBlockState();
                case GNEISS -> ModBlocks.GNEISS.get().defaultBlockState();
                case DARK_GRANITE -> ModBlocks.DARK_GRANITE.get().defaultBlockState();
                case GABBRO -> ModBlocks.GABBRO.get().defaultBlockState();
                case AMPHIBOLITE -> ModBlocks.AMPHIBOLITE.get().defaultBlockState();
                case MIGMATITE -> ModBlocks.MIGMATITE.get().defaultBlockState();
                case PERIDOTITE -> ModBlocks.PERIDOTITE.get().defaultBlockState();
                case ECLOGITE -> ModBlocks.ECLOGITE.get().defaultBlockState();
                case KIMBERLITE -> ModBlocks.KIMBERLITE.get().defaultBlockState();
                case DIAMOND_ORE -> ModBlocks.ROCK_ORES.get("kimberlite").get(me.nyxia.altum.block.RockOres.Kind.DIAMOND).get().defaultBlockState();
            };
        }
        states = s;
        return s;
    }

    /** Rock palette for one noise pass. Classify stone before it enters the section's palette,
     * so normal generation never has to read and then replace every underground block a second time. */
    public static final class Layer {
        private final Geology.Beds beds;
        private final BlockState[] rocks = states();
        private final Geology.ColumnData[] columns = new Geology.ColumnData[256];
        private final int[] limit = new int[256];

        public Layer(TerrainEngine engine, ChunkAccess chunk, int bottom) {
            Geology geology = engine.geology;
            this.beds = geology.new Beds();
            int x = chunk.getPos().getMinBlockX();
            int z = chunk.getPos().getMinBlockZ();
            for (int i = 0; i < 256; i++) {
                int bx = x + (i & 15), bz = z + (i >> 4);
                limit[i] = (int) Math.floor(engine.column(bx, bz).height) - Geology.SURFACE_KEEP;
                if (bottom <= limit[i]) columns[i] = geology.column(bx, bz, bottom);
            }
            beds.prepare(columns);
        }

        public BlockState stone(int x, int y, int z) {
            int i = (x & 15) | ((z & 15) << 4);
            if (y > limit[i]) return Blocks.STONE.defaultBlockState();
            return rocks[beds.material(x, y, z, columns[i]).ordinal()];
        }
    }

    /** Replaces stone between {@code fromY} (inclusive) and {@code toY} (exclusive). */
    public static void apply(TerrainEngine engine, ChunkAccess chunk, int fromY, int toY) {
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState[] rocks = states();
        Geology geology = engine.geology;
        int baseX = chunk.getPos().getMinBlockX();
        int baseZ = chunk.getPos().getMinBlockZ();
        var columns = new Geology.ColumnData[256];
        int[] limit = new int[256];
        int highest = Integer.MIN_VALUE;
        for (int i = 0; i < 256; i++) {
            int x = baseX + (i & 15);
            int z = baseZ + (i >> 4);
            limit[i] = (int) Math.floor(engine.column(x, z).height) - Geology.SURFACE_KEEP;
            highest = Math.max(highest, limit[i]);
        }
        int top = Math.min(toY, highest + 1);
        if (top <= fromY) return;
        for (int index = chunk.getSectionIndex(fromY); index <= chunk.getSectionIndex(top - 1); index++) {
            LevelChunkSection section = chunk.getSection(index);
            if (section.hasOnlyAir() || !section.getStates().maybeHas(s -> s == stone)) continue;
            int sectionY = chunk.getSectionYFromSectionIndex(index) << 4;
            for (int ly = 0; ly < 16; ly++) {
                int y = sectionY + ly;
                if (y < fromY || y >= top) continue;
                for (int i = 0; i < 256; i++) {
                    if (y > limit[i]) continue;
                    int lx = i & 15;
                    int lz = i >> 4;
                    if (section.getBlockState(lx, ly, lz) != stone) continue;
                    var data = columns[i];
                    if (data == null) data = columns[i] = geology.column(baseX + lx, baseZ + lz, fromY);
                    var rock = rocks[geology.rock(baseX + lx, y, baseZ + lz, data).ordinal()];
                    if (rock != stone) section.setBlockState(lx, ly, lz, rock, false);
                }
            }
        }
        lavaRivers(engine, chunk, fromY, toY);
    }

    /**
     * Lava rivers: lava in the channel up to the lava level (and no water from the aquifers in the cavern), basalt columns
     * here and there on the shores, and the rock around baked by the heat (contact metamorphism): an obsidian and magma
     * crust right at the lava, basalt along the shore, hornfels a few blocks further, then the rock of the layer.
     */
    /**
     * Writes straight into the section, without its lock: the noise fill holds the locks of the sections it fills (a
     * {@code chunk.setBlockState} took the same lock again and the generation threads waited for themselves forever).
     */
    private static void set(ChunkAccess chunk, net.minecraft.core.BlockPos pos, BlockState state) {
        chunk.getSection(chunk.getSectionIndex(pos.getY())).setBlockState(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15, state, false);
    }

    private static void lavaRivers(TerrainEngine engine, ChunkAccess chunk, int fromY, int toY) {
        int level = engine.lavaLevel();
        if (fromY > level + 60) return;
        BlockState lava = Blocks.LAVA.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockState obsidian = Blocks.OBSIDIAN.defaultBlockState();
        BlockState magma = Blocks.MAGMA_BLOCK.defaultBlockState();
        BlockState basalt = Blocks.BASALT.defaultBlockState();
        BlockState hornfels = ModBlocks.HORNFELS.get().defaultBlockState();
        int baseX = chunk.getPos().getMinBlockX();
        int baseZ = chunk.getPos().getMinBlockZ();
        long seed = engine.seed;
        var pos = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (int i = 0; i < 256; i++) {
            int x = baseX + (i & 15);
            int z = baseZ + (i >> 4);
            var col = engine.column(x, z);
            if (col.lavaCeiling <= col.lavaFloor) continue;
            int floor = (int) Math.floor(col.lavaFloor);
            int ceiling = (int) Math.ceil(col.lavaCeiling);
            boolean nearLava = col.lavaChannel || col.lavaDistance < col.lavaHalf + 6;
            // Basalt columns on the shore: one block wide, a few blocks tall, on a coarse grid.
            int pillar = 0;
            if (!col.lavaChannel && col.lavaDistance > col.lavaHalf + 3) {
                long h = me.nyxia.altum.worldgen.noise.Hash.cell(seed, x >> 2, z >> 2, 7401);
                if ((x & 3) == (int) (me.nyxia.altum.worldgen.noise.Hash.unit(h, 1) * 4)
                        && (z & 3) == (int) (me.nyxia.altum.worldgen.noise.Hash.unit(h, 2) * 4)
                        && me.nyxia.altum.worldgen.noise.Hash.unit(h, 0) < 0.22) {
                    pillar = 2 + (int) (me.nyxia.altum.worldgen.noise.Hash.unit(h, 3) * 9);
                }
            }
            int lo = Math.max(fromY, floor - 7);
            int hi = Math.min(toY - 1, ceiling + 6);
            for (int y = lo; y <= hi; y++) {
                pos.set(x, y, z);
                BlockState state = chunk.getBlockState(pos);
                double roll = me.nyxia.altum.worldgen.noise.Hash.unit(me.nyxia.altum.worldgen.noise.Hash.cell3(seed, x, y, z, 7403), 0);
                if (y > floor && y < ceiling) {
                    // Inside the cavern.
                    if (col.lavaChannel && y <= level) {
                        if (state.isAir() || state.getFluidState().is(net.minecraft.tags.FluidTags.WATER)) set(chunk, pos, lava);
                    } else if (state.getFluidState().is(net.minecraft.tags.FluidTags.WATER)) {
                        set(chunk, pos, air);
                    } else if (pillar > 0 && y <= floor + pillar && state.isAir()) {
                        set(chunk, pos, basalt);
                    }
                    continue;
                }
                if (!state.is(net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD)) continue;
                BlockState baked = null;
                if (y <= floor) {
                    int s = floor - y;
                    if (s <= 1 && nearLava) baked = roll < (col.lavaChannel ? 0.55 : 0.35) ? obsidian : roll < 0.8 ? magma : basalt;
                    else if (s <= 1) baked = basalt;
                    else if (s <= 3) baked = nearLava || roll < 0.5 ? basalt : hornfels;
                    else if (s <= 7 - (int) (roll * 2)) baked = hornfels;
                } else {
                    int s = y - ceiling;
                    if (s <= 1) baked = roll < 0.3 ? basalt : hornfels;
                    else if (s <= 6 - (int) (roll * 2)) baked = hornfels;
                }
                if (baked != null) set(chunk, pos, baked);
            }
        }
    }
}
