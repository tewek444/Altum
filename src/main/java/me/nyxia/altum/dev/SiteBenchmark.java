package me.nyxia.altum.dev;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.annotation.Nullable;
import me.nyxia.altum.Altum;
import me.nyxia.altum.worldgen.AltumChunkGenerator;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Site benchmark: generates a square of fresh chunks around each listed site, one run after another, fully (biomes,
 * noise, surface, carvers, features, light) through the normal chunk system, and reports wall and CPU time per chunk.
 * Unlike {@link GenerationBenchmark} (nine squares east of the player), every run is placed on a chosen biome or
 * landscape, so speeds can be compared between them. Meant for a dedicated server without players; stops the server
 * when all runs are done.
 *
 * <p>Enabled with {@code -Daltum.siteBench.sites=<file>} ({@code gradlew runServer -PsiteBench=<file>}). The sites
 * file has one run per line: {@code label;biome;centerChunkX;centerChunkZ;warmup} ({@code warmup} is 0 or 1; lines
 * starting with # are ignored). Other properties: {@code altum.siteBench.radius} (chunks around the centre, default
 * 3 = 7x7), {@code altum.siteBench.out} (CSV file), {@code altum.siteBench.waitTicks} (ticks after start
 * before the first run) and {@code altum.siteBench.cooldownTicks} (pause between runs). Use a fresh world for every
 * benchmark session: chunks already on disk would be loaded instead of generated.
 */
public final class SiteBenchmark {
    private SiteBenchmark() {}

    private static final String SITES_PROPERTY = "altum.siteBench.sites";
    private static final String OUT_PROPERTY = "altum.siteBench.out";
    private static final TicketType<ChunkPos> TICKET = TicketType.create("altum_site_bench", Comparator.comparingLong(ChunkPos::toLong));
    private static final long TIMEOUT_NANOS = 10L * 60 * 1_000_000_000L;
    private static final int STARTUP_TICKS = Integer.getInteger("altum.siteBench.waitTicks", 100);
    private static final int COOLDOWN_TICKS = Integer.getInteger("altum.siteBench.cooldownTicks", 40);
    /** How long to wait for the chunks of the finished run to unload (and be saved) before the next run starts. */
    private static final int DRAIN_TICKS = Integer.getInteger("altum.siteBench.drainTicks", 400);
    private static final int RADIUS = Integer.getInteger("altum.siteBench.radius", 3);
    private static final String CSV_HEADER = "label,biome,center_chunk_x,center_chunk_z,center_block_x,center_block_z,radius_chunks,"
            + "chunks,warmup,run,run_total,seconds,chunks_per_second,ms_per_chunk,cpu_ms_per_chunk,busy_cores,threads,finished_at_ms,generator,structures\n";

    private record Site(String label, String biome, int chunkX, int chunkZ, boolean warmup) {}

    private static final class Run {
        final Site site;
        final ServerLevel level;
        final List<ChunkPos> chunks;
        final List<ChunkPos> pending;
        final long startNanos;
        final long cpuStartNanos;
        final int index;
        final int total;
        final int baselineLoaded;

        Run(Site site, ServerLevel level, List<ChunkPos> chunks, int index, int total, int baselineLoaded) {
            this.site = site;
            this.level = level;
            this.chunks = chunks;
            this.pending = new ArrayList<>(chunks);
            this.startNanos = System.nanoTime();
            this.cpuStartNanos = cpuNanos();
            this.index = index;
            this.total = total;
            this.baselineLoaded = baselineLoaded;
        }
    }

    private static boolean initialised;
    private static boolean done;
    private static List<Site> sites = List.of();
    private static Path out;
    private static int ticksSeen;
    private static int cooldown;
    private static int nextSite;
    private static int drainBaseline = -1;
    private static int drainTicks;
    @Nullable
    private static Run active;

