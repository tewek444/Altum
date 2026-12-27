package me.nyxia.altum.dev;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import me.nyxia.altum.config.AltumSettings;
import me.nyxia.altum.worldgen.BiomeCatalog;
import me.nyxia.altum.worldgen.EngineSeed;
import me.nyxia.altum.worldgen.TerrainEngine;
import net.minecraft.core.BlockPos;

/**
 * Headless picker for {@link SiteBenchmark}: without starting Minecraft, looks around a seed point for chunk-aligned
 * squares (2R+1 chunks each) where the target biome covers as much as possible, and writes them with landscape
 * statistics (heights, water share, deferred-generation top). Run with {@code gradlew pickBenchSites}.
 *
 * <p>Properties: {@code altum.pick.seed} (default 42), {@code altum.pick.radius} (default 3 = 7x7 chunks),
 * {@code altum.pick.want} (centres per biome, default 3), {@code altum.pick.search} (blocks around the seed
 * point, default 512), {@code altum.pick.minSep} (minimum Chebyshev distance in chunks between chosen centres,
 * default 2R+10), {@code altum.pick.minPurity} (default 0.65), {@code altum.pick.maxEval} (dense evaluations per
 * biome, default 120), {@code altum.pick.biomes} (comma-separated BiomeCatalog paths),
 * {@code altum.pick.seeds} ({@code biome=x,z;biome=x,z}; biomes without one are located with TerrainEngine#locate)
 * and {@code altum.pick.out}.
 */
public final class SitePicker {
    private SitePicker() {}

    private static final class Stats {
        int chunkX, chunkZ;
        double purity;
        String others = "";
        double heightMin, heightMean, heightMax, water;
        double deferMean;
        int deferMin, deferMax;
    }

    public static void main(String[] args) throws IOException {
        long seed = Long.parseLong(System.getProperty("altum.pick.seed", "42"));
        int radius = Integer.parseInt(System.getProperty("altum.pick.radius", "3"));
        int want = Integer.parseInt(System.getProperty("altum.pick.want", "3"));
        int searchChunks = Math.max(1, Integer.parseInt(System.getProperty("altum.pick.search", "512")) / 16);
        int minSep = Integer.parseInt(System.getProperty("altum.pick.minSep", String.valueOf(2 * radius + 10)));
        double minPurity = Double.parseDouble(System.getProperty("altum.pick.minPurity", "0.65"));
        int maxEval = Integer.parseInt(System.getProperty("altum.pick.maxEval", "120"));
        String biomeList = System.getProperty("altum.pick.biomes", "");
        if (biomeList.isBlank()) throw new IllegalArgumentException("altum.pick.biomes is empty");
        Path out = Path.of(System.getProperty("altum.pick.out", "build/reports/benchmark/sites.tsv"));
        Map<String, int[]> seeds = parseSeeds(System.getProperty("altum.pick.seeds", ""));
        TerrainEngine engine = TerrainEngine.get(EngineSeed.ofWorldSeed(seed), AltumSettings.DEFAULT);

        var lines = new ArrayList<String>();
        lines.add("biome\tslot\tchunk_x\tchunk_z\tblock_x\tblock_z\tpurity\tothers\theight_min\theight_mean\theight_max\twater_percent\tdefer_top_mean\tdefer_top_min\tdefer_top_max");
        for (String rawName : biomeList.split(",")) {
            String name = rawName.trim();
            if (name.isEmpty()) continue;
            int idx = BiomeCatalog.index(name);
            int sx, sz;
            int[] given = seeds.get(name);
            if (given != null) {
                sx = given[0];
                sz = given[1];
            } else {
                BlockPos pos = engine.locate(idx, 0, 0, 100000);
                if (pos == null) {
                    System.out.println(name + ": not found within 100000 blocks");
                    continue;
                }
                sx = pos.getX();
                sz = pos.getZ();
            }
            List<Stats> picked = pick(engine, idx, sx, sz, radius, want, searchChunks, minSep, minPurity, maxEval);
            if (picked.isEmpty()) {
                System.out.println(name + ": no square with purity >= " + minPurity + " near " + sx + "," + sz);
                continue;
            }
            for (int i = 0; i < picked.size(); i++) {
                Stats s = picked.get(i);
                String row = String.format(Locale.ROOT, "%s\t%d\t%d\t%d\t%d\t%d\t%.3f\t%s\t%.1f\t%.1f\t%.1f\t%.1f\t%.1f\t%d\t%d",
                        name, i + 1, s.chunkX, s.chunkZ, s.chunkX * 16 + 8, s.chunkZ * 16 + 8, s.purity, s.others,
                        s.heightMin, s.heightMean, s.heightMax, 100 * s.water, s.deferMean, s.deferMin, s.deferMax);
                lines.add(row);
                System.out.println(row.replace('\t', ' '));
            }
        }
        if (out.getParent() != null) Files.createDirectories(out.getParent());
        Files.write(out, lines, StandardCharsets.UTF_8);
        System.out.println("written " + out.toAbsolutePath());
    }

