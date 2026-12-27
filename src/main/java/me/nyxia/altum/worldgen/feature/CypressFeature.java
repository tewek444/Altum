package me.nyxia.altum.worldgen.feature;

import java.util.ArrayList;
import java.util.List;
import me.nyxia.altum.block.HangingStrandBlock;
import me.nyxia.altum.block.ModBlocks;
import me.nyxia.altum.worldgen.AltumChunkGenerator;
import me.nyxia.altum.worldgen.RuntimeWorldgen;
import me.nyxia.altum.worldgen.noise.Hash;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;

/** Floodplain trees. All offsets fit within the one-chunk feature write margin. */
public final class CypressFeature extends Feature<NoneFeatureConfiguration> {
    public CypressFeature() {
        super(NoneFeatureConfiguration.CODEC);
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) {
        var level = context.level();
        var engine = AltumChunkGenerator.engine(level.getLevel().getChunkSource().randomState());
        if (engine == null) return false;
        int sea = engine.sea;
        boolean placed = false;
        for (int dx = 0; dx < 16; dx += 8) {
            for (int dz = 0; dz < 16; dz += 8) {
                int gx = context.origin().getX() + dx, gz = context.origin().getZ() + dz;
                var random = RandomSource.create(Hash.cell(level.getSeed(), gx, gz, 7129));
                int x = gx + 2 + random.nextInt(4), z = gz + 2 + random.nextInt(4);
                var column = engine.column(x, z);
                if (random.nextDouble() >= column.grove || column.dryBed) continue;
                int floor = level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z);
                if (floor < sea - 6 || floor > sea + 5) continue;
                BlockPos foot = new BlockPos(x, Math.max(floor, sea), z);
                if (!level.getBiome(foot).is(RuntimeWorldgen.biomeKey("willow_swamp"))) continue;
                int height = random.nextInt(10) == 0 ? 30 + random.nextInt(6) : 18 + random.nextInt(12);
                if (foot.getY() + height >= level.getMaxBuildHeight()) continue;
                placed |= new Tree(level, random, foot, height).grow();
            }
        }
        return placed;
    }

    private static final class Tree {
        final WorldGenLevel level;
        final RandomSource random;
        final BlockPos foot;
        final int height;
        final BlockState bark = ModBlocks.WILLOW_WOOD.get().defaultBlockState();
        final BlockState log = ModBlocks.WILLOW_LOG.get().defaultBlockState();
        final BlockState leaves = ModBlocks.WILLOW_LEAVES.get().defaultBlockState();
        final List<BlockPos> tufts = new ArrayList<>();

        Tree(WorldGenLevel level, RandomSource random, BlockPos foot, int height) {
            this.level = level;
            this.random = random;
            this.foot = foot;
            this.height = height;
        }

        boolean grow() {
            boolean old = height >= 26 || random.nextInt(4) == 0;
            int width = old ? 2 : 1;
            for (int x = 0; x < width; x++) {
                for (int z = 0; z < width; z++) {
                    var base = foot.offset(x, 0, z);
                    if (ground(base) == null) return false;
                    for (int y = 0; y < height - 2; y++)
                        if (!clear(base.above(y))) return false;
                }
            }

            // Unequal buttresses taper away at different heights around the trunk.
            for (int x = -1; x <= width; x++) {
                for (int z = -1; z <= width; z++) {
                    boolean edgeX = x < 0 || x == width, edgeZ = z < 0 || z == width;
                    if (edgeX && edgeZ && random.nextBoolean()) continue;
                    boolean core = !edgeX && !edgeZ;
                    int top = core ? height - 3 - (x + z) * 3 : edgeX && edgeZ ? 0 : 1 + random.nextInt(old ? 5 : 3);
                    pillar(foot.offset(x, 0, z), top, core ? log : bark, false);
                }
            }
            double phase = random.nextDouble() * Math.PI * 2;
            int roots = (old ? 5 : 3) + random.nextInt(4);
            for (int i = 0; i < roots; i++) {
                double angle = phase + i * 2.4;
                int distance = 3 + random.nextInt(3);
                var knee = radial(foot, angle, distance);
                if (level.getBlockState(knee.below()).is(Blocks.WATER))
                    pillar(knee, random.nextInt(3), bark, true);
            }

            // Lower boughs spread out towards the light. The last tier breaks up the skyline.
            int count = 5 + random.nextInt(3) + (old ? 2 : 0);
            for (int i = 0; i < count; i++) {
                double angle = phase + i * 2.4 + random.nextDouble() * 0.6;
                int y = height * 2 / 5 + i * (height * 3 / 5 - 4) / count + random.nextInt(2);
                int reach = 3 + random.nextInt(old ? 6 : 5);
                var start = foot.above(y);
                var end = radial(start, angle, reach).above(1 + random.nextInt(3));
                if (!branch(start, end)) continue;
                tufts.add(end);
                if (random.nextBoolean()) {
                    var fork = radial(end, angle + (random.nextBoolean() ? 1.8 : -1.8), 2).above();
                    if (branch(end, fork)) tufts.add(fork);
                }
            }
            tufts.add(foot.above(height - 3));
            for (var tuft : tufts) crown(tuft);
            for (var tuft : tufts) hang(tuft);
            return true;
        }

        BlockPos radial(BlockPos from, double angle, int distance) {
            return from.offset((int) Math.round(Math.cos(angle) * distance), 0,
                    (int) Math.round(Math.sin(angle) * distance));
        }

        boolean clear(BlockPos p) {
            var state = level.getBlockState(p);
            return state.isAir() || state.is(Blocks.WATER) || state.is(BlockTags.LEAVES)
                    || state.is(BlockTags.REPLACEABLE_BY_TREES);
        }

        BlockPos ground(BlockPos base) {
            var p = base;
            for (int i = 0; i <= 8; i++, p = p.below()) {
                var state = level.getBlockState(p.below());
                if (state.is(BlockTags.DIRT) || state.is(Blocks.CLAY) || state.is(BlockTags.SAND)
                        || state.is(ModBlocks.SILT.get()) || state.is(Blocks.GRAVEL)) return p;
                if (!clear(p.below())) break;
            }
            return null;
        }

        void pillar(BlockPos base, int top, BlockState wood, boolean knee) {
            var start = ground(base);
            if (start == null) return;
            for (var p = start; p.getY() <= base.getY() + top; p = p.above()) {
                if (!clear(p)) break;
                var state = knee && p.getY() == base.getY() + top
                        ? ModBlocks.CYPRESS_KNEE.get().defaultBlockState() : wood;
                level.setBlock(p, state, 19);
            }
        }

        boolean branch(BlockPos a, BlockPos b) {
            int dx = b.getX() - a.getX(), dy = b.getY() - a.getY(), dz = b.getZ() - a.getZ();
            int steps = Math.max(dy, Math.max(Math.abs(dx), Math.abs(dz)));
            var limb = log.setValue(RotatedPillarBlock.AXIS, Math.abs(dx) > Math.abs(dz) ? Direction.Axis.X : Direction.Axis.Z);
            var p = a;
            for (int i = 1; i <= steps; i++) {
                float t = (float) i / steps;
                var next = a.offset(Math.round(dx * t), Math.round(dy * t * t), Math.round(dz * t));
                // Join diagonal steps with face-connected wood, including the upturned tip.
                for (var axis : Direction.Axis.values()) {
                    while (p.get(axis) != next.get(axis)) {
                        p = p.relative(axis, Integer.signum(next.get(axis) - p.get(axis)));
                        if (clear(p)) level.setBlock(p, p.equals(b) ? bark : limb, 19);
                        else if (!level.getBlockState(p).is(BlockTags.LOGS)) return false;
                    }
                }
            }
            return true;
        }

        void crown(BlockPos center) {
            double rx = 2.2 + random.nextDouble() * 1.6, rz = 2.2 + random.nextDouble() * 1.6;
            for (int y = -1; y <= 2; y++) {
                if (center.getY() + y >= foot.getY() + height) continue;
                for (int x = -4; x <= 4; x++) {
                    for (int z = -4; z <= 4; z++) {
                        int distance = Math.abs(x) + Math.abs(z) + Math.abs(y);
                        double r = x * x / (rx * rx) + z * z / (rz * rz) + (y - 0.35) * (y - 0.35) / 3.5;
                        if (distance == 0 || distance > 6 || r > 0.78 + random.nextDouble() * 0.48) continue;
                        var p = center.offset(x, y, z);
                        if (level.isEmptyBlock(p)) level.setBlock(p, leaves.setValue(LeavesBlock.DISTANCE, distance), 19);
                    }
                }
            }
        }

        void hang(BlockPos center) {
            var strand = ModBlocks.SPANISH_MOSS.get().defaultBlockState();
            for (int i = 0; i < 5 + height / 11; i++) {
                var p = radial(center, random.nextDouble() * 2 * Math.PI, 1 + random.nextInt(3));
                if (!level.getBlockState(p).is(BlockTags.LEAVES)) continue;
                while (level.getBlockState(p).is(BlockTags.LEAVES)) p = p.below();
                int length = 3 + random.nextInt(6), free = 0;
                while (free < length && p.getY() - free >= foot.getY() + 2 && level.isEmptyBlock(p.below(free))) free++;
                if (free < 3) continue;
                for (int k = 0; k < free; k++)
                    level.setBlock(p.below(k), strand.setValue(HangingStrandBlock.TIP, k == free - 1), 19);
            }
        }
    }
}
