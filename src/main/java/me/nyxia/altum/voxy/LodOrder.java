package me.nyxia.altum.voxy;

import java.util.BitSet;
import java.util.Comparator;
import java.util.PriorityQueue;

/**
 * A moving, lazy scan of a chunk disk. Each tile row contributes at most two cursors, walking away
 * from the viewer. Scanned tiles stay scanned across moves. Only newly visible strips at the outer
 * edge and behind the view distance reopen tiles. A scan is NOT an acknowledgement of delivery.
 * All mutations belong to the server thread.
 */
final class LodOrder {
    record View(int x, int z, int radius, int keepOut, boolean circle) {
        long distance(int cx, int cz) {
            long dx = cx - x, dz = cz - z;
            return dx * dx + dz * dz;
        }

        boolean contains(int cx, int cz) {
            return circle ? distance(cx, cz) <= (long) radius * radius
                    : Math.max(Math.abs(cx - x), Math.abs(cz - z)) <= radius;
        }

        boolean near(int cx, int cz) {
            return distance(cx, cz) <= (long) keepOut * keepOut;
        }

        boolean includes(int cx, int cz) {
            return contains(cx, cz) && !near(cx, cz);
        }

        /** Horizontal half-width of a row in chunks. -1 denotes an empty row. */
        int extent(int cz) {
            int dz = Math.abs(cz - z);
            if (dz > radius) return -1;
            return circle ? (int) Math.sqrt(radius * radius - dz * dz) : radius;
        }
    }

    record Tile(int x, int z, long distance, int direction) {}

    private final PriorityQueue<Tile> queue = new PriorityQueue<>(Comparator.comparingLong(Tile::distance));
    private final int size;
    private View view;
    private int firstRow, width;
    private BitSet[] rows;

    LodOrder(int size) {
        this.size = size;
    }

    View view() {
        return view;
    }

    void move(View next) {
        if (next.equals(view)) return;
        View old = view;
        BitSet[] previous = rows;
        int previousFirst = firstRow;
        view = next;
        queue.clear();
        // Keep columns in a ring wider than the largest row. A new column always has its bit
        // cleared on entry, so it cannot inherit a scan from the opposite side of the window.
        width = 2 * view.radius / size + 3;
        firstRow = Math.floorDiv(view.z - view.radius, size);
        rows = new BitSet[Math.floorDiv(view.z + view.radius, size) - firstRow + 1];
        for (int i = 0; i < rows.length; i++) {
            int tz = firstRow + i;
            int j = tz - previousFirst;
            if (old == null || old.radius != view.radius || j < 0 || j >= previous.length) {
                rows[i] = new BitSet();
            } else {
                rows[i] = previous[j];
                // Work in chunk coordinates: even a one-chunk move can expose part of an
                // already visited 4x4 tile, including the thin tips of a circle.
                for (int cz = tz * size; cz < (tz + 1) * size; cz++) {
                    int r = view.extent(cz);
                    if (r < 0) continue;
                    int left = view.x - r, right = view.x + r;
                    int before = old.extent(cz);
                    if (before < 0) {
                        clear(rows[i], left, right);
                    } else {
                        clear(rows[i], left, Math.min(right, old.x - before - 1));
                        clear(rows[i], Math.max(left, old.x + before + 1), right);
                    }
                    int dz = Math.abs(cz - old.z);
                    if (dz <= old.keepOut) {
                        int k = (int) Math.sqrt(old.keepOut * old.keepOut - dz * dz);
                        int a = Math.max(left, old.x - k), b = Math.min(right, old.x + k);
                        int now = Math.abs(cz - view.z);
                        if (now > view.keepOut) {
                            clear(rows[i], a, b);
                        } else {
                            int inner = (int) Math.sqrt(view.keepOut * view.keepOut - now * now);
                            clear(rows[i], a, Math.min(b, view.x - inner - 1));
                            clear(rows[i], Math.max(a, view.x + inner + 1), b);
                        }
                    }
                }
            }
            int center = Math.floorDiv(view.x, size);
            advance(center, tz, 1);
            advance(center - 1, tz, -1);
        }
    }

    private void clear(BitSet row, int from, int to) {
        if (from > to) return;
        int a = Math.floorMod(Math.floorDiv(from, size), width);
        int b = Math.floorMod(Math.floorDiv(to, size), width);
        if (a > b) {
            row.clear(a, width);
            a = 0;
        }
        row.clear(a, b + 1);
    }

    /** Find the next unscanned tile in one direction, skipping whole words of completed tiles. */
    private void advance(int tx, int tz, int direction) {
        BitSet row = rows[tz - firstRow];
        int bit = Math.floorMod(tx, width);
        if (direction > 0) {
            int next = row.nextClearBit(bit);
            tx += (next < width ? next : width + row.nextClearBit(0)) - bit;
        } else {
            int next = row.previousClearBit(bit);
            tx += (next >= 0 ? next : row.previousClearBit(width - 1) - width) - bit;
        }
        add(tx, tz, direction);
    }

    private void add(int tx, int tz, int direction) {
        int cx = Math.clamp(view.x, tx * size, tx * size + size - 1);
        int cz = Math.clamp(view.z, tz * size, tz * size + size - 1);
        if (view.contains(cx, cz)) queue.add(new Tile(tx, tz, view.distance(cx, cz), direction));
    }

    /** A rejection or failed job should only repeat its own tile. A move also retains this retry. */
    boolean retry(int tx, int tz) {
        int i = tz - firstRow;
        if (i < 0 || i >= rows.length || !view.contains(
                Math.clamp(view.x, tx * size, tx * size + size - 1),
                Math.clamp(view.z, tz * size, tz * size + size - 1))) return false;
        int bit = Math.floorMod(tx, width);
        if (!rows[i].get(bit)) return false;
        rows[i].clear(bit);
        add(tx, tz, 0);
        return true;
    }

    Tile next() {
        for (Tile tile; (tile = queue.poll()) != null;) {
            var row = rows[tile.z - firstRow];
            int bit = Math.floorMod(tile.x, width);
            // A retry can meet an advancing cursor after a turn.
            if (tile.direction != 0) advance(tile.x + tile.direction, tile.z, tile.direction);
            if (row.get(bit)) continue;
            row.set(bit);
            return tile;
        }
        return null;
    }
}
