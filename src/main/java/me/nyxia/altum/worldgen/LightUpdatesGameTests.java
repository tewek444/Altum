package me.nyxia.altum.worldgen;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.SplittableRandom;
import net.minecraft.core.SectionPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("altum")
@PrefixGameTestTemplate(false)
public final class LightUpdatesGameTests {
    private LightUpdatesGameTests() {}

    @GameTest(template = "altum_empty")
    public static void compareLightNotifications(GameTestHelper helper) {
        var updates = new LightUpdates();
        var expected = new LongOpenHashSet();
        var actual = new LongOpenHashSet();
        var random = new SplittableRandom(42);
        for (int pass = 0; pass < 6; pass++) {
            expected.clear();
            actual.clear();
            updates.clear();
            for (int i = 0; i < 1200; i++) {
                int x = random.nextInt(-2, 3) + ((i >> 7) & 1) * 16;
                int z = random.nextInt(-2, 3) - ((i >> 6) & 1) * 16;
                int y = pass < 2 ? i % 131 - 4 : random.nextInt(-8, 134);
                long pos = SectionPos.asLong(x, y, z);
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) for (int dy = -1; dy <= 1; dy++) {
                    expected.add(SectionPos.offset(pos, dx, dy, dz));
                }
                updates.mark(pos, actual);
                helper.assertTrue(expected.size() == actual.size(), "A light section notification was missed");
            }
            helper.assertTrue(expected.equals(actual), "Light notification sets must agree across swaps");
        }
        helper.succeed();
    }
}
