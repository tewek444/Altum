package me.nyxia.altum.dev;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.stream.IntStream;
import javax.imageio.ImageIO;
import me.nyxia.altum.config.AltumSettings;
import me.nyxia.altum.worldgen.BiomeCatalog;
import me.nyxia.altum.worldgen.EngineSeed;
import me.nyxia.altum.worldgen.TerrainEngine;

/**
 * Perspective landscape views straight from {@link TerrainEngine}, without starting Minecraft: a ray-marched height
 * field with biome colours, snow, slope light and haze. For judging relief (hills, escarpments, mountains) by eye.
 * <p>
 * {@code gradlew renderTerrainView -Pviews="seed:x,z,yaw,pitch,altitude;..."}: camera at block (x, z), altitude blocks
 * above the ground there, yaw in degrees (0 = looking north, 90 = east), pitch in degrees (negative = down).
 * {@code -Pviews="seed:auto"} looks at the highest ground within 12 km of the origin from 6 km away.
 */
public final class TerrainView {
    private TerrainView() {}

    private static final int WIDTH = 1280;
    private static final int HEIGHT = 720;
    private static final double FOV = Math.toRadians(70);
    private static final double FAR = 16000;
    private static final int GRID = 4;
    private static final int SPAN = (int) (2 * FAR / GRID) + 8;

