package me.nyxia.altum.voxy;

import it.unimi.dsi.fastutil.longs.Long2IntLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import javax.annotation.Nullable;
import me.nyxia.altum.Altum;
import me.nyxia.altum.config.AltumPerformance;
import me.nyxia.altum.worldgen.AltumBiomeSource;
import me.nyxia.altum.worldgen.AltumChunkGenerator;
import me.nyxia.altum.worldgen.AltumDensity;
import me.nyxia.altum.worldgen.StructureProtoChunk;
import me.nyxia.altum.worldgen.ParallelGeneration;
import me.nyxia.altum.worldgen.TerrainEngine;
import me.nyxia.altum.worldgen.deferred.DeepNoise;
import me.nyxia.altum.worldgen.deferred.DeferState;
import me.nyxia.altum.worldgen.deferred.DeferredDepth;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkPyramid;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.WorldGenerationContext;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Altum's LOD service for Voxy, in place of Voxy World Gen, on dedicated servers and in single player alike.
 * <p>
 * A client with Voxy says hello ({@link LodPayloads.Hello}); the server then visits 4x4-chunk tiles in distance order around
 * that player and sends the sections of each chunk the player has not got yet ({@link LodPayloads.Chunk}), which the
 * client hands to its Voxy:
 * <ul>
 *   <li>chunks saved in the world are read from disk, with everything players built;</li>
 *   <li>other chunks are generated in memory, outside Minecraft's chunk system (no tickets, light, server thread or
 *   saving), only as far as LODs need: biomes, the top of the terrain, surface and features. They are never saved:
 *   when a player gets there, the real chunk is generated with the same terrain. A generated chunk is sent once all 8
 *   neighbours have their features too, so trees are not cut at chunk borders;</li>
 *   <li>chunks within a player's view distance are skipped: the client gets the real ones.</li>
 * </ul>
 * What each player got is remembered in {@code <world>/altum/voxy/<uuid>.ack.dat}, so nothing is sent twice. A chunk
 * several players need is generated once.
 */
public final class LodGenerator {
    private static final int TILE = 4;
    /** Generated chunks kept in memory while they wait for neighbours; above this, waiting ones are sent as they are. */
    private final int cacheLimit;
    private final boolean integrated;
    private boolean drainRequested;
    private CompletableFuture<Void> draining;
    // The server thread owns both tile sets. Workers publish completion after releasing the tile.
    private final LongOpenHashSet working = new LongOpenHashSet();
    private final LongOpenHashSet revisit = new LongOpenHashSet();
    private record Completion(long tile, boolean failed) {}
    private final ConcurrentLinkedQueue<Completion> completions = new ConcurrentLinkedQueue<>();
    private long polled, skipped;
    private int lastDistance;
    private static final int MAX_POLLS = 1024;
    private static final int ACK_TIMEOUT = 600;
    private static final int MAX_PARKED = 64;
    private static final int FEATURE_REACH = 32;
    /**
     * Chunks sent to one player per tick at most. Only a safety ceiling (about 20 000 per second): the pace is set by
     * the connection (its writability and {@link #MAX_PENDING}). A ceiling of 64 held fast connections to 1280 per second.
     */
    private static final int SEND_PER_TICK = 1024;
    /** Chunks waiting for one player above which pregeneration waits (the queue holds copies of their sections). */
    private static final int MAX_OUTBOX = 256;
    /**
     * LOD packets handed to one player's connection but not written to the socket yet. Packets sent from the server
     * thread wait as tasks of the network thread, which compresses them; those tasks are not counted by the channel's
     * writability, so without this limit they piled up in memory when the connection was slower than generation.
     */
    private static final int MAX_PENDING = 128;
    private static final boolean LOG = Boolean.getBoolean("altum.logChunkRate");

    @Nullable private static LodGenerator active;

    private final MinecraftServer server;
    private final ServerLevel level;
    private final AltumChunkGenerator generator;
    private final TerrainEngine engine;
    private final SavedChunks saved;
    private final Path dir;
    private final ConcurrentHashMap<UUID, Viewer> viewers = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, CompletableFuture<LodChunk>> chunks = new ConcurrentHashMap<>();
    /**
     * Structure starts by chunk (most chunks have none): found once, without any terrain, as the first step of world
     * generation does. LOD chunks take their references from them, so villages and the like show up in the LODs.
     */
    private final ConcurrentHashMap<Long, java.util.Map<net.minecraft.world.level.levelgen.structure.Structure,
            net.minecraft.world.level.levelgen.structure.StructureStart>> starts = new ConcurrentHashMap<>();
    private static final int MAX_STARTS = 600_000;
    /** Chunks that exist in the world (sent from disk, never get features here). */
    private final ConcurrentHashMap.KeySetView<Long, Boolean> existing = ConcurrentHashMap.newKeySet();
    /** Chunks that were never saved (generated here). */
    private final ConcurrentHashMap.KeySetView<Long, Boolean> unsaved = ConcurrentHashMap.newKeySet();
    private final long[] history = new long[6];
    private final AtomicInteger inFlight = new AtomicInteger();
    private final AtomicLong generated = new AtomicLong();
    private final AtomicLong fromDisk = new AtomicLong();
    private final AtomicLong sent = new AtomicLong();
    @Nullable private ExecutorService pool;
    private int poolThreads;
    private volatile Stats overlay;
    private volatile boolean stopping;
    private int ticks;
    private int nextViewer;