    public static void tick(ServerTickEvent.Post event) {
        if (done || System.getProperty(SITES_PROPERTY) == null) return;
        MinecraftServer server = event.getServer();
        ServerLevel level = server.overworld();
        if (level == null || !(level.getChunkSource().getGenerator() instanceof AltumChunkGenerator)) return;
        try {
            if (!initialised) initialise(server);
            if (done) return;
            if (++ticksSeen < STARTUP_TICKS) return;
            if (active != null) {
                tickRun();
                return;
            }
            // Between runs wait until the previous run's chunks have unloaded (and so been serialized for saving):
            // otherwise the server thread saves them during the next run and steals wall time from it.
            if (drainBaseline >= 0) {
                int loaded = level.getChunkSource().getLoadedChunksCount();
                if (loaded > drainBaseline && ++drainTicks < DRAIN_TICKS) return;
                if (loaded > drainBaseline) {
                    Altum.LOGGER.warn("Altum site benchmark: {} chunks still loaded after {} ticks", loaded - drainBaseline, drainTicks);
                }
                drainBaseline = -1;
                cooldown = COOLDOWN_TICKS;
                return;
            }
            if (cooldown > 0) {
                cooldown--;
                return;
            }
            if (nextSite >= sites.size()) {
                Altum.LOGGER.info("Altum site benchmark: all {} runs done", sites.size());
                done = true;
                server.halt(false);
                return;
            }
            start(level, sites.get(nextSite), nextSite + 1, sites.size());
            nextSite++;
        } catch (RuntimeException e) {
            Altum.LOGGER.error("Altum site benchmark failed", e);
            done = true;
            server.halt(false);
        }
    }

