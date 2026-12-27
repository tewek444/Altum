package me.nyxia.altum.worldgen.feature;

import me.nyxia.altum.block.HangingStrandBlock;
import me.nyxia.altum.block.LimestoneSpikeBlock;
import me.nyxia.altum.block.ModBlocks;
import me.nyxia.altum.worldgen.noise.Hash;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DripstoneThickness;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import net.minecraft.world.level.material.Fluids;

/**
 * Lines exposed surfaces in glowing caves and adds glowworms, glowing threads and limestone spikes.
 */
public class CaveDecorFeature extends Feature<NoneFeatureConfiguration> {
    public CaveDecorFeature() {
        super(NoneFeatureConfiguration.CODEC);
    }

    private static final Direction[] DIRECTIONS = Direction.values();

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) {
        WorldGenLevel level = context.level();
        BlockPos origin = context.origin();
        var target = me.nyxia.altum.worldgen.RuntimeWorldgen.biomeKey("glowing_caves");
        var chunk = level.getChunk(origin);
        int min = level.getMaxBuildHeight(), max = level.getMinBuildHeight();
        for (int i = 0; i < chunk.getSectionsCount(); i++) {
            if (!chunk.getSection(i).getBiomes().maybeHas(b -> b.is(target))) continue;
            int y = chunk.getMinBuildHeight() + i * 16;
            // Allow for biome zoom at the edges of a section.
            min = Math.min(min, y - 4);
            max = Math.max(max, y + 20);
        }
        // A cave biome can span many sections of deferred rock. Only sections containing
        // a substrate can produce a lining. This feature never creates new substrate in an
        // untouched section. Keep the original X/Z/Y order and the full biome zoom range.
        min = Math.max(min, level.getMinBuildHeight() + 2);
        max = Math.min(max, level.getMaxBuildHeight());
        if (min >= max) return false;
        int first = chunk.getSectionIndex(min);
        int last = chunk.getSectionIndex(max - 1);
        int[] next = new int[last + 2];
        next[last + 1] = last + 1;
        for (int i = last; i >= first; i--) {
            next[i] = chunk.getSection(i).maybeHas(state -> state.is(BlockTags.BASE_STONE_OVERWORLD)) ? i : next[i + 1];
        }
        if (next[first] > last) return false;
        int baseX = origin.getX() & ~15;
        int baseZ = origin.getZ() & ~15;
        long seed = level.getSeed();
        var pos = new BlockPos.MutableBlockPos();
        var side = new BlockPos.MutableBlockPos();
        boolean placed = false;
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = baseX + dx;
                int z = baseZ + dz;
                int top = level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z) - 8;
                int limit = Math.min(max, top);
                boolean interior = dx > 0 && dx < 15 && dz > 0 && dz < 15;
                for (int y = min; y < limit; y++) {
                    int section = chunk.getSectionIndex(y);
                    if (next[section] != section) {
                        y = chunk.getMinBuildHeight() + 16 * next[section];
                        if (y >= limit) break;
                    }
                    pos.set(x, y, z);
                    BlockState state = chunk.getBlockState(pos);
                    if (!state.is(BlockTags.BASE_STONE_OVERWORLD)) continue;
                    Direction open = null;
                    boolean wet = false;
                    for (Direction d : DIRECTIONS) {
                        side.setWithOffset(pos, d);
                        BlockState n = interior ? chunk.getBlockState(side) : level.getBlockState(side);
                        if (n.isAir() || n.getFluidState().is(Fluids.WATER)) {
                            open = d;
                            wet |= n.getFluidState().is(Fluids.WATER);
                            if (d == Direction.DOWN && n.isAir()) break;
                        }
                    }
                    if (open == null || !level.getBiome(pos).is(target)) continue;
                    long h = Hash.cell3(seed, x, y, z, 404);
                    BlockState lining = wet ? ModBlocks.WET_LIMESTONE.get().defaultBlockState()
                            : open == Direction.UP && Hash.unit(h, 1) < 0.35 ? ModBlocks.MOSSY_LIMESTONE.get().defaultBlockState()
                            : ModBlocks.LIMESTONE.get().defaultBlockState();
                    level.setBlock(pos, lining, 2);
                    decorateGlowing(level, pos, open, h, target);
                    placed = true;
                }
            }
        }
        return placed;
    }

    private static boolean canDecorate(WorldGenLevel level, BlockPos pos, ResourceKey<Biome> target) {
        return level.getBlockState(pos).isAir() && level.getBiome(pos).is(target);
    }

    private static void decorateGlowing(WorldGenLevel level, BlockPos pos, Direction open, long h, ResourceKey<Biome> target) {
        double roll = Hash.unit(h, 4);
        if (open == Direction.DOWN) {
            BlockPos below = pos.below();
            if (!canDecorate(level, below, target)) return;
            if (roll < 0.16) {
                level.setBlock(below, ModBlocks.GLOWWORMS.get().defaultBlockState(), 2);
            } else if (roll < 0.19) {
                int length = 2 + (int) (Hash.unit(h, 5) * 6);
                for (int i = 0; i < length; i++) {
                    BlockPos p = pos.below(i + 1);
                    if (!canDecorate(level, p, target)) break;
                    boolean tip = i == length - 1 || !canDecorate(level, p.below(), target);
                    level.setBlock(p, ModBlocks.GLOWING_THREADS.get().defaultBlockState().setValue(HangingStrandBlock.TIP, tip), 2);
                    if (tip) break;
                }
            } else if (roll < 0.20) {
                spike(level, below, Direction.DOWN, 1 + (int) (Hash.unit(h, 6) * 4), target);
            }
        } else if (open == Direction.UP && roll < 0.008) {
            spike(level, pos.above(), Direction.UP, 1 + (int) (Hash.unit(h, 6) * 4), target);
        }
    }

    private static void spike(WorldGenLevel level, BlockPos start, Direction tip, int length, ResourceKey<Biome> target) {
        int n = 0;
        while (n < length && canDecorate(level, start.relative(tip, n), target)) n++;
        if (n == 0) return;
        for (int i = 0; i < n; i++) {
            int fromTip = n - 1 - i;
            DripstoneThickness thickness = fromTip == 0 ? DripstoneThickness.TIP : fromTip == 1 ? DripstoneThickness.FRUSTUM
                    : i == 0 ? DripstoneThickness.BASE : DripstoneThickness.MIDDLE;
            level.setBlock(start.relative(tip, i), ModBlocks.LIMESTONE_SPIKE.get().defaultBlockState()
                    .setValue(LimestoneSpikeBlock.TIP_DIRECTION, tip).setValue(LimestoneSpikeBlock.THICKNESS, thickness), 2);
        }
    }
}