    private LodGenerator(MinecraftServer server, ServerLevel level, AltumChunkGenerator generator, TerrainEngine engine) {
        this.server = server;
        integrated = !server.isDedicatedServer();
        // A tall ProtoChunk retains all its sections and noise buffers, even for an LOD.
        // Leave heap for the renderer and the real chunks around the player.
        cacheLimit = integrated ? (int) Math.clamp(Runtime.getRuntime().maxMemory() >>> 24, 192L, 768L) : 6000;
        this.level = level;
        this.generator = generator;
        this.engine = engine;
        this.saved = new SavedChunks(level);
        this.dir = server.getWorldPath(LevelResource.ROOT).resolve("altum").resolve("voxy");
        overlay = snapshot();
    }

    final class LodChunk {
        final ProtoChunk proto;
        final int top;
        volatile boolean decorated;
        final AtomicBoolean handed = new AtomicBoolean();

        LodChunk(ProtoChunk proto, int top) {
            this.proto = proto;
            this.top = top;
        }
    }

    /** A player who gets LODs: what they got, their search order and the chunks waiting to be sent to them. */
    final class Viewer {
        final UUID id;
        final Path file;
        final LongOpenHashSet got = new LongOpenHashSet();
        record Ready(long distance, LodPayloads.Chunk payload) {}
        final PriorityBlockingQueue<Ready> outbox = new PriorityBlockingQueue<>(64,
                java.util.Comparator.comparingLong(Ready::distance));
        final AtomicInteger pending = new AtomicInteger();
        // Immutable snapshot for the pool. The order and acknowledgements are server-thread only.
        @Nullable volatile LodOrder.View view;
        LodOrder order = new LodOrder(TILE);
        long retryAt;
        final LongOpenHashSet queued = new LongOpenHashSet(); // ready, parked or awaiting, guarded by got
        final ArrayDeque<LodPayloads.Chunk> parked = new ArrayDeque<>();
        final Long2IntLinkedOpenHashMap awaiting = new Long2IntLinkedOpenHashMap();
        volatile boolean finished;

        Viewer(UUID id) {
            this.id = id;
            this.file = dir.resolve(id + ".ack.dat");
            load();
        }

        void move(@Nullable LodOrder.View next) {
            if (java.util.Objects.equals(view, next)) return;
            finished = false;
            if (next != null) order.move(next);
            else order = new LodOrder(TILE);
            synchronized (got) {
                view = next;
                // Reprice useful snapshots. Packets already on the connection retain their reservation.
                var waiting = new ArrayList<>(parked);
                parked.clear();
                for (Ready item : outbox) waiting.add(item.payload);
                outbox.clear();
                for (var payload : waiting) enqueue(payload);
            }
        }

        /** Called with got held and the chunk already reserved. */
        void enqueue(LodPayloads.Chunk payload) {
            var current = view;
            int x = payload.x(), z = payload.z();
            if (current == null || !current.contains(x, z)) {
                queued.remove(ChunkPos.asLong(x, z));
            } else if (current.near(x, z)) {
                // A short detour over the edge of the real view must not waste a ready snapshot.
                if (parked.size() >= MAX_PARKED) {
                    var oldest = parked.removeFirst();
                    queued.remove(ChunkPos.asLong(oldest.x(), oldest.z()));
                }
                parked.addLast(payload);
            } else {
                outbox.add(new Ready(current.distance(x, z), payload));
            }
        }

        boolean wants(int x, int z) {
            var current = view;
            if (current == null || !current.includes(x, z)) return false;
            long key = ChunkPos.asLong(x, z);
            synchronized (got) {
                return !got.contains(key) && !queued.contains(key);
            }
        }

        void retry(int tx, int tz) {
            if (view == null) return;
            if (order.retry(tx, tz)) finished = false;
        }

        void acknowledge(long key, boolean accepted) {
            if (!awaiting.containsKey(key)) return;
            awaiting.remove(key);
            synchronized (got) {
                queued.remove(key);
                if (accepted) got.add(key);
            }
            if (!accepted) {
                retry(Math.floorDiv(ChunkPos.getX(key), TILE), Math.floorDiv(ChunkPos.getZ(key), TILE));
                retryAt = ticks + 40;
            }
        }

