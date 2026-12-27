package me.nyxia.altum.worldgen.deferred;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("altum")
@PrefixGameTestTemplate(false)
public final class DensityNoiseGameTests {
    private DensityNoiseGameTests() {}

    @GameTest(template = "altum_empty")
    public static void exactNormalNoise(GameTestHelper helper) {
        var random = RandomSource.create(147107);
        double[] edges = {-33554432, -16777216, -16777215.999, -1, -0.0, 0, 1, 16777215.999, 16777216, 33554432};
        for (int first : new int[]{-16, -8, -4, 0}) {
            var noise = NormalNoise.create(random, first, 1.0, 0.0, 0.3, -0.5, 1.0);
            var sampler = new DensityNoise.Sampler(noise);
            var column = new DensityNoise.Column(sampler);
            for (int i = 0; i < 8192; i++) {
                double x = i < edges.length ? edges[i] : (random.nextDouble() - 0.5) * 60_000_000;
                double z = i < edges.length ? -x : (random.nextDouble() - 0.5) * 60_000_000;
                double y = (random.nextDouble() - 0.5) * 8192;
                double expected = noise.getValue(x, y, z);
                double actual = sampler.sample(x, y, z);
                if (Double.doubleToLongBits(expected) != Double.doubleToLongBits(actual))
                    helper.fail("Octave mismatch at " + x + ", " + y + ", " + z);
                for (int dy = 0; dy <= 24; dy += 8) {
                    if (Double.doubleToLongBits(noise.getValue(x, y + dy, z)) != Double.doubleToLongBits(column.sample(x, y + dy, z)))
                        helper.fail("Vertical slice mismatch at " + x + ", " + (y + dy) + ", " + z);
                }
            }
        }
        helper.succeed();
    }
}
