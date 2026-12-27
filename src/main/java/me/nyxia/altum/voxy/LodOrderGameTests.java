package me.nyxia.altum.voxy;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("altum")
@PrefixGameTestTemplate(false)
public final class LodOrderGameTests {
    private LodOrderGameTests() {}

    @GameTest(template = "altum_empty")
    public static void movingEdgeAndRetries(GameTestHelper helper) {
        var order = new LodOrder(4);
        var got = new LongOpenHashSet();
        for (var view : new LodOrder.View[]{
                new LodOrder.View(-3, -9, 23, 8, true),
                new LodOrder.View(-2, -8, 23, 8, true),
                new LodOrder.View(-1, -8, 23, 5, true),
                new LodOrder.View(0, -7, 23, 6, false),
                new LodOrder.View(4, 7, 23, 12, true),
                new LodOrder.View(400, -900, 23, 8, true),
                new LodOrder.View(400, -900, 31, 8, false)}) {
            order.move(view);
            var seen = new LongOpenHashSet();
            long distance = -1;
            for (LodOrder.Tile tile; (tile = order.next()) != null;) {
                helper.assertTrue(tile.distance() >= distance, "An LOD tile jumped ahead of a closer tile");
                distance = tile.distance();
                helper.assertTrue(seen.add(ChunkPos.asLong(tile.x(), tile.z())), "Duplicate LOD tile");
                for (int x = tile.x() * 4; x < tile.x() * 4 + 4; x++)
                    for (int z = tile.z() * 4; z < tile.z() * 4 + 4; z++)
                        if (view.includes(x, z)) got.add(ChunkPos.asLong(x, z));
            }
            for (int x = -view.radius(); x <= view.radius(); x++) {
                for (int z = -view.radius(); z <= view.radius(); z++) {
                    int d = x * x + z * z;
                    if (d <= view.keepOut() * view.keepOut() || view.circle() && d > view.radius() * view.radius()) continue;
                    helper.assertTrue(got.contains(ChunkPos.asLong(view.x() + x, view.z() + z)), "Gap behind moving LOD edge");
                }
            }
        }
        helper.assertTrue(order.retry(104, -225) && !order.retry(104, -225), "Retry was lost or duplicated");
        var retry = order.next();
        helper.assertTrue(retry != null && retry.x() == 104 && retry.z() == -225 && order.next() == null,
                "Rejection restarted the entire LOD search");
        helper.succeed();
    }

    @GameTest(template = "altum_empty")
    public static void flightKeepsProgress(GameTestHelper helper) {
        var order = new LodOrder(4);
        order.move(new LodOrder.View(0, 0, 256, 8, true));
        int initial = 0;
        while (order.next() != null) initial++;
        helper.assertTrue(initial > 12000, "Initial disk is incomplete");
        for (int z = 1; z <= 48; z++) {
            order.move(new LodOrder.View(0, z, 256, 8, true));
            int scanned = 0;
            boolean front = false, behind = false;
            for (LodOrder.Tile tile; (tile = order.next()) != null;) {
                scanned++;
                if (tile.x() == 0 && tile.z() == Math.floorDiv(z + 256, 4)) front = true;
                if (tile.x() == 0 && tile.z() == Math.floorDiv(z - 9, 4)) behind = true;
            }
            helper.assertTrue(front && behind, "Missed a strip along the far or near boundary");
            helper.assertTrue(scanned < 300, "Restarted a filled radius-256 disk while flying");
        }
        helper.succeed();
    }
}