        /** Reject empty tiles on the server before spending a worker slot. A loaded real chunk just
         * behind the player can be snapshotted without a disk read or any terrain generation. */
        boolean needsWork(LodOrder.Tile tile) {
            var current = view;
            if (current == null) return false;
            boolean needsWorker = false;
            for (int dx = 0; dx < TILE; dx++) {
                for (int dz = 0; dz < TILE; dz++) {
                    int x = tile.x() * TILE + dx, z = tile.z() * TILE + dz;
                    if (!wants(x, z)) continue;
                    if (Math.max(Math.abs(x - current.x()), Math.abs(z - current.z())) <= current.keepOut() + TILE) {
                        var loaded = level.getChunkSource().getChunkNow(x, z);
                        if (loaded != null) {
                            offer(level, loaded);
                            continue;
                        }
                    }
                    var f = chunks.get(ChunkPos.asLong(x, z));
                    if (f == null || !f.isDone() || f.isCompletedExceptionally() || !f.join().decorated) {
                        needsWorker = true;
                        // Far tiles cannot contain any loaded trailing chunks. Close to the
                        // player, check the rest of the tile before asking for generation.
                        if (tile.distance() > 2L * (current.keepOut() + TILE) * (current.keepOut() + TILE)) return true;
                    }
                }
            }
            return needsWorker;
        }

        private void load() {
            if (!Files.exists(file)) return;
            try (var in = new DataInputStream(new GZIPInputStream(Files.newInputStream(file)))) {
                int n = in.readInt();
                for (int i = 0; i < n; i++) got.add(in.readLong());
            } catch (IOException e) {
                Altum.LOGGER.warn("Altum: could not read {}", file, e);
            }
        }

        void save() {
            long[] keys;
            synchronized (got) {
                keys = got.toLongArray();
            }
            try {
                Files.createDirectories(dir);
                Path tmp = file.resolveSibling(id + ".dat.tmp");
                try (var out = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(tmp)))) {
                    out.writeInt(keys.length);
                    for (long k : keys) out.writeLong(k);
                }
                Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                Altum.LOGGER.warn("Altum: could not write {}", file, e);
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ lifecycle

    public static void onServerStarted(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        ServerLevel overworld = server.overworld();
        if (!(overworld.getChunkSource().getGenerator() instanceof AltumChunkGenerator generator)) return;
        TerrainEngine engine = AltumChunkGenerator.engine(overworld.getChunkSource().randomState());
        if (engine == null) return;
        active = new LodGenerator(server, overworld, generator, engine);
    }

    public static void onServerStopping(ServerStoppingEvent event) {
        LodGenerator g = active;
        active = null;
        if (g == null) return;
        g.stopping = true;
        if (g.pool != null) g.pool.shutdownNow();
        g.viewers.values().forEach(Viewer::save);
    }

    /** A client with Voxy said hello. */
    public static void hello(ServerPlayer player) {
        LodGenerator g = active;
        if (g == null || g.stopping) return;
        g.viewers.computeIfAbsent(player.getUUID(), g::newViewer);
    }

    public static void receipt(ServerPlayer player, long key, boolean accepted) {
        LodGenerator g = active;
        if (g == null) return;
        Viewer v = g.viewers.get(player.getUUID());
        if (v != null) v.acknowledge(key, accepted);
    }

    private Viewer newViewer(UUID id) {
        return new Viewer(id);
    }

    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        unsubscribe(event.getEntity().getUUID());
    }

    public static void unsubscribe(UUID id) {
        LodGenerator g = active;
        if (g == null) return;
        Viewer v = g.viewers.remove(id);
        if (v != null) v.save();
    }

    @Nullable
    public static LodGenerator active() {
        return active;
    }

    /** Why the service does not run (a translation key), or null when it does. */
    @Nullable
    public static String blocker() {
        if (!AltumPerformance.get(AltumPerformance.VOXY_ENABLED)) return "altum.lods.blocked.disabled";
        if (net.neoforged.fml.ModList.get().isLoaded("voxyworldgenv2")) return "altum.lods.blocked.voxy_world_gen";
        return null;
    }

    public static void onTick(ServerTickEvent.Post event) {
        LodGenerator g = active;
        if (g != null && !g.stopping) {
            g.tick();
            if (g.ticks % 5 == 0) g.overlay = g.snapshot();
        }
    }

