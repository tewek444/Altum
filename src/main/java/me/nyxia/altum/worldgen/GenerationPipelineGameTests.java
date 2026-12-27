package me.nyxia.altum.worldgen;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.chunk.status.ChunkPyramid;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("altum")
@PrefixGameTestTemplate(false)
public final class GenerationPipelineGameTests {
    private GenerationPipelineGameTests() {}

    @GameTest(template = "altum_empty")
    public static void neverAdvanceOutsideRequestedDependencies(GameTestHelper helper) {
        var pyramid = ChunkPyramid.GENERATION_PYRAMID;
        for (ChunkStatus target : ChunkStatus.getStatusList()) {
            var goal = pyramid.getStepTo(target);
            for (ChunkStatus parent : ChunkStatus.getStatusList()) {
                var next = GenerationPipeline.next(target, parent);
                if (next == null) continue;
                helper.assertTrue(next.targetStatus().getParent() == parent && !next.targetStatus().isAfter(target),
                        "Must not skip a generation or loading step");
                helper.assertTrue(goal.getAccumulatedRadiusOf(parent) == goal.getAccumulatedRadiusOf(next.targetStatus()),
                        "Pipeline must not extend generation into unrequested chunks");
                var earlier = pyramid.getStepTo(parent).directDependencies();
                var later = next.directDependencies();
                for (int i = 1; i < later.size(); i++) {
                    helper.assertTrue(i < earlier.size() && earlier.get(i).isOrAfter(later.get(i)),
                            "Neighbour must be fully available before starting " + next.targetStatus());
                }
            }
        }
        helper.assertTrue(GenerationPipeline.next(ChunkStatus.FULL, ChunkStatus.CARVERS) == null,
                "Features must wait for carvers in neighbouring chunks");
        helper.assertTrue(GenerationPipeline.next(ChunkStatus.FULL, ChunkStatus.BIOMES) == null,
                "Noise must wait for biomes in neighbouring chunks");
        helper.succeed();
    }
}