    private static Map<String, int[]> parseSeeds(String spec) {
        var map = new LinkedHashMap<String, int[]>();
        if (spec == null || spec.isBlank()) return map;
        for (String part : spec.split(";")) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            int eq = p.indexOf('=');
            if (eq < 0) throw new IllegalArgumentException("Bad seed entry: " + part);
            String[] xz = p.substring(eq + 1).split(",");
            map.put(p.substring(0, eq).trim(), new int[]{Integer.parseInt(xz[0].trim()), Integer.parseInt(xz[1].trim())});
        }
        return map;
    }

    private static List<Stats> pick(TerrainEngine engine, int biomeIndex, int sx, int sz, int radius, int want, int searchChunks,
                                    int minSep, double minPurity, int maxEval) {
        int span = 2 * radius + 1;
        int scx = Math.floorDiv(sx, 16), scz = Math.floorDiv(sz, 16);
        int fromX = scx - searchChunks - radius, fromZ = scz - searchChunks - radius;
        int width = 2 * (searchChunks + radius) + 1;
        int stride = width + 1;
        // Summed-area table over the chunk lattice: is the biome at the chunk centre the target one?
        int[] sat = new int[stride * stride];
        for (int i = 0; i < width; i++) {
            int x = (fromX + i) * 16 + 8;
            for (int j = 0; j < width; j++) {
                int z = (fromZ + j) * 16 + 8;
                int v = engine.column(x, z).biome == biomeIndex ? 1 : 0;
                sat[(i + 1) + (j + 1) * stride] = v + sat[i + (j + 1) * stride] + sat[(i + 1) + j * stride] - sat[i + j * stride];
            }
        }
        var candidates = new ArrayList<int[]>();
        for (int cx = scx - searchChunks; cx <= scx + searchChunks; cx++) {
            for (int cz = scz - searchChunks; cz <= scz + searchChunks; cz++) {
                int x0 = cx - radius - fromX, z0 = cz - radius - fromZ, x1 = x0 + span, z1 = z0 + span;
                int sum = sat[x1 + z1 * stride] - sat[x0 + z1 * stride] - sat[x1 + z0 * stride] + sat[x0 + z0 * stride];
                if (sum > 0) candidates.add(new int[]{cx, cz, sum});
            }
        }
        candidates.sort(Comparator.<int[]>comparingInt(c -> -c[2])
                .thenComparingInt(c -> Math.abs(c[0] - scx) + Math.abs(c[1] - scz)));
        var accepted = new ArrayList<Stats>();
        int evaluations = 0;
        for (int[] c : candidates) {
            if (accepted.size() >= want || evaluations >= maxEval) break;
            boolean near = false;
            for (Stats a : accepted) {
                if (Math.max(Math.abs(a.chunkX - c[0]), Math.abs(a.chunkZ - c[1])) < minSep) {
                    near = true;
                    break;
                }
            }
            if (near) continue;
            evaluations++;
            Stats quick = measure(engine, biomeIndex, c[0], c[1], radius, 8, false);
            if (quick.purity + 0.03 < minPurity) continue;
            Stats dense = measure(engine, biomeIndex, c[0], c[1], radius, 4, true);
            if (dense.purity >= minPurity) accepted.add(dense);
        }
        return accepted;
    }

    private static Stats measure(TerrainEngine engine, int biomeIndex, int cx, int cz, int radius, int step, boolean full) {
        int span = 2 * radius + 1;
        int side = span * 16;
        int bx = (cx - radius) * 16, bz = (cz - radius) * 16;
        int n = side / step;
        int offset = (side - (n - 1) * step) / 2;
        int target = 0, water = 0;
        double hMin = Double.MAX_VALUE, hMax = -Double.MAX_VALUE, hSum = 0;
        var others = new TreeMap<Integer, Integer>();
        for (int i = 0; i < n; i++) {
            int x = bx + offset + i * step;
            for (int j = 0; j < n; j++) {
                int z = bz + offset + j * step;
                TerrainEngine.Column c = engine.column(x, z);
                if (c.biome == biomeIndex) target++;
                else others.merge(c.biome, 1, Integer::sum);
                hMin = Math.min(hMin, c.height);
                hMax = Math.max(hMax, c.height);
                hSum += c.height;
                if (c.height < engine.sea - 0.05 || c.lakeLevel != Integer.MIN_VALUE) water++;
            }
        }
        int total = n * n;
        Stats s = new Stats();
        s.chunkX = cx;
        s.chunkZ = cz;
        s.purity = target / (double) total;
        s.heightMin = hMin;
        s.heightMax = hMax;
        s.heightMean = hSum / total;
        s.water = water / (double) total;
        if (full) {
            var sb = new StringBuilder();
            others.entrySet().stream().sorted((a, b) -> Integer.compare(b.getValue(), a.getValue())).limit(3).forEach(e -> {
                if (sb.length() > 0) sb.append(", ");
                sb.append(BiomeCatalog.get(e.getKey()).path()).append(' ').append(String.format(Locale.ROOT, "%.1f%%", 100.0 * e.getValue() / total));
            });
            s.others = sb.length() == 0 ? "-" : sb.toString();
            int topSum = 0, topMin = Integer.MAX_VALUE, topMax = Integer.MIN_VALUE;
            for (int dx = 0; dx < span; dx++) {
                for (int dz = 0; dz < span; dz++) {
                    int ccx = cx - radius + dx, ccz = cz - radius + dz;
                    int low = Integer.MAX_VALUE;
                    for (int ox = -8; ox <= 24; ox += 4) {
                        for (int oz = -8; oz <= 24; oz += 4) {
                            TerrainEngine.Column col = engine.column(ccx * 16 + ox, ccz * 16 + oz);
                            double h = col.height;
                            if (col.tunnelKind > 0) h = Math.min(h, col.tunnelFloor);
                            low = Math.min(low, (int) Math.floor(h));
                        }
                    }
                    int top = Math.floorDiv(low - 48, 16) * 16;
                    if (top - engine.minY < 32) top = (int) Math.floor(low + 48);
                    topSum += top;
                    topMin = Math.min(topMin, top);
                    topMax = Math.max(topMax, top);
                }
            }
            s.deferMean = topSum / (double) (span * span);
            s.deferMin = topMin;
            s.deferMax = topMax;
        }
        return s;
    }
}