    private void tick() {
        ticks++;
        if (ticks % 6000 == 0) viewers.values().forEach(Viewer::save);
        if (LOG && ticks % 200 == 0) Altum.LOGGER.info("Altum LODs: {}", status());
        if (ticks % 20 == 0) {
            System.arraycopy(history, 0, history, 1, history.length - 1);
            history[0] = sent.get();
        }
        for (Completion result; (result = completions.poll()) != null;) {
            working.remove(result.tile);
            if (revisit.remove(result.tile) || result.failed) {
                for (Viewer v : viewers.values()) {
                    v.retry(ChunkPos.getX(result.tile), ChunkPos.getZ(result.tile));
                    if (result.failed) v.retryAt = ticks + 40;
                }
            }
        }
        if (blocker() != null || viewers.isEmpty()) return;
        int radius = AltumPerformance.get(AltumPerformance.VOXY_RADIUS);
        boolean circle = AltumPerformance.get(AltumPerformance.VOXY_SHAPE) == AltumPerformance.Shape.CIRCLE;
        long tickNanos = server.getAverageTickTimeNanos();
        for (Viewer v : viewers.values()) {
            ServerPlayer player = server.getPlayerList().getPlayer(v.id);
            if (player == null || player.level() != level) {
                v.move(null);
                continue;
            }
            int distance = Math.min(server.getPlayerList().getViewDistance(), player.requestedViewDistance());
            ChunkPos pos = player.chunkPosition();
            v.move(new LodOrder.View(pos.x, pos.z, radius, distance, circle));
            while (!v.awaiting.isEmpty() && ticks - v.awaiting.get(v.awaiting.firstLongKey()) >= ACK_TIMEOUT)
                v.acknowledge(v.awaiting.firstLongKey(), false);
            if (ticks < v.retryAt) continue;
            var channel = player.connection.getConnection().channel;
            int sendLimit = integrated ? (tickNanos > 42_000_000L ? 12 : 64) : SEND_PER_TICK;
            for (int i = 0; i < sendLimit && v.pending.get() < MAX_PENDING && v.awaiting.size() < MAX_PENDING && (channel == null || channel.isWritable()); i++) {
                var item = v.outbox.poll();
                if (item == null) break;
                var payload = item.payload();
                long key = ChunkPos.asLong(payload.x(), payload.z());
                v.awaiting.put(key, ticks);
                v.pending.incrementAndGet();
                player.connection.send(new net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket(payload),
                        new net.minecraft.network.PacketSendListener() {
                            @Override
                            public void onSuccess() {
                                v.pending.decrementAndGet();
                            }

                            @Override
                            public net.minecraft.network.protocol.Packet<?> onFailure() {
                                v.pending.decrementAndGet();
                                server.execute(() -> receipt(player, key, false));
                                return null;
                            }
                        });
                sent.incrementAndGet();
            }
        }
        // Without generation, players only get the chunks the world makes (see offer).
        if (!AltumPerformance.get(AltumPerformance.VOXY_GENERATE)) return;
        // Hand out tiles, taking turns between players.
        ensurePool();
        // Wait across ticks, never inside a tick. No tile may decorate or borrow a
        // neighbour while the worker is taking the final snapshots and releasing it.
        if (draining != null) {
            if (!draining.isDone()) return;
            draining = null;
        }
        if (drainRequested || chunks.size() >= cacheLimit) {
            if (inFlight.get() != 0) return;
            drainRequested = false;
            draining = CompletableFuture.runAsync(this::evict, pool).exceptionally(error -> {
                Altum.LOGGER.error("Altum: LOD cache cleanup failed", error);
                return null;
            });
            return;
        }
        List<Viewer> list = new ArrayList<>(viewers.values());
        // Reduce pressure when the real world is falling behind. Crossing a chunk border costs no slots.
        int maxInFlight = tickNanos >= 50_000_000L ? 1
                : tickNanos > 42_000_000L ? Math.max(1, poolThreads / 2) : poolThreads;
        int idle = 0;
        int slots = maxInFlight - inFlight.get();
        long deadline = System.nanoTime() + 1_000_000L;
        for (int n = 0; n < MAX_POLLS && slots > 0 && idle < list.size(); n++) {
            if (n > 0 && System.nanoTime() >= deadline) break;
            Viewer v = list.get(Math.floorMod(nextViewer++, list.size()));
            if (v.view == null || v.finished || ticks < v.retryAt || v.awaiting.size() >= MAX_PENDING || v.outbox.size() > MAX_OUTBOX / 2) {
                idle++;
                continue;
            }
            var tile = v.order.next();
            if (tile == null) {
                v.finished = true;
                drainRequested = true;
                idle++;
                continue;
            }
            idle = 0;
            polled++;
            int tx = tile.x(), tz = tile.z();
            long key = ChunkPos.asLong(tx, tz);
            if (working.contains(key)) {
                // A second viewer or a moving edge may need a different subset of the same tile.
                revisit.add(key);
                skipped++;
                continue;
            }
            if (!v.needsWork(tile)) {
                skipped++;
                continue;
            }
            lastDistance = (int) Math.sqrt(tile.distance());
            slots--;
            working.add(key);
            inFlight.incrementAndGet();
            pool.execute(() -> {
                boolean failed = false;
                try {
                    if (!stopping) processTile(tx, tz);
                } catch (Throwable e) {
                    failed = true;
                    Altum.LOGGER.error("Altum: LOD tile {}, {} failed", tx, tz, e);
                } finally {
                    completions.add(new Completion(key, failed));
                    inFlight.decrementAndGet();
                }
            });
        }
    }

