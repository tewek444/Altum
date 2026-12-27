package me.nyxia.altum.worldgen;

import me.nyxia.altum.worldgen.deferred.DeferredDepth;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.core.Holder;
import java.util.function.Function;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.util.BitStorage;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.SurfaceRules;
import net.minecraft.world.level.levelgen.SurfaceSystem;
import net.minecraft.world.level.levelgen.WorldGenerationContext;

/**
 * When every live branch has the above-preliminary-surface guard, no deeper block
 * can be replaced. A stone run can still extend past that guard: count it all
 * the way to its floor so that ceiling rules get the original depth.
 */
public final class SurfaceBand {
    private SurfaceBand() {}

    private static final byte AIR = 0, WATER = 1, ROCK = 2, STONE = 3;

    /**
     * Surface rules visit each block before writing to it and never revisit a
     * finished column. Keep the original material classes even when a write
     * grows the palette and replaces the live storage.
     */
    private static final class Layer {
        final LevelChunkSection section;
        final BlockState stone;
        final BitStorage bits;
        final long[] rows;
        final byte[] kinds;

        Layer(LevelChunkSection section, BlockState stone) {
            this.section = section;
            this.stone = stone;
            var data = section.getStates().data;
            bits = data.storage();
            rows = bits instanceof SimpleBitStorage && bits.getBits() == 4 ? bits.getRaw() : null;
            int count = data.palette().getSize();
            kinds = new byte[count <= 256 ? count : 0];
            for (int i = 0; i < kinds.length; i++) kinds[i] = kind(data.palette().valueFor(i));
        }

        private byte kind(BlockState state) {
            if (state.isAir()) return AIR;
            if (!state.getFluidState().isEmpty()) return WATER;
            return state == stone ? STONE : ROCK;
        }

        int get(int column, int y) {
            int index = column | ((y & 15) << 8);
            int id = rows == null ? bits.get(index) : (int) (rows[index >> 4] >>> ((index & 15) * 4)) & 15;
            return id < kinds.length ? kinds[id] : kind(section.getBlockState(column & 15, y & 15, column >> 4));
        }
    }

    static boolean supported(SurfaceRules.RuleSource rules, int bottom, WorldGenerationContext world) {
        if (rules instanceof SurfaceRules.SequenceRuleSource sequence) {
            for (var child : sequence.sequence()) if (!supported(child, bottom, world)) return false;
            return true;
        }
        if (!(rules instanceof SurfaceRules.TestRuleSource test)) return false;
        if (test.ifTrue() == SurfaceRules.abovePreliminarySurface()) return true;
        // Bedrock and deepslate gradients in the overworld. Also require the true
        // anchor to lie below the scanned interval in case a pack reverses them.
        return test.ifTrue() instanceof SurfaceRules.VerticalGradientConditionSource gradient
                && gradient.falseAtAndAbove().resolveY(world) <= bottom
                && gradient.trueAtAndBelow().resolveY(world) < bottom;
    }

    /**
     * Preserve first-match order but walk arrays, not a new list iterator at every
     * nested rule of every stone block. All leaf rules and conditions are still
     * constructed by their sources with the original context.
     */
    private static SurfaceRules.SurfaceRule prepare(SurfaceRules.RuleSource source, SurfaceRules.Context context) {
        if (source instanceof SurfaceRules.SequenceRuleSource sequence) {
            var rules = new SurfaceRules.SurfaceRule[sequence.sequence().size()];
            for (int i = 0; i < rules.length; i++) rules[i] = prepare(sequence.sequence().get(i), context);
            if (rules.length == 1) return rules[0];
            return (x, y, z) -> {
                for (var rule : rules) {
                    var state = rule.tryApply(x, y, z);
                    if (state != null) return state;
                }
                return null;
            };
        }
        if (source instanceof SurfaceRules.TestRuleSource test) {
            var condition = test.ifTrue().apply(context);
            var child = prepare(test.thenRun(), context);
            return (x, y, z) -> condition.test() ? child.tryApply(x, y, z) : null;
        }
        return source.apply(context);
    }

    public static void apply(SurfaceSystem system, RandomState random, Function<BlockPos, Holder<Biome>> biomes,
                             Registry<Biome> registry, WorldGenerationContext world, ChunkAccess chunk,
                             NoiseChunk noise, SurfaceRules.RuleSource source, BlockState stone) {
        var ctx = new SurfaceRules.Context(system, random, chunk, noise, biomes, registry, world);
        var rule = prepare(source, ctx);
        var pos = new BlockPos.MutableBlockPos();
        int bottom = DeferredDepth.placeholderTop(chunk);
        var heights = chunk.getHeightAccessorForGeneration();
        int[] pending = new int[chunk.getMaxBuildHeight() - bottom];
        int min = chunk.getMinSection();
        var layers = new Layer[chunk.getSectionsCount()];
        int topSection = chunk.getHighestFilledSectionIndex();
        for (int i = chunk.getSectionIndex(bottom); i <= topSection; i++) {
            layers[i] = new Layer(chunk.getSection(i), stone);
        }
        int baseX = chunk.getPos().getMinBlockX();
        int baseZ = chunk.getPos().getMinBlockZ();
        for (int dx = 0; dx < 16; dx++) {
            for (int dz = 0; dz < 16; dz++) {
                int x = baseX + dx;
                int z = baseZ + dz;
                int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, dx, dz);
                ctx.updateXZ(x, z);
                int limit = Math.max(bottom, ctx.getMinSurfaceLevel());
                int column = dx | (dz << 4);
                int above = 0;
                int water = Integer.MIN_VALUE;
                while (y >= limit) {
                    int state = layers[(y >> 4) - min].get(column, y);
                    if (state == AIR) {
                        above = 0;
                        water = Integer.MIN_VALUE;
                        y--;
                        continue;
                    }
                    if (state == WATER) {
                        if (water == Integer.MIN_VALUE) water = y + 1;
                        y--;
                        continue;
                    }
                    int top = y;
                    int count = 0;
                    while (true) {
                        if (y >= limit && state == STONE) pending[count++] = y;
                        if (--y < bottom || (y < limit && count == 0)) break;
                        state = layers[(y >> 4) - min].get(column, y);
                        if (state < ROCK) break;
                    }
                    int floor = y + 1;
                    if (y < bottom && count > 0) {
                        var below = chunk.getSection(chunk.getSectionIndex(y)).getBlockState(dx, y & 15, dz);
                        if (!below.isAir() && below.getFluidState().isEmpty()) floor = DimensionType.WAY_BELOW_MIN_Y;
                    }
                    for (int i = 0; i < count; i++) {
                        int at = pending[i];
                        ctx.updateY(above + top - at + 1, at - floor + 1, water, x, at, z);
                        var next = rule.tryApply(x, at, z);
                        if (next != null && !heights.isOutsideBuildHeight(at)) {
                            chunk.setBlockState(pos.set(x, at, z), next, false);
                            if (!next.getFluidState().isEmpty()) chunk.markPosForPostprocessing(pos);
                        }
                    }
                    above += top - y;
                }
            }
        }
    }
}
