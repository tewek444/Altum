package me.nyxia.altum.worldgen;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import net.minecraft.Util;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.WorldGenContext;

/** Runs generation steps of Altum levels on the worker pool instead of the serial worldgen mailbox. */
public final class ParallelGeneration {
    private ParallelGeneration() {}

    /** {@code performance.fast_generation}, or {@code -Daltum.parallelSteps}. */
    public static boolean enabled() {
        String override = System.getProperty("altum.parallelSteps");
        return override != null ? Boolean.parseBoolean(override) : me.nyxia.altum.config.AltumPerformance.fastGeneration();
    }

    private static final AtomicInteger PREFETCH = new AtomicInteger();
    private static final int PREFETCH_LIMIT = Runtime.getRuntime().availableProcessors() * 8;

    /**
     * Overlap the seed-only column calculations with the structure phase. No chunk, biome,
     * registry or heightmap is touched on this path. Results live in the regular bounded
     * TerrainEngine tile cache. The normal generator does not wait on these optional jobs.
     */
    public static void prepareColumns(TerrainEngine engine, ChunkPos pos) {
        if (!enabled() || PREFETCH.get() >= PREFETCH_LIMIT) return;
        PREFETCH.incrementAndGet();
        try {
            Util.backgroundExecutor().execute(() -> {
                try {
                    int x = pos.getMinBlockX();
                    int z = pos.getMinBlockZ();
                    for (int dz = 0; dz < 16; dz++) {
                        for (int dx = 0; dx < 16; dx++) engine.column(x + dx, z + dz);
                    }
                } finally {
                    PREFETCH.decrementAndGet();
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException shutdown) {
            PREFETCH.decrementAndGet();
        }
    }

    private static final int STRIPES = 1024;
    private static final java.util.concurrent.locks.ReentrantLock[] LOCKS = new java.util.concurrent.locks.ReentrantLock[STRIPES];
    static {
        for (int i = 0; i < STRIPES; i++) LOCKS[i] = new java.util.concurrent.locks.ReentrantLock();
    }

    /**
     * Features write up to one chunk around their own: runs them on the worker pool while holding the locks of the 3x3
     * chunks they may touch (taken in a fixed order, so two neighbours never deadlock), which is all the exclusion the
     * serial mailbox gave them.
     */
    public static CompletableFuture<ChunkAccess> asyncLocked(WorldGenContext context, ChunkPos pos,
                                                             Supplier<CompletableFuture<ChunkAccess>> step) {
        if (!(context.generator() instanceof AltumChunkGenerator)) return step.get();
        // An operator may switch modes while neighbouring jobs or a Voxy worker still hold this area.
        if (!enabled()) return withLocks(stripes(pos), step);
        Decoration job = new Decoration(stripes(pos), step, new CompletableFuture<>());
        boolean ready;
        synchronized (waiting) {
            ready = reserve(job);
            if (!ready) waiting.add(job);
        }
        if (ready) job.start();
        return job.result;
    }

    // Do not occupy a worker while a neighbouring feature is writing. Otherwise a handful
    // of adjacent chunks can park the entire worker pool, including terrain and lighting.
    // These reservations are for dispatch only. The actual locks also cover Voxy workers.
    private static final ArrayList<Decoration> waiting = new ArrayList<>();
    private static final boolean[] active = new boolean[STRIPES];

    private record Decoration(int[] slots, Supplier<CompletableFuture<ChunkAccess>> step,
                              CompletableFuture<ChunkAccess> result) {
        void start() {
            try {
                submit(() -> withLocks(slots, step)).whenComplete(this::finish);
            } catch (Throwable failure) {
                finish(null, failure);
            }
        }

        void finish(ChunkAccess chunk, Throwable failure) {
            // The completion may initialize this chunk's sky sources immediately.
            // Keep the reservation until it has taken its snapshot. Future completion
            // runs outside the waiting-list lock and never joins a lighting future.
            if (failure == null) result.complete(chunk);
            else result.completeExceptionally(failure);
            ArrayList<Decoration> ready = null;
            synchronized (waiting) {
                for (int slot : slots) active[slot] = false;
                for (var it = waiting.iterator(); it.hasNext();) {
                    Decoration next = it.next();
                    if (reserve(next)) {
                        it.remove();
                        if (ready == null) ready = new ArrayList<>();
                        ready.add(next);
                    }
                }
            }
            if (ready != null) ready.forEach(Decoration::start);
        }
    }

    /** Called under the waiting-list lock. Give the oldest waiting job first claim
     * on its area so a continuous stream of new requests cannot starve it. */
    private static boolean reserve(Decoration job) {
        Decoration first = waiting.isEmpty() ? null : waiting.getFirst();
        for (int slot : job.slots) {
            if (active[slot] || (first != null && first != job && Arrays.binarySearch(first.slots, slot) >= 0)) return false;
        }
        for (int slot : job.slots) active[slot] = true;
        return true;
    }

    /** Runs {@code body} holding the locks of the 3x3 chunks around {@code pos}. */
    public static void withLocks(ChunkPos pos, Runnable body) {
        withLocks(stripes(pos), () -> {
            body.run();
            return null;
        });
    }

    private static int[] stripes(ChunkPos pos) {
        int[] stripes = new int[9];
        int n = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                stripes[n++] = ((pos.x + dx) & 31) | (((pos.z + dz) & 31) << 5);
            }
        }
        Arrays.sort(stripes);
        return stripes;
    }

    private static <T> T withLocks(int[] stripes, Supplier<T> body) {
        for (int stripe : stripes) LOCKS[stripe].lock();
        try {
            return body.get();
        } finally {
            for (int i = stripes.length - 1; i >= 0; i--) LOCKS[stripes[i]].unlock();
        }
    }

    public static CompletableFuture<ChunkAccess> async(WorldGenContext context, Supplier<CompletableFuture<ChunkAccess>> step) {
        if (!enabled() || !(context.generator() instanceof AltumChunkGenerator)) return step.get();
        return submit(step);
    }

    /**
     * Runs a step on the worker pool as a plain task. Not {@code CompletableFuture.supplyAsync}: its tasks are ones a
     * worker blocked in {@code join()} runs itself while waiting, so a step waiting for the stronghold rings of a new
     * world ran the next step on the same stack, which waited too, and so on until the stack overflowed (and a feature
     * step holding its locks could run another one inside them).
     */
    private static CompletableFuture<ChunkAccess> submit(Supplier<CompletableFuture<ChunkAccess>> step) {
        CompletableFuture<CompletableFuture<ChunkAccess>> started = new CompletableFuture<>();
        Util.backgroundExecutor().execute(() -> {
            try {
                started.complete(step.get());
            } catch (Throwable e) {
                started.completeExceptionally(e);
            }
        });
        return started.thenCompose(f -> f);
    }
}
