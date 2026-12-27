package me.nyxia.altum.voxy;

import javax.annotation.Nullable;
import net.minecraft.world.level.chunk.ChunkAccess;

/**
 * Set on a LOD worker thread while it places the features of one chunk: the world generation region then serves the
 * in-memory LOD chunks, entities are dropped and features that only reach underground are skipped.
 */
public final class LodContext {
    private LodContext() {}

    private static final ThreadLocal<LodGenerator> CURRENT = new ThreadLocal<>();

    /** Nesting of enter/exit on this thread (the noise of a chunk may be made while another chunk places features). */
    private static final ThreadLocal<int[]> DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    static void enter(LodGenerator generator) {
        CURRENT.set(generator);
        DEPTH.get()[0]++;
    }

    static void exit() {
        if (--DEPTH.get()[0] <= 0) {
            DEPTH.get()[0] = 0;
            CURRENT.remove();
        }
    }

    public static boolean active() {
        return CURRENT.get() != null;
    }

    /**
     * The chunk at x, z for the current LOD pass, or null outside one. For structure starts and references a bare chunk
     * with just those (they are looked up 8 chunks around, which need no terrain).
     */
    @Nullable
    public static ChunkAccess chunk(int x, int z, net.minecraft.world.level.chunk.status.ChunkStatus status) {
        LodGenerator g = CURRENT.get();
        if (g == null) return null;
        if (status == net.minecraft.world.level.chunk.status.ChunkStatus.STRUCTURE_STARTS) return g.startsChunk(x, z);
        if (status == net.minecraft.world.level.chunk.status.ChunkStatus.STRUCTURE_REFERENCES) return g.referencesChunk(x, z);
        return g.chunk(x, z);
    }

    /** Whether a feature at this height of this chunk can be skipped in the current LOD pass. */
    public static boolean skipFeature(ChunkAccess chunk, int y) {
        return active() && LodGenerator.deepFeature(chunk, y);
    }
}
