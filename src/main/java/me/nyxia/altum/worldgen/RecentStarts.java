package me.nyxia.altum.worldgen;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import org.jetbrains.annotations.Nullable;

/**
 * A moving generation area often reads a neighbour just after its structure start
 * has reached disk. Keep one private copy for that next read. An instance belongs
 * to one region storage and is used only by the I/O mailbox, below pending writes.
 */
public final class RecentStarts {
    public interface Storage {
        void altum$cacheStarts();
    }

    private static final int CAPACITY = 2048;
    private static final int MAX_BYTES = 8192;
    private final Long2ObjectLinkedOpenHashMap<CompoundTag> tags = new Long2ObjectLinkedOpenHashMap<>();

    public void saved(ChunkPos pos, @Nullable CompoundTag tag) {
        if (tag == null || !"minecraft:structure_starts".equals(tag.getString("Status"))
                || !tag.getList("sections", 10).isEmpty() || tag.sizeInBytes() > MAX_BYTES) return;
        tags.putAndMoveToFirst(pos.toLong(), tag.copy());
        if (tags.size() > CAPACITY) tags.removeLast();
    }

    @Nullable
    public CompoundTag take(ChunkPos pos) {
        return tags.remove(pos.toLong());
    }

    public void clear() {
        tags.clear();
    }
}