    private void ensurePool() {
        int configured = AltumPerformance.get(AltumPerformance.VOXY_THREADS);
        int processors = Runtime.getRuntime().availableProcessors();
        int automatic = integrated ? Math.clamp(processors / 4, 1, 4) : Math.max(1, processors / 2);
        int threads = configured > 0 ? configured : automatic;
        if (pool != null && threads == poolThreads) return;
        if (pool != null) pool.shutdown();
        poolThreads = threads;
        AtomicInteger n = new AtomicInteger();
        pool = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "Altum LOD " + n.incrementAndGet());
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
    }

    // ------------------------------------------------------------------------------------------------ work

    private boolean anyWants(int x, int z) {
        for (Viewer v : viewers.values()) if (v.wants(x, z)) return true;
        return false;
    }

    private void processTile(int tx, int tz) {
        boolean features = AltumPerformance.get(AltumPerformance.VOXY_FEATURES);
        var targets = new ArrayList<ChunkPos>();
        for (int dx = 0; dx < TILE; dx++) {
            for (int dz = 0; dz < TILE; dz++) {
                var pos = new ChunkPos(tx * TILE + dx, tz * TILE + dz);
                if (!anyWants(pos.x, pos.z)) continue;
                long key = pos.toLong();
                if (!unsaved.contains(key)) {
                    var tag = saved.read(pos);
                    if (tag.isPresent()) {
                        var sections = saved.sections(tag.get());
                        if (sections != null) {
                            existing.add(key);
                            deliver(pos, sections);
                            fromDisk.incrementAndGet();
                            continue;
                        }
                    }
                    unsaved.add(key);
                }
                CompletableFuture<LodChunk> known = chunks.get(key);
                if (known != null && known.isDone() && !known.isCompletedExceptionally() && known.join().handed.get()) continue;
                targets.add(pos);
            }
        }
        if (targets.isEmpty()) return;
        if (!features) {
            for (ChunkPos pos : targets) {
                LodChunk c = base(pos);
                c.decorated = true;
                handOver(pos, c);
            }
            return;
        }
        for (ChunkPos pos : targets) {
            if (stopping) return;
            LodChunk c = base(pos);
            if (!c.decorated) decorate(pos);
        }
        for (ChunkPos pos : targets) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) tryHandOver(new ChunkPos(pos.x + dx, pos.z + dz));
            }
        }
    }

    /** Biomes, the top of the noise, lakes and surface of one chunk, in memory. */
    LodChunk base(ChunkPos pos) {
        long key = pos.toLong();
        CompletableFuture<LodChunk> mine = new CompletableFuture<>();
        CompletableFuture<LodChunk> existingFuture = chunks.putIfAbsent(key, mine);
        if (existingFuture != null) return existingFuture.join();
        try {
            LodChunk chunk = generate(pos);
            mine.complete(chunk);
            return chunk;
        } catch (Throwable e) {
            chunks.remove(key);
            mine.completeExceptionally(e);
            throw e;
        }
    }

    /** The structure starts of a chunk (computed once; empty when the world has no structures). */
    private java.util.Map<net.minecraft.world.level.levelgen.structure.Structure, net.minecraft.world.level.levelgen.structure.StructureStart> starts(
            int x, int z) {
        if (starts.size() > MAX_STARTS) starts.clear();
        return starts.computeIfAbsent(ChunkPos.asLong(x, z), key -> {
            if (!level.getServer().getWorldData().worldGenOptions().generateStructures()) return java.util.Map.of();
            var proto = new StructureProtoChunk(new ChunkPos(x, z), level, level.registryAccess().registryOrThrow(Registries.BIOME));
            try {
                generator.createStructures(level.registryAccess(), level.getChunkSource().getGeneratorState(), level.structureManager(), proto,
                        level.getStructureManager());
            } catch (Throwable e) {
                Altum.LOGGER.debug("Altum: LOD structure starts of {} {} failed", x, z, e);
                return java.util.Map.of();
            }
            var found = proto.getAllStarts();
            return found.isEmpty() ? java.util.Map.of() : java.util.Map.copyOf(found);
        });
    }

    /** A bare chunk with the structure starts of x, z (what world generation asks for at {@code STRUCTURE_STARTS}). */
    ChunkAccess startsChunk(int x, int z) {
        var proto = new StructureProtoChunk(new ChunkPos(x, z), level, level.registryAccess().registryOrThrow(Registries.BIOME));
        proto.setAllStarts(starts(x, z));
        proto.setPersistedStatus(ChunkStatus.STRUCTURE_STARTS);
        return proto;
    }

    /** The starts of a chunk and its references to the starts within 8 chunks whose structures reach into it. */
    private void structures(ProtoChunk chunk) {
        ChunkPos pos = chunk.getPos();
        chunk.setAllStarts(starts(pos.x, pos.z));
        int minX = pos.getMinBlockX();
        int minZ = pos.getMinBlockZ();
        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                for (var start : starts(pos.x + dx, pos.z + dz).values()) {
                    if (start.isValid() && start.getBoundingBox().intersects(minX, minZ, minX + 15, minZ + 15)) {
                        chunk.addReferenceForStructure(start.getStructure(), ChunkPos.asLong(pos.x + dx, pos.z + dz));
                    }
                }
            }
        }
    }

    /** A bare chunk with the structure references of x, z (world generation's {@code STRUCTURE_REFERENCES}). */
    ChunkAccess referencesChunk(int x, int z) {
        var proto = new StructureProtoChunk(new ChunkPos(x, z), level, level.registryAccess().registryOrThrow(Registries.BIOME));
        structures(proto);
        proto.setPersistedStatus(ChunkStatus.STRUCTURE_REFERENCES);
        return proto;
    }

    private LodChunk generate(ChunkPos pos) {
        var random = level.getChunkSource().randomState();
        var settings = generator.generatorSettings().value();
        var biomes = level.registryAccess().registryOrThrow(Registries.BIOME);
        var proto = new ProtoChunk(pos, UpgradeData.EMPTY, level, biomes, null);
        structures(proto);
        // The ground adapts to the structures (villages stand on levelled ground), as in the world itself.
        DensityFunctions.BeardifierOrMarker beardifier = DensityFunctions.BeardifierMarker.INSTANCE;
        net.minecraft.world.level.levelgen.Beardifier beard = null;
        if (!proto.getAllReferences().isEmpty()) {
            LodContext.enter(this);
            try {
                StaticCache2D<GenerationChunkHolder> cache = StaticCache2D.create(pos.x, pos.z, 0, (x, z) -> null);
                var region = new WorldGenRegion(level, cache, ChunkPyramid.GENERATION_PYRAMID.getStepTo(ChunkStatus.NOISE), proto);
                beard = net.minecraft.world.level.levelgen.Beardifier.forStructuresInChunk(level.structureManager().forWorldGenRegion(region), pos);
                beardifier = beard;
            } finally {
                LodContext.exit();
            }
        }
        var source = generator.getBiomeSource();
        // The same full-height biome palettes as ordinary generation, including underground overrides.
        if (source instanceof AltumBiomeSource altum && AltumPerformance.fastGeneration()
                && random.sampler().weirdness() instanceof AltumDensity density
                && density.output() == AltumDensity.Output.BIOME && density.engine() == engine) {
            altum.fill(proto, engine, biomes);
        } else {
            DeepNoise.fillBiomes(proto, source, random.sampler(), level.getMinBuildHeight(), level.getMaxBuildHeight());
        }
        int noiseMin = settings.noiseSettings().minY();
        int deferred = DeferredDepth.deferTop(engine, pos);
        int from = deferred == Integer.MIN_VALUE ? noiseMin : deferred;
        int to = AltumChunkGenerator.solidTop(engine, pos, beard, random, settings);
        var fluids = DeepNoise.fluids(settings);
        if (to > from) {
            var noise = DeepNoise.noiseChunk(proto, random, settings, beardifier, fluids, Blender.empty(), from, to);
            DeepNoise.fillWithRocks(proto, noise, settings, from, to, engine);
        }
        if (deferred != Integer.MIN_VALUE) {
            DeferredDepth.placeholder(proto, deferred);
        }
        AltumChunkGenerator.fillLakes(engine, proto, null);
        proto.getOrCreateNoiseChunk(c -> NoiseChunk.forChunk(c, random, DensityFunctions.BeardifierMarker.INSTANCE, settings,
                fluids, Blender.empty()));
        var biomeManager = new BiomeManager((x, y, z) -> source.getNoiseBiome(x, y, z, random.sampler()),
                BiomeManager.obfuscateSeed(level.getSeed()));
        generator.buildSurface(proto, new WorldGenerationContext(generator, level), random, level.structureManager(),
                biomeManager, biomes, Blender.empty());
        me.nyxia.altum.worldgen.SurfaceMosaic.apply(engine, proto);
        proto.setPersistedStatus(ChunkStatus.CARVERS);
        return new LodChunk(proto, from);
    }

    private void decorate(ChunkPos pos) {
        // The features of this chunk read and write the chunks around it.
        LodChunk center = base(pos);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) if (dx != 0 || dz != 0) base(new ChunkPos(pos.x + dx, pos.z + dz));
        }
        ParallelGeneration.withLocks(pos, () -> {
            if (center.decorated) return;
            LodContext.enter(this);
            try {
                Heightmap.primeHeightmaps(center.proto, EnumSet.of(Heightmap.Types.MOTION_BLOCKING,
                        Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Heightmap.Types.OCEAN_FLOOR, Heightmap.Types.WORLD_SURFACE));
                StaticCache2D<GenerationChunkHolder> cache = StaticCache2D.create(pos.x, pos.z, 1, (x, z) -> null);
                var region = new WorldGenRegion(level, cache, ChunkPyramid.GENERATION_PYRAMID.getStepTo(ChunkStatus.FEATURES), center.proto);
                generator.applyBiomeDecoration(region, center.proto, level.structureManager().forWorldGenRegion(region));
            } catch (Throwable e) {
                Altum.LOGGER.debug("Altum: LOD features of {} failed", pos, e);
            } finally {
                LodContext.exit();
            }
            center.decorated = true;
        });
    }

    /** The chunk for a world generation region of the LOD pass (made on demand). */
    ChunkAccess chunk(int x, int z) {
        return base(new ChunkPos(x, z)).proto;
    }

    /** Whether a feature at this height can only matter underground (LODs show the surface). */
    static boolean deepFeature(ChunkAccess chunk, int y) {
        if (y == chunk.getMinBuildHeight()) return false;
        DeferState state = DeferredDepth.state(chunk);
        return state.deferred() && y < state.top() - FEATURE_REACH;
    }

    private void tryHandOver(ChunkPos pos) {
        CompletableFuture<LodChunk> f = chunks.get(pos.toLong());
        if (f == null || !f.isDone() || f.isCompletedExceptionally()) return;
        LodChunk c = f.join();
        if (!c.decorated) return;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                int nx = pos.x + dx;
                int nz = pos.z + dz;
                long key = ChunkPos.asLong(nx, nz);
                if (existing.contains(key)) continue;
                CompletableFuture<LodChunk> n = chunks.get(key);
                boolean decorated = n != null && n.isDone() && !n.isCompletedExceptionally() && n.join().decorated;
                // A neighbour nobody needs now will not get its features here: do not wait for it.
                if (!decorated && anyWants(nx, nz)) return;
            }
        }
        handOver(pos, c);
    }

    private void handOver(ChunkPos pos, LodChunk c) {
        if (!c.handed.compareAndSet(false, true)) return;
        try {
            // A neighbour outside a moving view can still be finishing a cross-chunk feature.
            ParallelGeneration.withLocks(pos, () -> snapshotAndDeliver(pos, c));
        } finally {
            // Failed snapshots must not leave the tile permanently marked as handed off.
            chunks.remove(pos.toLong());
        }
    }

    private void snapshotAndDeliver(ChunkPos pos, LodChunk c) {
        var proto = c.proto;
        var sections = new ArrayList<LodPayloads.Section>();
        for (int i = 0; i < proto.getSectionsCount(); i++) {
            var section = proto.getSection(i);
            if (section.hasOnlyAir()) continue;
            int sectionY = proto.getSectionYFromSectionIndex(i);
            // The placeholder depth: one section under the deferred top is enough to close cave mouths in the LODs.
            if ((sectionY + 1) * 16 <= c.top - 16) continue;
            sections.add(new LodPayloads.Section(sectionY, copy(section)));
        }
        deliver(pos, sections);
        generated.incrementAndGet();
    }

    /** Queues the sections of a chunk for every player who needs them. */
    private void deliver(ChunkPos pos, List<LodPayloads.Section> sections) {
        LodPayloads.Chunk payload = null;
        long key = pos.toLong();
        for (Viewer v : viewers.values()) {
            synchronized (v.got) {
                var view = v.view;
                if (view == null || !view.contains(pos.x, pos.z) || v.got.contains(key) || !v.queued.add(key)) continue;
                if (payload == null) payload = new LodPayloads.Chunk(level.dimension().location(), pos.x, pos.z, sections);
                v.enqueue(payload);
            }
        }
    }

    /** Whether some player's queue of LODs is full: pregeneration then waits for it to be sent. */
    public static boolean backlogged() {
        LodGenerator g = active;
        if (g == null) return false;
        for (Viewer v : g.viewers.values()) if (v.view != null && v.outbox.size() > MAX_OUTBOX) return true;
        return false;
    }

    /** A copy of a section to send: payloads are encoded on the network thread, while the chunk may still change. */
    @SuppressWarnings("unchecked")
    private static net.minecraft.world.level.chunk.LevelChunkSection copy(net.minecraft.world.level.chunk.LevelChunkSection section) {
        // getBiomes() is read-only by type but a PalettedContainer in fact; recreate() would give an empty container of
        // one biome (that was the bug: every LOD section had a single biome, so grass, foliage and water had the wrong tint).
        var biomes = section.getBiomes();
        var copied = biomes instanceof net.minecraft.world.level.chunk.PalettedContainer<?> container
                ? (net.minecraft.world.level.chunk.PalettedContainer<net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>>) container.copy()
                : biomes.recreate();
        return new net.minecraft.world.level.chunk.LevelChunkSection(section.getStates().copy(), copied);
    }

    /** A chunk the world has just generated (pregeneration): its sections go to every player who needs them. */
    public static void offer(ServerLevel level, ChunkAccess chunk) {
        LodGenerator g = active;
        if (g == null || g.stopping || level != g.level || g.viewers.isEmpty() || blocker() != null) return;
        int floor = DeferredDepth.placeholderTop(chunk);
        var sections = new ArrayList<LodPayloads.Section>();
        for (int i = 0; i < chunk.getSectionsCount(); i++) {
            var section = chunk.getSection(i);
            if (section.hasOnlyAir()) continue;
            int sectionY = chunk.getSectionYFromSectionIndex(i);
            if (floor != Integer.MIN_VALUE && (sectionY + 1) * 16 <= floor - 16) continue;
            sections.add(new LodPayloads.Section(sectionY, copy(section)));
        }
        ChunkPos pos = chunk.getPos();
        g.unsaved.remove(pos.toLong());
        g.existing.add(pos.toLong());
        g.deliver(pos, sections);
    }

    /** At the end of a search (or when memory fills up), send chunks still waiting for neighbours as they are. */
    private void flush() {
        for (var e : chunks.entrySet()) {
            var f = e.getValue();
            if (f.isDone() && !f.isCompletedExceptionally() && f.join().decorated) handOver(new ChunkPos(e.getKey()), f.join());
        }
    }

    private void evict() {
        flush();
        chunks.entrySet().removeIf(e -> e.getValue().isDone());
    }

    // ------------------------------------------------------------------------------------------------ commands, F3

    /** Forgets what was sent (to one player, or to everyone when null), so their LODs are sent again. */
    public int reset(@Nullable UUID player) {
        int n = 0;
        for (Viewer v : viewers.values()) {
            if (player != null && !player.equals(v.id)) continue;
            synchronized (v.got) {
                v.got.clear();
            }
            v.order = new LodOrder(TILE);
            if (v.view != null) v.order.move(v.view);
            v.finished = false;
            v.save();
            n++;
        }
        if (player == null) {
            try (var files = Files.list(dir)) {
                files.filter(f -> f.toString().endsWith(".dat")).forEach(f -> {
                    try {
                        Files.deleteIfExists(f);
                    } catch (IOException ignored) {
                        // Left over: it only means those LODs are not sent again.
                    }
                });
            } catch (IOException ignored) {
                // No folder yet.
            }
        }
        return n;
    }

    public String status() {
        String blocker = blocker();
        return String.format(java.util.Locale.ROOT,
                "%s; игроков с Voxy: %d; отправлено %d (%.0f в секунду), из них сгенерировано %d и прочитано с диска %d;"
                        + " в работе %d плиток, в памяти %d чанков, потоков %d, радиус %d;"
                        + " проверено плиток %d, пропущено %d, последний запрос в %d ч.",
                blocker == null ? "работает" : "не работает: " + net.minecraft.network.chat.Component.translatable(blocker).getString(),
                viewers.size(), sent.get(), perSecond(), generated.get(), fromDisk.get(), inFlight.get(), chunks.size(), poolThreads,
                AltumPerformance.get(AltumPerformance.VOXY_RADIUS), polled, skipped, lastDistance);
    }

    private double perSecond() {
        return (history[0] - history[history.length - 1]) / (double) (history.length - 1);
    }

    /** For the F3 overlay of the host. */
    public record Stats(String state, long sent, double perSecond, int viewers, int inFlight, int cached, int radius, boolean circle, int threads,
                        long polled, long skipped, int lastDistance) {}

    public Stats stats() {
        return server.isSameThread() ? snapshot() : overlay;
    }

    /** Read the mutable acknowledgement ledger and rate history only on the server thread. */
    private Stats snapshot() {
        String blocker = blocker();
        boolean allDone = !viewers.isEmpty() && !drainRequested && draining == null && inFlight.get() == 0
                && viewers.values().stream().allMatch(v -> v.finished && v.outbox.isEmpty() && v.awaiting.isEmpty());
        String state = blocker != null ? blocker : viewers.isEmpty() ? "idle" : allDone ? "done" : "running";
        return new Stats(state, sent.get(), perSecond(), viewers.size(), inFlight.get(), chunks.size(),
                AltumPerformance.get(AltumPerformance.VOXY_RADIUS),
                AltumPerformance.get(AltumPerformance.VOXY_SHAPE) == AltumPerformance.Shape.CIRCLE, poolThreads, polled, skipped, lastDistance);
    }
}
