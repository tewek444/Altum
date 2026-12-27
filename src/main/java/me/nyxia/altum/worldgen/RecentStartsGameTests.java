package me.nyxia.altum.worldgen;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("altum")
@PrefixGameTestTemplate(false)
public final class RecentStartsGameTests {
    private RecentStartsGameTests() {}

    @GameTest(template = "altum_empty")
    public static void privateShortLivedStarts(GameTestHelper helper) {
        var starts = new RecentStarts();
        var pos = new ChunkPos(-81, 52);
        var tag = new CompoundTag();
        tag.putString("Status", "minecraft:structure_starts");
        var nested = new CompoundTag();
        nested.putInt("reference", 1);
        tag.put("structures", nested);
        starts.saved(pos, tag);
        nested.putInt("reference", 3);
        var stored = starts.take(pos);
        helper.assertTrue(stored != null && stored.getCompound("structures").getInt("reference") == 1, "Shared mutable NBT");
        helper.assertTrue(starts.take(pos) == null, "A second read must use the region file");
        starts.saved(pos, tag);
        starts.clear();
        helper.assertTrue(starts.take(pos) == null, "An explicit flush must drop previous entries");
        tag.putString("Status", "minecraft:full");
        starts.saved(pos, tag);
        helper.assertTrue(starts.take(pos) == null, "Full chunks must stay on the ordinary read path");
        tag.putString("Status", "minecraft:structure_starts");
        tag.putByteArray("extra", new byte[16384]);
        starts.saved(pos, tag);
        helper.assertTrue(starts.take(pos) == null, "Oversized structure metadata must stay on disk");
        helper.succeed();
    }
}
