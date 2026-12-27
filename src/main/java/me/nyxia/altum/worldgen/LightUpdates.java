package me.nyxia.altum.worldgen;

import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.Arrays;
import net.minecraft.core.SectionPos;

/** Remember which three Y positions were just marked in each nearby section column. */
public final class LightUpdates {
    private final long[] last = new long[16 * 16];

    public LightUpdates() {
        clear();
    }

    public void clear() {
        Arrays.fill(last, Long.MAX_VALUE);
    }

    public void mark(long pos, LongSet affected) {
        int x = SectionPos.x(pos), y = SectionPos.y(pos), z = SectionPos.z(pos);
        for (int dz = z - 1; dz <= z + 1; dz++) {
            for (int dx = x - 1; dx <= x + 1; dx++) {
                int slot = (dx & 15) | ((dz & 15) << 4);
                long previous = last[slot];
                int first = y - 1, end = y + 1;
                if (previous != Long.MAX_VALUE && SectionPos.x(previous) == dx && SectionPos.z(previous) == dz) {
                    int old = SectionPos.y(previous);
                    if (old == y) continue;
                    if (old < y) first = Math.max(first, old + 2);
                    else end = Math.min(end, old - 2);
                }
                for (int sy = first; sy <= end; sy++) affected.add(SectionPos.asLong(dx, sy, dz));
                last[slot] = SectionPos.asLong(dx, y, dz);
            }
        }
    }
}
