package me.nyxia.altum.worldgen.deferred;

/** A lower bound for guaranteed air in one 16 x 12 x 16 aquifer neighbourhood.
 * Only meaningful above sea level with a non-positive final density. */
public interface DryAquifer {
    void altum$enableDryBounds();

    int altum$dryFrom(int x, int y, int z);

    /** A 4 x 8 x 4 noise cell overlaps at most two neighbourhoods in each axis. */
    default boolean altum$dryCell(int x, int base, int z) {
        // X and Z change aquifer grids at block 5 in a chunk. Y changes at 12n - 1.
        int lastX = (x & 15) == 4 ? x + 1 : x;
        int lastZ = (z & 15) == 4 ? z + 1 : z;
        int split = Math.floorDiv(base + 1, 12) * 12 + 11;
        for (int xx = x; xx <= lastX; xx++) {
            for (int zz = z; zz <= lastZ; zz++) {
                if (base < altum$dryFrom(xx, base, zz)) return false;
                if (split < base + 8 && split < altum$dryFrom(xx, split, zz)) return false;
            }
        }
        return true;
    }
}