    private static void initialise(MinecraftServer server) {
        initialised = true;
        Path file = Path.of(System.getProperty(SITES_PROPERTY));
        sites = loadSites(file);
        out = Path.of(System.getProperty(OUT_PROPERTY, "site-bench.csv")).toAbsolutePath();
        Altum.LOGGER.info("Altum site benchmark: {} runs ({} warmup) from {}, radius {} chunks ({} chunks per run), {} CPUs, output {}",
                sites.size(), sites.stream().filter(Site::warmup).count(), file.toAbsolutePath(), RADIUS, (2 * RADIUS + 1) * (2 * RADIUS + 1),
                Runtime.getRuntime().availableProcessors(), out);
        try {
            if (out.getParent() != null) Files.createDirectories(out.getParent());
            Files.writeString(out, CSV_HEADER, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
        } catch (IOException e) {
            Altum.LOGGER.error("Altum site benchmark: cannot write {}", out, e);
            done = true;
            server.halt(false);
        }
    }

    private static List<Site> loadSites(Path file) {
        try {
            var result = new ArrayList<Site>();
            for (String raw : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String line = raw.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] p = line.split(";");
                if (p.length < 4) throw new IllegalArgumentException("Bad site line: " + raw);
                boolean warmup = p.length > 4 && (p[4].trim().equals("1") || p[4].trim().equalsIgnoreCase("true"));
                result.add(new Site(p[0].trim(), p[1].trim(), Integer.parseInt(p[2].trim()), Integer.parseInt(p[3].trim()), warmup));
            }
            if (result.isEmpty()) throw new IllegalArgumentException("No sites in " + file);
            return List.copyOf(result);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void start(ServerLevel level, Site site, int index, int total) {
        var chunks = new ArrayList<ChunkPos>();
        for (int dx = -RADIUS; dx <= RADIUS; dx++) {
            for (int dz = -RADIUS; dz <= RADIUS; dz++) chunks.add(new ChunkPos(site.chunkX + dx, site.chunkZ + dz));
        }
        int baseline = level.getChunkSource().getLoadedChunksCount();
        // Ask for the chunks around the centre; the chunk system generates them in parallel like any explored area.
        for (ChunkPos pos : chunks) level.getChunkSource().addRegionTicket(TICKET, pos, 0, pos);
        active = new Run(site, level, chunks, index, total, baseline);
    }

    private static void tickRun() {
        Run run = active;
        run.pending.removeIf(pos -> run.level.getChunkSource().getChunkNow(pos.x, pos.z) != null);
        int total = run.chunks.size();
        int finished = total - run.pending.size();
        long elapsed = System.nanoTime() - run.startNanos;
        long finishedAtMillis = System.currentTimeMillis();
        boolean timedOut = elapsed > TIMEOUT_NANOS;
        if (finished < total && !timedOut) return;
        // Valid structure starts in the generated chunks (villages, outposts, trail ruins are jigsaw structures and
        // can dominate a run's wall time through their height searches).
        var structureCounts = new TreeMap<String, Integer>();
        var structureRegistry = run.level.registryAccess().registryOrThrow(Registries.STRUCTURE);
        for (ChunkPos pos : run.chunks) {
            LevelChunk chunk = run.level.getChunkSource().getChunkNow(pos.x, pos.z);
            if (chunk == null) continue;
            for (var entry : chunk.getAllStarts().entrySet()) {
                if (!entry.getValue().isValid()) continue;
                ResourceLocation id = structureRegistry.getKey(entry.getKey());
                structureCounts.merge(id == null ? "?" : id.toString(), 1, Integer::sum);
            }
        }
        String structures = structureCounts.isEmpty() ? "-"
                : structureCounts.entrySet().stream().map(e -> e.getKey() + "*" + e.getValue()).collect(Collectors.joining(";"));
        for (ChunkPos pos : run.chunks) run.level.getChunkSource().removeRegionTicket(TICKET, pos, 0, pos);
        active = null;
        drainBaseline = run.baselineLoaded;
        drainTicks = 0;

        double seconds = elapsed / 1e9;
        double cpuMs = (cpuNanos() - run.cpuStartNanos) / 1e6;
        int threads = Runtime.getRuntime().availableProcessors();
        int counted = Math.max(1, finished);
        double chunksPerSecond = finished / seconds;
        double msPerChunk = seconds * 1000 / counted;
        double cpuMsPerChunk = cpuMs / counted;
        double busyCores = cpuMs / 1000 / seconds;
        Site site = run.site;
        String result = String.format(Locale.ROOT,
                "%s%s [%s] run %d/%d, chunk (%d, %d) blocks (%d, %d): %d/%d chunks in %.2f s = %.1f chunks/s (%.2f ms per chunk wall, %d CPUs; %.1f ms CPU per chunk, %.2f cores busy; structures %s)%s",
                site.warmup ? "warmup " : "", site.label, site.biome, run.index, run.total, site.chunkX, site.chunkZ,
                site.chunkX * 16 + 8, site.chunkZ * 16 + 8, finished, total, seconds, chunksPerSecond, msPerChunk, threads,
                cpuMsPerChunk, busyCores, structures, timedOut ? " TIMED OUT" : "");
        Altum.LOGGER.info("Altum site benchmark: {}", result);
        String row = String.format(Locale.ROOT, "%s,%s,%d,%d,%d,%d,%d,%d,%d,%d,%d,%.4f,%.3f,%.4f,%.4f,%.4f,%d,%d,%s,%s%n",
                site.label, site.biome, site.chunkX, site.chunkZ, site.chunkX * 16 + 8, site.chunkZ * 16 + 8, RADIUS, total,
                site.warmup ? 1 : 0, run.index, run.total, seconds, chunksPerSecond, msPerChunk, cpuMsPerChunk, busyCores, threads,
                finishedAtMillis, run.level.getChunkSource().getGenerator().getClass().getSimpleName(), structures);
        try {
            Files.writeString(out, row, StandardCharsets.UTF_8, StandardOpenOption.APPEND);
        } catch (IOException e) {
            Altum.LOGGER.error("Altum site benchmark: cannot append to {}", out, e);
        }
    }

    /** CPU time of the whole process (all threads), in nanoseconds. */
    private static long cpuNanos() {
        var os = java.lang.management.ManagementFactory.getOperatingSystemMXBean();
        return os instanceof com.sun.management.OperatingSystemMXBean sun ? sun.getProcessCpuTime() : 0;
    }
}
