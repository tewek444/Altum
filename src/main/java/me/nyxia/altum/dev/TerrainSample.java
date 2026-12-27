package me.nyxia.altum.dev;

import me.nyxia.altum.Altum;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * {@code /altum sample <name> <x> <z> <radius> <step>}: the ground height (water ignored) of a square grid of
 * columns, asked from the overworld's generator without generating chunks, so it works in any world: ours, vanilla or a
 * datapack. Written to {@code <world>/altum-samples/<name>.bin} for the terrain comparisons (tools/terrain_stats.py).
 * Format, big-endian: magic "EWHS", version, centre x, centre z, radius, step, sea level, min y, side; then side * side
 * shorts, row by row along x (z outer).
 */
public final class TerrainSample {
    private TerrainSample() {}

    private static volatile boolean running;

    public static int run(CommandSourceStack source, String name, int centerX, int centerZ, int radius, int step) {
        if (running) {
            source.sendFailure(Component.literal("A sample is already running"));
            return 0;
        }
        if (!name.matches("[a-z0-9_-]+")) {
            source.sendFailure(Component.literal("Name: lowercase letters, digits, - and _ only"));
            return 0;
        }
        ServerLevel level = source.getServer().overworld();
        var generator = level.getChunkSource().getGenerator();
        var random = level.getChunkSource().randomState();
        int side = 2 * (radius / step) + 1;
        Path file = source.getServer().getWorldPath(LevelResource.ROOT).resolve("altum-samples").resolve(name + ".bin");
        short[] heights = new short[side * side];
        running = true;
        source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "Sampling %d x %d columns to %s", side, side, file)), true);
        Thread thread = new Thread(() -> {
            long start = System.nanoTime();
            ExecutorService pool = Executors.newFixedThreadPool(4, r -> {
                Thread t = new Thread(r, "Altum sample");
                t.setDaemon(true);
                t.setPriority(Thread.MIN_PRIORITY);
                return t;
            });
            AtomicInteger rows = new AtomicInteger();
            try {
                for (int j = 0; j < side; j++) {
                    int row = j;
                    pool.execute(() -> {
                        int z = centerZ - radius + row * step;
                        for (int i = 0; i < side; i++) {
                            int x = centerX - radius + i * step;
                            heights[row * side + i] = (short) generator.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, level, random);
                        }
                        int done = rows.incrementAndGet();
                        if (done % Math.max(1, side / 10) == 0) {
                            Altum.LOGGER.info("Altum sample {}: {}%", name, 100 * done / side);
                        }
                    });
                }
                pool.shutdown();
                pool.awaitTermination(1, TimeUnit.DAYS);
                Files.createDirectories(file.getParent());
                try (var out = new DataOutputStream(new java.io.BufferedOutputStream(Files.newOutputStream(file)))) {
                    out.writeBytes("EWHS");
                    out.writeInt(1);
                    out.writeInt(centerX);
                    out.writeInt(centerZ);
                    out.writeInt(radius);
                    out.writeInt(step);
                    out.writeInt(generator.getSeaLevel());
                    out.writeInt(generator.getMinY());
                    out.writeInt(side);
                    for (short h : heights) out.writeShort(h);
                }
                Altum.LOGGER.info("Altum sample {} done in {} s: {}", name, (System.nanoTime() - start) / 1_000_000_000L, file);
            } catch (IOException | InterruptedException | RuntimeException e) {
                Altum.LOGGER.error("Altum sample {} failed", name, e);
            } finally {
                pool.shutdownNow();
                running = false;
            }
        }, "Altum sample");
        thread.setDaemon(true);
        thread.start();
        return 1;
    }
}
