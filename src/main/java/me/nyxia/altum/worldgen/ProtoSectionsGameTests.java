package me.nyxia.altum.worldgen;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("altum")
@PrefixGameTestTemplate(false)
public final class ProtoSectionsGameTests {
    private ProtoSectionsGameTests() {}

    @GameTest(template = "altum_empty")
    public static void structureNeighbourCanBecomeTerrain(GameTestHelper helper) {
        var level = helper.getLevel();
        var biomes = level.registryAccess().registryOrThrow(Registries.BIOME);
        var chunk = new StructureProtoChunk(ChunkPos.ZERO, level, biomes);
        chunk.setPersistedStatus(ChunkStatus.STRUCTURE_STARTS);
        helper.assertTrue(chunk.untouched(), "Structure metadata should not require block palettes");
        var pos = new BlockPos(4, level.getMinBuildHeight() + 2, 5);
        var stone = Blocks.STONE.defaultBlockState();
        chunk.setBlockState(pos, stone, false);
        helper.assertTrue(!chunk.untouched() && chunk.getBlockState(pos) == stone, "Early block write must be retained");
        helper.assertTrue(chunk.getBlockState(pos.above(16)).isAir(), "Sections must be independent");
        var neighbour = new StructureProtoChunk(new ChunkPos(1, 0), level, biomes);
        neighbour.setPersistedStatus(ChunkStatus.BIOMES);
        helper.assertTrue(!neighbour.untouched() && neighbour.getNoiseBiome(4, 0, 0).is(Biomes.PLAINS),
                "A direct biome read must see the vanilla default");
        for (var section : neighbour.getSections()) helper.assertTrue(section.hasOnlyAir(), "Default section must be empty");
        helper.succeed();
    }

    @GameTest(template = "altum_empty")
    public static void onlyOmitExactProtoDefaults(GameTestHelper helper) {
        var registry = helper.getLevel().registryAccess().registryOrThrow(Registries.BIOME);
        var sections = new LevelChunkSection[]{new LevelChunkSection(registry), new LevelChunkSection(registry)};
        helper.assertTrue(ProtoSections.forStorage(sections).length == 0, "Default section data must be redundant");
        sections[1].setBlockState(7, 1, 15, Blocks.CAVE_AIR.defaultBlockState());
        helper.assertTrue(ProtoSections.forStorage(sections) == sections, "Cave air must survive serialization");
        sections[1].setBlockState(7, 1, 15, Blocks.AIR.defaultBlockState());
        sections[1].setBlockState(8, 1, 15, Blocks.STONE.defaultBlockState());
        sections[1].setBlockState(9, 1, 15, Blocks.WATER.defaultBlockState());
        sections[1].recalcBlockCounts();
        helper.assertTrue(sections[1].nonEmptyBlockCount == 3 && sections[1].isRandomlyTickingFluids() ==
                Blocks.WATER.defaultBlockState().getFluidState().isRandomlyTicking(), "Section counts must include fluids");
        helper.assertTrue(ProtoSections.forStorage(sections) == sections, "Blocks must survive serialization");
        sections[1] = new LevelChunkSection(registry);
        var desert = registry.getHolderOrThrow(Biomes.DESERT);
        sections[0].fillBiomesFromNoise((x, y, z, sampler) -> desert, null, 0, 0, 0);
        helper.assertTrue(ProtoSections.forStorage(sections) == sections, "Pre-existing biomes must survive serialization");
        helper.succeed();
    }
}
