package me.nyxia.altum.worldgen.feature;

import com.mojang.serialization.MapCodec;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.placement.PlacementModifier;
import net.minecraft.world.level.levelgen.placement.PlacementModifierType;

/** Give the vanilla biome filter one valid origin per decorated chunk, even in a thin elevated tunnel. */
public final class CaveBiomePlacement extends PlacementModifier {
    public static final CaveBiomePlacement INSTANCE = new CaveBiomePlacement();
    public static final MapCodec<CaveBiomePlacement> CODEC = MapCodec.unit(INSTANCE);

    private CaveBiomePlacement() {}

    @Override
    public Stream<BlockPos> getPositions(PlacementContext context, RandomSource random, BlockPos origin) {
        var feature = context.topFeature().orElseThrow();
        var level = context.getLevel();
        var chunk = level.getChunk(origin);
        Predicate<Holder<Biome>> allowed = b -> context.generator().getBiomeGenerationSettings(b).hasFeature(feature);
        var pos = new BlockPos.MutableBlockPos();
        for (int section = 0; section < chunk.getSectionsCount(); section++) {
            var biomes = chunk.getSection(section).getBiomes();
            if (!biomes.maybeHas(allowed)) continue;
            int y0 = chunk.getMinBuildHeight() + section * 16;
            // A quart's centre usually belongs to it. Check the rest if the biome zoom displaced it.
            for (int y = 0; y < 4; y++) for (int z = 0; z < 4; z++) for (int x = 0; x < 4; x++) {
                if (!allowed.test(biomes.get(x, y, z))) continue;
                int bx = chunk.getPos().getMinBlockX() + x * 4;
                int by = y0 + y * 4;
                int bz = chunk.getPos().getMinBlockZ() + z * 4;
                for (int i = 0; i < 64; i++) {
                    int k = i ^ 42; // (2, 2, 2) first
                    pos.set(bx + (k & 3), by + (k >> 4), bz + ((k >> 2) & 3));
                    if (allowed.test(level.getBiome(pos))) return Stream.of(pos.immutable());
                }
            }
        }
        return Stream.empty();
    }

    @Override
    public PlacementModifierType<?> type() {
        return AltumFeatureTypes.CAVE_BIOME.get();
    }
}
