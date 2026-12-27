package me.nyxia.altum.worldgen;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("altum")
@PrefixGameTestTemplate(false)
public final class FeatureBiomeGameTests {
    private FeatureBiomeGameTests() {}

    @GameTest(template = "altum_empty")
    public static void zoomAtSectionAndChunkBorders(GameTestHelper helper) {
        var level = helper.getLevel();
        var biomes = level.registryAccess().registryOrThrow(Registries.BIOME);
        var desert = biomes.getHolderOrThrow(Biomes.DESERT);
        var forest = biomes.getHolderOrThrow(Biomes.FOREST);
        ProtoChunk[] chunks = new ProtoChunk[9];
        for (int i = 0; i < 9; i++) {
            var pos = new ChunkPos(-3 + i % 3, -1 + i / 3);
            var chunk = chunks[i] = new ProtoChunk(pos, UpgradeData.EMPTY, level, biomes, null);
            chunk.setPersistedStatus(ChunkStatus.CARVERS);
            if (i % 3 == 2) chunk.getSection(0).fillBiomesFromNoise((x,y,z,s) -> forest, null, 0, 0, 0);
        }
        FeatureBiomeManager.Chunks area = (x,z) -> chunks[x + 3 + (z + 1) * 3];
        BiomeManager.NoiseBiomeSource source = (x,y,z) -> area.get(x >> 2, z >> 2).getNoiseBiome(x,y,z);
        var vanilla = new BiomeManager(source, 1234567L);
        var fast = new FeatureBiomeManager(source, 1234567L, chunks[4], area);
        int bottom = level.getMinBuildHeight();
        var pos = new BlockPos.MutableBlockPos();
        for (int pass = 0; pass < 3; pass++) {
            for (int x = -36; x < -12; x++) for (int z = -4; z < 20; z++) {
                for (int offset = -5; offset < 36; offset++) {
                    pos.set(x, bottom + offset, z);
                    if (fast.getBiome(pos) != vanilla.getBiome(pos)) helper.fail("Wrong biome at " + pos);
                }
            }
            boolean mixed = pass > 0;
            chunks[4].getSection(0).fillBiomesFromNoise((x,y,z,s) -> mixed && (x ^ y ^ z) % 2 == 0 ? forest : desert,
                    null, 0, 0, 0);
        }
        helper.succeed();
    }
}