    public static void main(String[] args) throws IOException {
        Path out = Path.of(args[0]);
        Files.createDirectories(out);
        String views = System.getProperty("altum.views", "1:auto");
        int n = 0;
        for (String view : views.split(";")) {
            String[] parts = view.split(":");
            long seed = Long.parseLong(parts[0]);
            var settings = AltumSettings.DEFAULT;
            if (parts[1].endsWith("norivers")) {
                // The same world without rivers, to tell what the rivers do to the land around them.
                var d = settings;
                var r = d.rivers();
                settings = new AltumSettings(d.world(), d.biomes(), new AltumSettings.Rivers(false, r.minWidth(), r.maxWidth(),
                        r.widthVariation(), r.depthScalesWithWidth(), r.connectedNetworks(), r.allowMountainGorges(), r.mountainTunnels(),
                        r.frequency()), d.lakes(), d.oceans(), d.archipelagos(), d.compatibility(), d.terrain(), d.climate(), d.sable());
                parts[1] = parts[1].substring(0, parts[1].length() - "norivers".length());
            }
            String knobs = System.getProperty("altum.terrain", "");
            if (!knobs.isEmpty()) {
                // -Pterrain="roughness=1.2,valley_width=1.5,...": [terrain] values, for tuning.
                var t = settings.terrain();
                double mountains = t.mountains(), relief = t.relief(), roughness = t.roughness(), valleys = t.valleyWidth();
                double plateaus = t.plateaus(), shapes = t.biomeShapes();
                for (String kv : knobs.split(",")) {
                    String[] p = kv.split("=");
                    double v = Double.parseDouble(p[1]);
                    switch (p[0]) {
                        case "mountains" -> mountains = v;
                        case "relief" -> relief = v;
                        case "roughness" -> roughness = v;
                        case "valley_width" -> valleys = v;
                        case "plateaus" -> plateaus = v;
                        case "biome_shapes" -> shapes = v;
                        default -> throw new IllegalArgumentException("unknown terrain knob " + p[0]);
                    }
                }
                var d = settings;
                settings = new AltumSettings(d.world(), d.biomes(), d.rivers(), d.lakes(), d.oceans(), d.archipelagos(),
                        d.compatibility(), new AltumSettings.Terrain(mountains, relief, t.snowLine(), roughness, valleys, plateaus, shapes),
                        d.climate(), d.sable()).validate();
            }
            String climateKnobs = System.getProperty("altum.climate", "");
            if (!climateKnobs.isEmpty()) {
                // -Pclimate="rain_shadow=0.8,biome_edge=1.5,...": [climate] values, for tuning.
                var c = settings.climate();
                double rainShadow = c.rainShadow(), coastal = c.coastalMoisture(), latitude = c.latitude(), edge = c.biomeEdge();
                for (String kv : climateKnobs.split(",")) {
                    String[] p = kv.split("=");
                    double v = Double.parseDouble(p[1]);
                    switch (p[0]) {
                        case "rain_shadow" -> rainShadow = v;
                        case "coastal_moisture" -> coastal = v;
                        case "latitude" -> latitude = v;
                        case "biome_edge" -> edge = v;
                        default -> throw new IllegalArgumentException("unknown climate knob " + p[0]);
                    }
                }
                var d = settings;
                settings = new AltumSettings(d.world(), d.biomes(), d.rivers(), d.lakes(), d.oceans(), d.archipelagos(),
                        d.compatibility(), d.terrain(), new AltumSettings.Climate(rainShadow, coastal, latitude, edge), d.sable()).validate();
            }
            var engine = TerrainEngine.get(EngineSeed.ofWorldSeed(seed), settings);
            if (parts[1].startsWith("find")) {
                find(engine, Integer.parseInt(parts[1].substring(4)));
                continue;
            }
            if (parts[1].startsWith("extent")) {
                String[] xz = parts[1].substring(6).split(",");
                extent(engine, Integer.parseInt(xz[0]), Integer.parseInt(xz[1]));
                continue;
            }
            if (parts[1].equals("lava")) {
                int found = 0;
                for (int r = 0; r < 6000 && found < 6; r += 16) {
                    for (int a = 0; a < 64 && found < 6; a++) {
                        int x = (int) (r * Math.cos(a * Math.PI / 32));
                        int z = (int) (r * Math.sin(a * Math.PI / 32));
                        var c = engine.column(x, z);
                        if (c.lavaChannel && c.lavaDistance < 2) {
                            System.out.printf(Locale.ROOT, "lava river at %d %d (floor %.0f ceiling %.0f, half %.0f)%n", x, z, c.lavaFloor, c.lavaCeiling, c.lavaHalf);
                            found++;
                            r += 400;
                            break;
                        }
                    }
                }
                continue;
            }
            if (parts[1].startsWith("slice")) {
                boolean alongZ = parts[1].startsWith("slicez");
                String[] a = parts[1].substring(alongZ ? 6 : 5).split(",");
                SLICE_Z = alongZ;
                slice(engine, Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2]), out.resolve(
                        String.format(Locale.ROOT, "slice-%d-%s.png", seed, parts[1].substring(5).replace(',', '_'))));
                continue;
            }
            if (parts[1].startsWith("biomemap")) {
                String[] a = parts[1].substring(8).split(",");
                biomeMap(engine, Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3]),
                        out.resolve(String.format(Locale.ROOT, "biomemap-%d-%s.png", seed, parts[1].substring(8).replace(',', '_'))));
                continue;
            }
            if (parts[1].startsWith("map")) {
                String[] a = parts[1].substring(3).split(",");
                map(engine, Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3]),
                        out.resolve(String.format(Locale.ROOT, "map-%d-%s.png", seed, parts[1].substring(3).replace(',', '_'))));
                continue;
            }
            if (parts[1].startsWith("survey")) {
                // A circle for pregeneration: survey<x>,<z>,<radius> -> biomes in it, the highest point, snow-high land.
                String[] a = parts[1].substring(6).split(",");
                int cx = Integer.parseInt(a[0]), cz = Integer.parseInt(a[1]), r = Integer.parseInt(a[2]);
                var counts = new java.util.concurrent.ConcurrentHashMap<String, Integer>();
                double[] top = {0, 0, 0};
                var snowy = new java.util.concurrent.atomic.AtomicInteger();
                var land = new java.util.concurrent.atomic.AtomicInteger();
                int snowLine = settings.terrain().snowLine();
                IntStream.rangeClosed(-r / 128, r / 128).parallel().forEach(i -> {
                    for (int j = -r / 128; j <= r / 128; j++) {
                        if (i * i + j * j > (r / 128) * (r / 128)) continue;
                        int x = cx + i * 128, z = cz + j * 128;
                        var c = engine.column(x, z);
                        counts.merge(BiomeCatalog.get(c.biome).path(), 1, Integer::sum);
                        if (c.height >= engine.sea) land.incrementAndGet();
                        if (c.height > snowLine) snowy.incrementAndGet();
                        synchronized (top) {
                            if (c.height > top[0]) { top[0] = c.height; top[1] = x; top[2] = z; }
                        }
                    }
                });
                System.out.printf(Locale.ROOT, "survey %d %d r %d: %d biomes, land %d samples, above snow line %d, top y=%.0f at %.0f %.0f%n  %s%n",
                        cx, cz, r, counts.size(), land.get(), snowy.get(), top[0], top[1], top[2],
                        counts.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).map(e -> e.getKey() + " " + e.getValue())
                                .collect(java.util.stream.Collectors.joining(", ")));
                continue;
            }
            if (parts[1].startsWith("sample")) {
                // Heights for tools/terrain_stats.py, like /altum sample but from the engine alone:
                // sample<name>,<x>,<z>,<radius>,<step>
                String[] a = parts[1].substring(6).split(",");
                int cx = Integer.parseInt(a[1]), cz = Integer.parseInt(a[2]), radius = Integer.parseInt(a[3]), step = Integer.parseInt(a[4]);
                int side = 2 * (radius / step) + 1;
                short[] heights = new short[side * side];
                var e = engine;
                IntStream.range(0, side).parallel().forEach(j -> {
                    for (int i = 0; i < side; i++) {
                        heights[j * side + i] = (short) Math.floor(e.column(cx - radius + i * step, cz - radius + j * step).height);
                    }
                });
                Path file = out.resolve(a[0] + ".bin");
                try (var o = new java.io.DataOutputStream(new java.io.BufferedOutputStream(Files.newOutputStream(file)))) {
                    o.writeBytes("EWHS");
                    for (int v : new int[]{1, cx, cz, radius, step, engine.sea, settings.world().minY(), side}) o.writeInt(v);
                    for (short h : heights) o.writeShort(h);
                }
                System.out.println("sample " + file);
                continue;
            }
            if (parts[1].startsWith("probe")) {
                // Biome and height along a line: probe<x>,<z>,<dx>,<dz>,<count>
                String[] a = parts[1].substring(5).split(",");
                int x0 = Integer.parseInt(a[0]), z0 = Integer.parseInt(a[1]), dx = Integer.parseInt(a[2]), dz = Integer.parseInt(a[3]);
                for (int i = 0; i < Integer.parseInt(a[4]); i++) {
                    var c = engine.column(x0 + i * dx, z0 + i * dz);
                    System.out.printf(Locale.ROOT, "  %d %d h=%.0f %s edge %.2f%n", x0 + i * dx, z0 + i * dz, c.height,
                            BiomeCatalog.get(c.biome).path(), c.edge);
                }
                continue;
            }
            if (parts[1].startsWith("grid")) {
                // Column heights above the sea around a spot, '*' after columns with a river tunnel: grid<x0>,<z0>,<w>,<h>
                String[] a = parts[1].substring(4).split(",");
                int x0 = Integer.parseInt(a[0]), z0 = Integer.parseInt(a[1]), w = Integer.parseInt(a[2]), hh = Integer.parseInt(a[3]);
                StringBuilder head = new StringBuilder("        ");
                for (int i = 0; i < w; i++) head.append(String.format(Locale.ROOT, "%4d", (x0 + i) % 100));
                System.out.println(head);
                for (int j = 0; j < hh; j++) {
                    StringBuilder row = new StringBuilder(String.format(Locale.ROOT, "%7d ", z0 + j));
                    for (int i = 0; i < w; i++) {
                        var c = engine.column(x0 + i, z0 + j);
                        row.append(String.format(Locale.ROOT, "%3d%s", Math.round(c.height - engine.sea), c.tunnelKind > 0 ? "*" : " "));
                    }
                    System.out.println(row);
                }
                continue;
            }
            if (parts[1].startsWith("debug")) {
                for (String pt : parts[1].substring(5).split("/")) {
                    String[] xz = pt.split(",");
                    System.out.println(pt + ": " + engine.debugColumn(Integer.parseInt(xz[0]), Integer.parseInt(xz[1])));
                }
                continue;
            }
            if (parts[1].startsWith("steps")) {
                // Steps between neighbouring columns (over 15 blocks in 1) on land away from rivers and tunnels: walls.
                String[] xz = parts[1].substring(5).split(",");
                int cx = Integer.parseInt(xz[0]);
                int cz = Integer.parseInt(xz[1]);
                var steps = new java.util.concurrent.atomic.AtomicInteger();
                var examples = new java.util.concurrent.ConcurrentLinkedQueue<String>();
                IntStream.range(0, 1000).parallel().forEach(i -> {
                    int x = cx - 2000 + i * 4;
                    for (int z = cz - 2000; z < cz + 2000; z += 4) {
                        var a = engine.column(x, z);
                        var b = engine.column(x + 1, z);
                        if (a.height < engine.sea || b.height < engine.sea || a.tunnelKind > 0 || b.tunnelKind > 0) continue;
                        if (a.mountain > 0.5 || b.mountain > 0.5) continue;
                        double dh = b.height - a.height;
                        if (Math.abs(dh) > 15) {
                            if (examples.size() < 3) examples.add(String.format(Locale.ROOT, "    recheck %d %d: %.1f %.1f", x, z,
                                    engine.column(x, z).height, engine.column(x + 1, z).height));
                            if (steps.incrementAndGet() % 40 == 1 && examples.size() < 12) {
                                examples.add(String.format(Locale.ROOT, "  step at %d %d dh=%.0f %s/%s", x, z, dh,
                                        BiomeCatalog.get(a.biome).path(), BiomeCatalog.get(b.biome).path()));
                            }
                        }
                    }
                });
                examples.forEach(System.out::println);
                System.out.printf(Locale.ROOT, "seed %d steps (>15 over 1 block, mountain<0.5) around %d %d: %d%n", seed, cx, cz, steps.get());
                continue;
            }
            if (parts[1].startsWith("cliffs")) {
                String[] xz = parts[1].substring(6).split(",");
                int cx = Integer.parseInt(xz[0]);
                int cz = Integer.parseInt(xz[1]);
                int cliffs = 0;
                for (int x = cx - 3000; x < cx + 3000; x += 4) {
                    for (int z = cz - 3000; z < cz + 3000; z += 4) {
                        var a = engine.column(x, z);
                        var b = engine.column(x + 4, z);
                        double dh = b.height - a.height;
                        if (Math.abs(dh) > 40) {
                            cliffs++;
                            if (cliffs % 50 == 1) {
                                var hi = dh > 0 ? b : a;
                                var lo = dh > 0 ? a : b;
                                System.out.printf(Locale.ROOT, "  cliff at %d %d dh=%.0f high %s (h=%.0f m=%.2f) low %s (h=%.0f river %b tunnel %d)%n", x, z, dh,
                                        BiomeCatalog.get(hi.biome).path(), hi.height, hi.mountain, BiomeCatalog.get(lo.biome).path(), lo.height,
                                        lo.river || lo.riverChannels != 0, lo.tunnelKind);
                            }
                        }
                    }
                }
                System.out.printf(Locale.ROOT, "seed %d cliffs (>40 over 4 blocks) around %d %d: %d%n", seed, cx, cz, cliffs);
                continue;
            }
            if (parts[1].equals("fade")) {
                int all = 0, faded = 0, partial = 0;
                for (int x = -12000; x <= 12000; x += 8) {
                    for (int z = -12000; z <= 12000; z += 8) {
                        var c = engine.column(x, z);
                        if (Double.isNaN(c.riverKeep)) continue;
                        all++;
                        if (c.riverKeep < 0.05) faded++;
                        else if (c.riverKeep < 0.95) partial++;
                    }
                }
                System.out.printf(Locale.ROOT, "seed %d river channel samples %d: faded %.1f%%, partial %.1f%%%n", seed, all,
                        100.0 * faded / Math.max(1, all), 100.0 * partial / Math.max(1, all));
                continue;
            }
            if (parts[1].startsWith("riverspots")) {
                for (int x = -12000; x <= 12000; x += 400) {
                    for (int z = -12000; z <= 12000; z += 400) {
                        var c = engine.column(x, z);
                        if (c.river && c.height < engine.sea - 2) System.out.printf(Locale.ROOT, "river at %d %d (h=%.0f, biome %s)%n", x, z, c.height,
                                BiomeCatalog.get(c.biome).path());
                    }
                }
                continue;
            }
            if (parts[1].startsWith("quality")) {
                String[] xz = parts[1].substring(7).split(",");
                quality(engine, Integer.parseInt(xz[0]), Integer.parseInt(xz[1]));
                continue;
            }
            if (parts[1].equals("rivers")) {
                rivers(engine);
                continue;
            }
            if (parts[1].equals("biomes")) {
                biomeStats(engine, seed);
                continue;
            }
            if (parts[1].equals("regions")) {
                biomeRegions(engine, seed);
                continue;
            }
            if (parts[1].equals("stats")) {
                stats(engine, seed);
                continue;
            }
            double[] cam = switch (parts[1]) {
                case "auto" -> auto(engine, 6000, 0);
                case "near" -> auto(engine, 2200, 1);
                case "low" -> lowland(engine);
                default -> parse(parts[1]);
            };
            String name = String.format(Locale.ROOT, "view-%d-%d.png", seed, n++);
            long start = System.nanoTime();
            render(engine, cam, out.resolve(name));
            System.out.printf(Locale.ROOT, "%s: camera %.0f,%.0f yaw %.0f pitch %.0f altitude %.0f (%.1fs)%n", name,
                    cam[0], cam[1], cam[2], cam[3], cam[4], (System.nanoTime() - start) / 1e9);
        }
    }

    private static double[] parse(String s) {
        String[] v = s.split(",");
        double[] d = new double[5];
        for (int i = 0; i < 5; i++) d[i] = Double.parseDouble(v[i]);
        return d;
    }

    /**
     * A vertical cross-section along x (one pixel per block) at row z: the rock layers under the ground, the kept stone
     * band under the surface, water and sky. {@code length} blocks from x0; y from the bottom of the world to the top.
     */
    private static boolean SLICE_Z;

    /**
     * Top-down map around {@code cx, cz}: {@code size} pixels of {@code step} blocks, shaded relief with contours every 50
     * blocks; sea and river water blue, dry riverbeds orange, river tunnels magenta, the centre marked red.
     */
    private static void map(TerrainEngine engine, int cx, int cz, int size, int step, Path file) throws IOException {
        int dryBiome = BiomeCatalog.index("dry_riverbed");
        double[][] h = new double[size + 1][size + 1];
        var cols = new TerrainEngine.Column[size][size];
        IntStream.range(0, size + 1).parallel().forEach(i -> {
            for (int j = 0; j <= size; j++) {
                var c = engine.column(cx + (i - size / 2) * step, cz + (j - size / 2) * step);
                h[i][j] = c.height;
                if (i < size && j < size) cols[i][j] = c;
            }
        });
        var image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int i = 0; i < size; i++) {
            for (int j = 0; j < size; j++) {
                var c = cols[i][j];
                double e = h[i][j] - engine.sea;
                double light = Math.max(0.35, Math.min(1.25, 0.85 + ((h[i][j] - h[i + 1][j]) + (h[i][j] - h[i][j + 1])) / (step * 3.0)));
                int base;
                if (c.dryBed) base = 0xE08A30;
                else if (e < 0) base = c.river ? 0x3A78D8 : 0x2A5CB0;
                else if (c.biome == dryBiome) base = 0xE08A30;
                else if (e < 150) base = 0x6E9E48;
                else if (e < 450) base = 0x8A8070;
                else base = 0xE8E8EE;
                if (c.tunnelKind > 0) base = 0xC040C0;
                int r = (int) Math.min(255, ((base >> 16) & 255) * light);
                int g = (int) Math.min(255, ((base >> 8) & 255) * light);
                int b = (int) Math.min(255, (base & 255) * light);
                int rgb = (r << 16) | (g << 8) | b;
                if (Math.floor(h[i][j] / 50) != Math.floor(h[i + 1][j] / 50) || Math.floor(h[i][j] / 50) != Math.floor(h[i][j + 1] / 50)) {
                    rgb = 0x202020;
                }
                if (Math.abs(i - size / 2) + Math.abs(j - size / 2) < 3) rgb = 0xFF0000;
                image.setRGB(i, j, rgb);
            }
        }
        ImageIO.write(image, "png", file.toFile());
        System.out.println("wrote " + file.getFileName());
    }

    /** Biomes from above, each in its own colour (water dark blue), with the share of the top biomes printed. */
    private static void biomeMap(TerrainEngine engine, int cx, int cz, int size, int step, Path file) throws IOException {
        var image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        var counts = new java.util.concurrent.ConcurrentHashMap<Integer, Integer>();
        IntStream.range(0, size).parallel().forEach(i -> {
            for (int j = 0; j < size; j++) {
                var c = engine.column(cx + (i - size / 2) * step, cz + (j - size / 2) * step);
                int rgb;
                if (c.height < engine.sea && !c.dryBed && c.river) rgb = 0x3060C0;
                else if (c.height < engine.sea && !c.dryBed && !BiomeCatalog.get(c.biome).path().contains("ocean")) rgb = 0x102040;
                else {
                    long h = me.nyxia.altum.worldgen.noise.Hash.mix(77, c.biome);
                    rgb = 0x404040 | (int) (h & 0xBFBFBF);
                    counts.merge(c.biome, 1, Integer::sum);
                }
                image.setRGB(i, j, rgb);
            }
        });
        ImageIO.write(image, "png", file.toFile());
        int total = counts.values().stream().mapToInt(Integer::intValue).sum();
        System.out.println("wrote " + file.getFileName() + ": " + counts.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(10)
                .map(e -> String.format(Locale.ROOT, "%s %.0f%% #%06X", BiomeCatalog.get(e.getKey()).path(), 100.0 * e.getValue() / total,
                        0x404040 | (int) (me.nyxia.altum.worldgen.noise.Hash.mix(77, e.getKey()) & 0xBFBFBF)))
                .collect(java.util.stream.Collectors.joining(", ")));
    }

    private static void slice(TerrainEngine engine, int x0, int z0, int length, Path file) throws IOException {
        int bottom = engine.minY;
        int height = engine.top - bottom;
        var image = new BufferedImage(length, height, BufferedImage.TYPE_INT_RGB);
        IntStream.range(0, length).parallel().forEach(i -> {
            int x = SLICE_Z ? x0 : x0 + i;
            int z = SLICE_Z ? z0 + i : z0;
            var col = engine.column(x, z);
            var data = engine.geology.column(x, z);
            int surface = (int) Math.floor(col.height);
            for (int y = bottom; y < engine.top; y++) {
                int rgb;
                if (y > surface) rgb = y < engine.sea ? 0x2A5CB0 : 0xA8C8F0;
                else if (y > surface - me.nyxia.altum.worldgen.Geology.SURFACE_KEEP) rgb = y > surface - 3 ? 0x5E9E3A : 0x7F7F7F;
                else if (y < bottom + 4) rgb = 0x222222;
                else rgb = engine.geology.rock(x, y, z, data).color;
                if (col.lavaCeiling > col.lavaFloor) {
                    int floor = (int) Math.floor(col.lavaFloor);
                    int ceiling = (int) Math.ceil(col.lavaCeiling);
                    boolean near = col.lavaChannel || col.lavaDistance < col.lavaHalf + 6;
                    if (y > floor && y < ceiling) rgb = col.lavaChannel && y <= engine.lavaLevel() ? 0xFF6A10 : 0x161616;
                    else if (y <= floor && floor - y <= 1) rgb = near ? 0x2A1E3A : 0x4A4A4E;
                    else if (y <= floor && floor - y <= 3) rgb = 0x4A4A4E;
                    else if (y <= floor && floor - y <= 7) rgb = 0x3A3438;
                    else if (y >= ceiling && y - ceiling <= 6) rgb = 0x3A3438;
                }
                image.setRGB(i, engine.top - 1 - y, rgb);
            }
        });
        ImageIO.write(image, "png", file.toFile());
        System.out.println("wrote " + file.getFileName());
    }

    /** Peaks over 400 blocks above the sea within {@code radius} blocks of the origin, nearest first. */
    private static void find(TerrainEngine engine, int radius) {
        var found = new java.util.ArrayList<int[]>();
        for (int x = -radius; x <= radius; x += 256) {
            for (int z = -radius; z <= radius; z += 256) {
                double h = engine.column(x, z).height;
                if (h - engine.sea > Integer.getInteger("altum.findAbove", 400)) found.add(new int[]{x, z, (int) h});
            }
        }
        found.sort(java.util.Comparator.comparingDouble(p -> Math.hypot(p[0], p[1])));
        System.out.println("peaks over sea+400 within " + radius + ": " + found.size());
        found.stream().limit(15).forEach(p -> System.out.printf(Locale.ROOT, "  %d %d y=%d (%.1f km)%n", p[0], p[1], p[2], Math.hypot(p[0], p[1]) / 1000));
    }

    /** Bounding box of the giant range containing a point (flood fill on a 64-block grid). */
    private static void extent(TerrainEngine engine, int x0, int z0) {
        int step = 64;
        var seen = new java.util.HashSet<Long>();
        var queue = new java.util.ArrayDeque<int[]>();
        int sx = Math.floorDiv(x0, step);
        int sz = Math.floorDiv(z0, step);
        queue.add(new int[]{sx, sz});
        seen.add(((long) sx << 32) ^ (sz & 0xFFFFFFFFL));
        int minX = sx, maxX = sx, minZ = sz, maxZ = sz;
        double top = 0;
        while (!queue.isEmpty() && seen.size() < 2_000_000) {
            int[] c = queue.poll();
            if (engine.giantMask(c[0] * step, c[1] * step) <= 0.02) continue;
            top = Math.max(top, engine.column(c[0] * step, c[1] * step).height);
            minX = Math.min(minX, c[0]);
            maxX = Math.max(maxX, c[0]);
            minZ = Math.min(minZ, c[1]);
            maxZ = Math.max(maxZ, c[1]);
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int nx = c[0] + d[0];
                int nz = c[1] + d[1];
                if (seen.add(((long) nx << 32) ^ (nz & 0xFFFFFFFFL))) queue.add(new int[]{nx, nz});
            }
        }
        System.out.printf(Locale.ROOT, "giant range around %d %d: x %d..%d, z %d..%d (%.1f x %.1f km), highest sampled y=%.0f%n", x0, z0,
                minX * step, maxX * step, minZ * step, maxZ * step, (maxX - minX) * step / 1000.0, (maxZ - minZ) * step / 1000.0, top);
    }

    /**
     * Relief quality over 2 x 2 km around a point: river channel columns that are faded (no water) or dry for another
     * reason, and one-block spikes and knife-edge walls in the height field.
     */
    private static void quality(TerrainEngine engine, int cx, int cz) {
        int size = 2000;
        int n = size + 2;
        double[] h = new double[n * n];
        var cols = new TerrainEngine.Column[n * n];
        java.util.stream.IntStream.range(0, n).parallel().forEach(j -> {
            for (int i = 0; i < n; i++) {
                var c = engine.column(cx - size / 2 - 1 + i, cz - size / 2 - 1 + j);
                cols[j * n + i] = c;
                h[j * n + i] = c.height;
            }
        });
        int channel = 0, faded = 0, partial = 0, dryFull = 0, spikes = 0, knives = 0, land = 0, blades = 0;
        for (int j = 1; j < n - 1; j++) {
            for (int i = 1; i < n - 1; i++) {
                var c = cols[j * n + i];
                double y = h[j * n + i];
                if (y >= engine.sea) land++;
                if (!Double.isNaN(c.riverKeep)) {
                    channel++;
                    boolean wet = c.river || c.lakeLevel != Integer.MIN_VALUE || y < engine.sea - 1;
                    if (c.riverKeep < 0.05) faded++;
                    else if (c.riverKeep < 0.95) partial++;
                    else if (!wet && !c.dryRiver && c.tunnelKind == 0) dryFull++;
                }
                double max = -1e9;
                for (int dj = -1; dj <= 1; dj++) for (int di = -1; di <= 1; di++) if (di != 0 || dj != 0) max = Math.max(max, h[(j + dj) * n + i + di]);
                if (y - max > 3) spikes++;
                double wx = Math.min(y - h[j * n + i - 1], y - h[j * n + i + 1]);
                double wz = Math.min(y - h[(j - 1) * n + i], y - h[(j + 1) * n + i]);
                if (Math.max(wx, wz) > 5) knives++;
                if (i >= 6 && j >= 6 && i < n - 6 && j < n - 6) {
                    double bx = Math.min(y - h[j * n + i - 6], y - h[j * n + i + 6]);
                    double bz = Math.min(y - h[(j - 6) * n + i], y - h[(j + 6) * n + i]);
                    if (Math.max(bx, bz) > 18) {
                        blades++;
                        if (blades % 700 == 1) System.out.printf(Locale.ROOT, "  blade at %d %d h=%.0f drop %.0f mountain %.2f biome %s river %b%n",
                                cx - size / 2 - 1 + i, cz - size / 2 - 1 + j, y, Math.max(bx, bz), c.mountain, BiomeCatalog.get(c.biome).path(),
                                c.riverChannels != 0);
                    }
                }
            }
        }
        System.out.printf(Locale.ROOT, "quality around %d %d: river channel %d columns: faded %.1f%%, partial %.1f%%, full but dry %.1f%%;"
                        + " spikes %d, knife-edge columns %d, blade ridges (3:1 both sides over 6 blocks) %d (of %d land)%n", cx, cz, channel,
                100.0 * faded / Math.max(1, channel), 100.0 * partial / Math.max(1, channel), 100.0 * dryFull / Math.max(1, channel), spikes,
                knives, blades, land);
    }

    /** River channel columns without water (gaps in a river) over 3 x 3 km, with examples. */
    private static void rivers(TerrainEngine engine) {
        int channel = 0;
        int dry = 0;
        var examples = new java.util.ArrayList<String>();
        for (int x = -1500; x < 1500; x++) {
            for (int z = -1500; z < 1500; z++) {
                var c = engine.column(x, z);
                if (c.riverChannels == 0) continue;
                channel++;
                boolean wet = c.river || c.lakeLevel != Integer.MIN_VALUE || c.height < engine.sea - 1;
                if (!wet && !c.dryRiver && c.tunnelKind == 0) {
                    dry++;
                    if (examples.size() < 12 && (x + z) % 64 == 0) {
                        examples.add(String.format(Locale.ROOT, "%d %d h=%.1f biome=%s", x, z, c.height, BiomeCatalog.get(c.biome).path()));
                    }
                }
            }
        }
        System.out.printf(Locale.ROOT, "river channel columns %d, without water %d (%.1f%%)%n", channel, dry, 100.0 * dry / Math.max(1, channel));
        examples.forEach(e -> System.out.println("  " + e));
    }

    /** Land height percentiles and steepness over 24 x 24 km around the origin. */
    /**
     * How large and how mixed the land biomes are, over 16000 x 16000 blocks: the mean run of one biome along x, the
     * share of thin strips (a biome less than 128 blocks wide between two of another) and how many biomes a 1024-block
     * window holds on average.
     */
    private static void biomeStats(TerrainEngine engine, long seed) {
        int step = 16;
        int size = 16000;
        int n = size / step;
        int[][] grid = new int[n][n];
        IntStream.range(0, n).parallel().forEach(i -> {
            for (int j = 0; j < n; j++) {
                var c = engine.column(-size / 2 + i * step, -size / 2 + j * step);
                grid[i][j] = c.height < engine.sea ? -1 : c.biome;
            }
        });
        long pairs = 0, changes = 0;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i + 1 < n; i++) {
                if (grid[i][j] < 0 || grid[i + 1][j] < 0) continue;
                pairs++;
                if (grid[i][j] != grid[i + 1][j]) changes++;
            }
        }
        long runs = 0, runCells = 0, thin = 0, land = 0;
        var share = new java.util.HashMap<Integer, Integer>();
        for (int j = 0; j < n; j++) {
            int i = 0;
            while (i < n) {
                int b = grid[i][j];
                int k = i;
                while (k < n && grid[k][j] == b) k++;
                if (b >= 0 && i > 0 && k < n) {
                    runs++;
                    runCells += k - i;
                    if ((k - i) * step < 128 && grid[i - 1][j] == grid[k][j]) thin += k - i;
                }
                i = k;
            }
            for (i = 0; i < n; i++) {
                if (grid[i][j] < 0) continue;
                land++;
                share.merge(grid[i][j], 1, Integer::sum);
            }
        }
        double windows = 0, count = 0;
        int w = 1024 / step;
        for (int i = 0; i + w <= n; i += w) {
            for (int j = 0; j + w <= n; j += w) {
                var set = new java.util.HashSet<Integer>();
                for (int a = i; a < i + w; a += 2) for (int c = j; c < j + w; c += 2) if (grid[a][c] >= 0) set.add(grid[a][c]);
                if (set.isEmpty()) continue;
                windows += set.size();
                count++;
            }
        }
        long landCells = land;
        var top = share.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(12)
                .map(e -> String.format(Locale.ROOT, "%s %.1f%%", BiomeCatalog.get(e.getKey()).path(), 100.0 * e.getValue() / landCells))
                .collect(java.util.stream.Collectors.joining(", "));
        System.out.printf(Locale.ROOT, "seed %d land biomes: a change every %.0f blocks, mean run %.0f blocks, thin strips %.1f%% of land,"
                        + " %.1f biomes per 1024 window%n  %s%n", seed, changes == 0 ? 0 : (double) pairs * step / changes,
                runs == 0 ? 0 : (double) runCells * step / runs, 100.0 * thin / land, count == 0 ? 0 : windows / count, top);
    }

    /**
     * Connected regions of one land biome over 24000 x 24000 blocks: how much land lies in small regions (under
     * 1000 x 1000 blocks) and in thin ones (mean width 2 * area / border under 400 blocks; coasts are not border), and
     * how often a dense forest borders a dry biome.
     */
    private static void biomeRegions(TerrainEngine engine, long seed) {
        int step = 32;
        int size = 24000;
        int n = size / step;
        int[][] g = new int[n][n];
        IntStream.range(0, n).parallel().forEach(i -> {
            for (int j = 0; j < n; j++) {
                var c = engine.column(-size / 2 + i * step, -size / 2 + j * step);
                String path = BiomeCatalog.get(c.biome).path();
                boolean land = c.height >= engine.sea && !path.contains("beach") && !path.contains("shore") && !path.contains("river");
                g[i][j] = land ? c.biome : -1;
            }
        });
        var dense = new java.util.HashSet<Integer>();
        for (String d : new String[]{"jungle", "bamboo_jungle", "dark_forest", "old_growth_spruce_taiga", "old_growth_pine_taiga", "old_growth_birch_forest"}) {
            dense.add(BiomeCatalog.index(d));
        }
        var dry = new java.util.HashSet<Integer>();
        for (String d : new String[]{"desert", "badlands", "eroded_badlands", "wooded_badlands", "savanna", "savanna_plateau", "windswept_savanna"}) {
            dry.add(BiomeCatalog.index(d));
        }
        int[][] comp = new int[n][n];
        for (int[] row : comp) java.util.Arrays.fill(row, -1);
        long land = 0, smallLand = 0, thinLand = 0, regions = 0, borders = 0, clashes = 0;
        int[] qx = new int[n * n];
        int[] qz = new int[n * n];
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                if (g[i][j] < 0 || comp[i][j] >= 0) continue;
                int b = g[i][j];
                int head = 0, tail = 0;
                qx[tail] = i;
                qz[tail++] = j;
                comp[i][j] = (int) regions;
                long area = 0, edge = 0;
                while (head < tail) {
                    int x = qx[head], z = qz[head++];
                    area++;
                    for (int[] d : dirs) {
                        int nx = x + d[0], nz = z + d[1];
                        if (nx < 0 || nz < 0 || nx >= n || nz >= n) continue;
                        int o = g[nx][nz];
                        if (o == b) {
                            if (comp[nx][nz] < 0) {
                                comp[nx][nz] = (int) regions;
                                qx[tail] = nx;
                                qz[tail++] = nz;
                            }
                        } else if (o >= 0) {
                            edge++;
                            borders++;
                            if ((dense.contains(b) && dry.contains(o)) || (dry.contains(b) && dense.contains(o))) clashes++;
                        }
                    }
                }
                regions++;
                land += area;
                double areaBlocks = area * (double) step * step;
                if (areaBlocks < 1000.0 * 1000) smallLand += area;
                if (edge > 0 && 2.0 * area / edge * step < 400) thinLand += area;
            }
        }
        System.out.printf(Locale.ROOT, "seed %d regions: %d land regions, %.1f%% of land in small regions, %.1f%% in thin ones,"
                        + " dense forest against dry biome %.1f per 1000 border edges%n", seed, regions,
                100.0 * smallLand / land, 100.0 * thinLand / land, borders == 0 ? 0 : 1000.0 * clashes / borders);
    }

    private static void stats(TerrainEngine engine, long seed) {
        int step = 32;
        var heights = new java.util.ArrayList<Double>();
        int steep = 0;
        for (int x = -12000; x <= 12000; x += step) {
            for (int z = -12000; z <= 12000; z += step) {
                double h = engine.column(x, z).height;
                if (h < engine.sea) continue;
                heights.add(h - engine.sea);
                double hx = engine.column(x + 8, z).height;
                if (Math.abs(hx - h) > 8) {
                    steep++;
                    if (steep % 4000 == 1) {
                        var c = engine.column(x, z);
                        System.out.printf(Locale.ROOT, "  steep at %d %d h=%.0f dh=%.0f mountain %.2f biome %s%n", x, z, h, hx - h,
                                c.mountain, BiomeCatalog.get(c.biome).path());
                    }
                }
            }
        }
        java.util.Collections.sort(heights);
        int n = heights.size();
        java.util.function.DoubleFunction<Double> q = p -> heights.get((int) Math.min(n - 1, p * n));
        long over100 = heights.stream().filter(h -> h > 100).count();
        long over250 = heights.stream().filter(h -> h > 250).count();
        long over450 = heights.stream().filter(h -> h > 450).count();
        System.out.printf(Locale.ROOT, "seed %d land above sea: p10 %.0f p50 %.0f p90 %.0f p99 %.0f max %.0f; >100 %.1f%% >250 %.1f%% >450 %.2f%%;"
                        + " steeper than 45 deg %.1f%%%n", seed, q.apply(0.1), q.apply(0.5), q.apply(0.9), q.apply(0.99), heights.get(n - 1),
                100.0 * over100 / n, 100.0 * over250 / n, 100.0 * over450 / n, 100.0 * steep / n);
    }

    /** A camera 150 blocks over hill country (little mountain), looking slightly down across it. */
    private static double[] lowland(TerrainEngine engine) {
        for (int i = 0; i < 4000; i++) {
            int x = (int) ((i * 7919L) % 20000) - 10000;
            int z = (int) ((i * 104729L) % 20000) - 10000;
            var c = engine.column(x, z);
            if (c.height > engine.sea + 20 && c.mountain < 0.05 && engine.column(x, z - 3000).height > engine.sea) {
                return new double[]{x, z, 0, -7, 150};
            }
        }
        return new double[]{0, 0, 0, -7, 150};
    }

    /** Looks at the highest ground near the origin from {@code distance} blocks away; near = from low down. */
    private static double[] auto(TerrainEngine engine, double distance, int mode) {
        double best = -1e9;
        int bx = 0;
        int bz = 0;
        for (int x = -12000; x <= 12000; x += 64) {
            for (int z = -12000; z <= 12000; z += 64) {
                double h = engine.column(x, z).height;
                if (h > best) {
                    best = h;
                    bx = x;
                    bz = z;
                }
            }
        }
        double camX = bx;
        double camZ = bz + distance;
        double yaw = 0;
        double ground = engine.column((int) camX, (int) camZ).height;
        double altitude = mode == 1 ? 80 : Math.max(60, best - ground - 40);
        double pitch = Math.toDegrees(Math.atan2(best - (ground + altitude), distance)) - (mode == 1 ? 8 : 2);
        return new double[]{camX, camZ, yaw, pitch, altitude};
    }

    private static final class Field {
        final TerrainEngine engine;
        final int ox;
        final int oz;
        final float[] heights = new float[SPAN * SPAN];
        final int[] biomes = new int[SPAN * SPAN];

        Field(TerrainEngine engine, int ox, int oz) {
            this.engine = engine;
            this.ox = ox;
            this.oz = oz;
            java.util.Arrays.fill(heights, Float.NaN);
        }

        private int index(int i, int j) {
            if (i < 0 || j < 0 || i >= SPAN || j >= SPAN) return -1;
            int k = j * SPAN + i;
            if (Float.isNaN(heights[k])) {
                var c = engine.column(ox + i * GRID, oz + j * GRID);
                biomes[k] = c.biome;
                heights[k] = (float) c.height;
            }
            return k;
        }

        double height(double x, double z) {
            double fx = (x - ox) / GRID;
            double fz = (z - oz) / GRID;
            int i = (int) Math.floor(fx);
            int j = (int) Math.floor(fz);
            int a = index(i, j);
            int b = index(i + 1, j);
            int c = index(i, j + 1);
            int d = index(i + 1, j + 1);
            if (a < 0 || b < 0 || c < 0 || d < 0) return Double.NaN;
            double tx = fx - i;
            double tz = fz - j;
            double top = heights[a] + (heights[b] - heights[a]) * tx;
            double bottom = heights[c] + (heights[d] - heights[c]) * tx;
            return top + (bottom - top) * tz;
        }

        int biome(double x, double z) {
            int k = index((int) Math.round((x - ox) / GRID), (int) Math.round((z - oz) / GRID));
            return k < 0 ? 0 : biomes[k];
        }
    }

    static void render(TerrainEngine engine, double[] cam, Path file) throws IOException {
        var field = new Field(engine, (int) (cam[0] - FAR) - 8, (int) (cam[1] - FAR) - 8);
        double camY = engine.column((int) cam[0], (int) cam[1]).height + cam[4];
        double yaw = Math.toRadians(cam[2]);
        double pitch = Math.toRadians(cam[3]);
        // Forward, right and up vectors (x east, y up, z south; yaw 0 looks north = -z).
        double fx = Math.sin(yaw) * Math.cos(pitch);
        double fy = Math.sin(pitch);
        double fz = -Math.cos(yaw) * Math.cos(pitch);
        double rx = Math.cos(yaw);
        double rz = Math.sin(yaw);
        double ux = -Math.sin(yaw) * Math.sin(pitch);
        double uy = Math.cos(pitch);
        double uz = Math.cos(yaw) * Math.sin(pitch);
        double tan = Math.tan(FOV / 2);
        double aspect = (double) WIDTH / HEIGHT;
        // Sun from the south-west, fairly low: long shadows on north-east faces bring out the relief.
        double sx = -0.55;
        double sy = 0.55;
        double sz = 0.62;
        int[] pixels = new int[WIDTH * HEIGHT];
        IntStream.range(0, HEIGHT).parallel().forEach(py -> {
            for (int px = 0; px < WIDTH; px++) {
                double u = (2.0 * (px + 0.5) / WIDTH - 1) * tan * aspect;
                double v = (1 - 2.0 * (py + 0.5) / HEIGHT) * tan;
                double dx = fx + rx * u + ux * v;
                double dy = fy + uy * v;
                double dz = fz + rz * u + uz * v;
                double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
                dx /= len;
                dy /= len;
                dz /= len;
                pixels[py * WIDTH + px] = trace(field, engine, cam[0], camY, cam[1], dx, dy, dz, sx, sy, sz);
            }
        });
        var image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        image.setRGB(0, 0, WIDTH, HEIGHT, pixels, 0, WIDTH);
        ImageIO.write(image, "png", file.toFile());
    }

    private static int trace(Field field, TerrainEngine engine, double ox, double oy, double oz, double dx, double dy, double dz,
                             double sx, double sy, double sz) {
        double sea = engine.sea;
        double t = 1;
        double prevT = 0;
        while (t < FAR) {
            double x = ox + dx * t;
            double y = oy + dy * t;
            double z = oz + dz * t;
            double h = field.height(x, z);
            if (Double.isNaN(h)) break;
            double surface = Math.max(h, sea);
            if (y <= surface) {
                // Refine between the last two steps.
                double lo = prevT;
                double hi = t;
                for (int i = 0; i < 8; i++) {
                    double mid = (lo + hi) / 2;
                    double hm = Math.max(field.height(ox + dx * mid, oz + dz * mid), sea);
                    if (oy + dy * mid <= hm) hi = mid;
                    else lo = mid;
                }
                return shade(field, engine, ox + dx * hi, oz + dz * hi, hi, sx, sy, sz);
            }
            prevT = t;
            t += Math.max(1.5, t * 0.004);
            if (y > 2100 && dy > 0) break;
        }
        return sky(dy);
    }

    private static int sky(double dy) {
        double k = Math.max(0, Math.min(1, dy * 2.5));
        return rgb(lerp(k, 0.78, 0.38), lerp(k, 0.86, 0.6), lerp(k, 0.98, 0.95));
    }

    private static int shade(Field field, TerrainEngine engine, double x, double z, double dist, double sx, double sy, double sz) {
        double h = field.height(x, z);
        double r;
        double g;
        double b;
        if (h < engine.sea) {
            double depth = Math.min(1, (engine.sea - h) / 40);
            r = lerp(depth, 0.18, 0.08);
            g = lerp(depth, 0.45, 0.22);
            b = lerp(depth, 0.62, 0.45);
        } else {
            double e = Math.max(2, Math.min(16, dist / 300));
            double hx = field.height(x + e, z) - field.height(x - e, z);
            double hz = field.height(x, z + e) - field.height(x, z - e);
            double nx = -hx;
            double ny = 2 * e;
            double nz = -hz;
            double nl = Math.sqrt(nx * nx + ny * ny + nz * nz);
            nx /= nl;
            ny /= nl;
            nz /= nl;
            double steep = 1 - ny;
            String path = BiomeCatalog.get(field.biome(x, z)).path();
            int base = TerrainMaps.color(path);
            r = ((base >> 16) & 255) / 255.0;
            g = ((base >> 8) & 255) / 255.0;
            b = (base & 255) / 255.0;
            // Steep faces are bare rock, flatter high ground holds snow.
            double rock = smoothstep(0.35, 0.6, steep);
            r = lerp(rock, r, 0.47);
            g = lerp(rock, g, 0.45);
            b = lerp(rock, b, 0.43);
            double snowLine = engine.settings.terrain().snowLine();
            double snow = smoothstep(snowLine, snowLine + 60, h) * (1 - smoothstep(0.45, 0.75, steep));
            if (path.contains("snow") || path.contains("frozen") || path.contains("ice")) snow = Math.max(snow, 0.8 * (1 - rock));
            r = lerp(snow, r, 0.95);
            g = lerp(snow, g, 0.96);
            b = lerp(snow, b, 0.98);
            double light = 0.35 + 0.75 * Math.max(0, nx * sx + ny * sy + nz * sz);
            r *= light;
            g *= light;
            b *= light;
        }
        // Aerial perspective: distant ground fades into the haze.
        double haze = 1 - Math.exp(-dist / 7000);
        r = lerp(haze, r, 0.74);
        g = lerp(haze, g, 0.82);
        b = lerp(haze, b, 0.95);
        return rgb(r, g, b);
    }

    private static double smoothstep(double e0, double e1, double v) {
        double t = Math.max(0, Math.min(1, (v - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }

    private static double lerp(double t, double a, double b) {
        return a + (b - a) * t;
    }

    private static int rgb(double r, double g, double b) {
        int ri = (int) Math.max(0, Math.min(255, r * 255));
        int gi = (int) Math.max(0, Math.min(255, g * 255));
        int bi = (int) Math.max(0, Math.min(255, b * 255));
        return ri << 16 | gi << 8 | bi;
    }
}
