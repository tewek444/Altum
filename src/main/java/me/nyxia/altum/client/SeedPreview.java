package me.nyxia.altum.client;

import com.mojang.blaze3d.platform.NativeImage;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import me.nyxia.altum.Altum;
import me.nyxia.altum.config.AltumSettings;
import me.nyxia.altum.worldgen.BiomeCatalog;
import me.nyxia.altum.worldgen.TerrainEngine;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

/** An isolated, cancellable surface survey. No level, chunk tickets, GL work or global engine cache on workers. */
final class SeedPreview implements AutoCloseable {
    enum Layer { RELIEF, BIOMES, HEIGHT, TEMPERATURE, HUMIDITY }
    record Point(int x, int z, float y, int biome, float temperature, float humidity, int water, int tunnel) {
        static Point sample(TerrainEngine engine, int x, int z) {
            var c = engine.samplePreview(x, z);
            int water = c.lakeLevel != Integer.MIN_VALUE ? c.lakeLevel : c.dryBed ? Integer.MIN_VALUE : engine.sea - 1;
            return new Point(x, z, (float) c.height, c.biome, (float) c.temperature, (float) c.humidity,
                    c.height <= water ? water : Integer.MIN_VALUE, c.tunnelKind);
        }
        boolean wet() { return water != Integer.MIN_VALUE; }
        float top() { return wet() ? water : y; }
        String path() { return BiomeCatalog.get(biome).path(); }
    }

    private record Grid(int width, int height, double step, Point[] data) {
        Point point(int u, int v) { return data[Math.clamp(u, 0, width - 1) + width * Math.clamp(v, 0, height - 1)]; }
    }
    private record Frame(Grid grid, Layer layer, int[] pixels) {}
    private record Location(long seed, AltumSettings settings, double x, double z, int span, int width, int height) {}
    private record Survey(long seed, AltumSettings settings, TerrainEngine engine) {}

    private final int workers = Math.clamp(Runtime.getRuntime().availableProcessors() / 3, 1, 4);
    private final ExecutorService pool = Executors.newFixedThreadPool(workers, Thread.ofPlatform()
            .name("Altum preview ", 1).daemon().priority(Thread.NORM_PRIORITY - 1).factory());
    private volatile long generation;
    private volatile Location request;
    private volatile Layer layer = Layer.RELIEF;
    private volatile Survey survey;
    private volatile BlockPos spawn;
    private volatile Frame ready;
    private volatile boolean busy;
    private volatile boolean failed;
    private Frame displayed;
    private DynamicTexture texture;
    private ResourceLocation id;

    boolean busy() { return busy; }
    boolean failed() { return failed; }
    BlockPos spawn() { return spawn; }

    /** Invalidate pending work immediately when the user types, even during the UI debounce. */
    synchronized void cancel() {
        generation++;
        request = null;
        spawn = null;
        ready = null;
        busy = false;
        failed = false;
    }

    synchronized void update(long seed, AltumSettings settings, double x, double z, int span, int w, int h, Layer next, boolean expanded) {
        var where = new Location(seed, settings, x, z, span, w, h);
        if (where.equals(request) && layer == next && !failed) return;
        var prior = ready;
        boolean recolor = where.equals(request) && prior != null && !busy;
        long ticket = ++generation;
        request = where;
        layer = next;
        failed = false;
        busy = true;
        if (survey == null || survey.seed != seed || !survey.settings.equals(settings)) spawn = null;
        // A quick overview first, followed by a full-resolution survey. Cap the work even at GUI scale 1.
        double scale = Math.min(1.6, Math.sqrt((expanded ? 230000.0 : 105000.0) / (w * (double) h)));
        // Include the exact target in the centre of an odd-sized grid, also at wide zoom levels.
        int width = Math.max(17, Math.min(span - 1, (int) Math.round(w * scale) | 1));
        int height = Math.max(13, (int) Math.round(h * (double) width / w) | 1);
        CompletableFuture<Void> task;
        if (recolor) {
            task = CompletableFuture.runAsync(() -> publish(ticket, prior.grid, settings, next), pool);
        } else {
            ready = null;
            var engine = CompletableFuture.supplyAsync(() -> {
                if (ticket != generation) return null;
                Survey cached = survey;
                if (cached == null || cached.seed != seed || !cached.settings.equals(settings)) {
                    cached = new Survey(seed, settings, TerrainEngine.preview(seed, settings));
                    synchronized (this) { if (ticket == generation) survey = cached; }
                }
                return cached.engine;
            }, pool);
            task = engine.thenCompose(e -> scan(ticket, e, where, next, Math.max(8, width / 4), Math.max(6, height / 4)))
                    .thenCompose(v -> scan(ticket, engine.join(), where, next, width, height));
            engine.thenAcceptAsync(e -> {
                if (e == null || ticket != generation || spawn != null) return;
                var pos = e.findSpawn(() -> ticket != generation);
                synchronized (this) { if (ticket == generation) spawn = pos; }
            }, pool);
        }
        task.whenComplete((unused, error) -> {
            synchronized (this) {
                if (ticket != generation) return;
                failed = error != null;
                busy = false;
            }
            if (error != null) Altum.LOGGER.error("Could not render the seed preview", error);
        });
    }

    private CompletableFuture<Void> scan(long ticket, TerrainEngine engine, Location loc, Layer layer, int w, int h) {
        if (engine == null || ticket != generation) return CompletableFuture.completedFuture(null);
        double step = (double) loc.span / w;
        Grid grid = new Grid(w, h, step, new Point[w * h]);
        var tasks = new CompletableFuture<?>[workers];
        for (int i = 0; i < workers; i++) {
            int lane = i;
            tasks[i] = CompletableFuture.runAsync(() -> {
                for (int v = lane; v < h; v += workers) {
                    int z = (int) Math.floor(loc.z + (v + 0.5 - h * 0.5) * step);
                    for (int u = 0; u < w; u++) {
                        if ((u & 15) == 0 && ticket != generation) return;
                        int x = (int) Math.floor(loc.x + (u + 0.5 - w * 0.5) * step);
                        grid.data[v * w + u] = Point.sample(engine, x, z);
                    }
                }
            }, pool);
        }
        return CompletableFuture.allOf(tasks).thenRunAsync(() -> publish(ticket, grid, loc.settings, layer), pool);
    }

    private void publish(long ticket, Grid grid, AltumSettings settings, Layer mode) {
        if (ticket != generation) return;
        int[] pixels = new int[grid.data.length];
        for (int v = 0; v < grid.height; v++) {
            if (ticket != generation) return;
            for (int u = 0; u < grid.width; u++) {
                var point = grid.point(u, v);
                int rgb = color(point, mode, settings);
                if (mode == Layer.RELIEF || mode == Layer.HEIGHT) {
                    double dx = grid.point(u + 1, v).top() - grid.point(u - 1, v).top();
                    double dz = grid.point(u, v + 1).top() - grid.point(u, v - 1).top();
                    double slope = Math.sqrt(dx * dx + dz * dz + 4 * grid.step * grid.step);
                    double light = (dx * 0.55 + dz * 0.8) / slope;
                    rgb = shade(rgb, 1.0 + light * (point.wet() ? 0.18 : 0.56));
                }
                pixels[v * grid.width + u] = 0xff000000 | (rgb & 255) << 16 | rgb & 0x00ff00 | (rgb >> 16 & 255);
            }
        }
        synchronized (this) { if (ticket == generation) ready = new Frame(grid, mode, pixels); }
    }

    /** Only the client render thread owns native images and textures. */
    void draw(GuiGraphics g, int x, int y, int w, int h) {
        var frame = ready;
        if (frame != null && displayed != frame) {
            Grid grid = frame.grid;
            if (texture == null || displayed.grid.width != grid.width || displayed.grid.height != grid.height) {
                release();
                texture = new DynamicTexture(grid.width, grid.height, false);
                id = Minecraft.getInstance().getTextureManager().register("altum_preview", texture);
            }
            NativeImage image = texture.getPixels();
            for (int v = 0; v < grid.height; v++) for (int u = 0; u < grid.width; u++)
                image.setPixelRGBA(u, v, frame.pixels[v * grid.width + u]);
            texture.upload();
            displayed = frame;
        }
        if (id != null && displayed != null) {
            int tw = displayed.grid.width, th = displayed.grid.height;
            g.blit(id, x, y, w, h, 0.0f, 0.0f, tw, th, tw, th);
        }
    }

    Point at(double u, double v) {
        if (displayed == null || displayed != ready) return null;
        var grid = displayed.grid;
        return grid.point((int) Math.floor(u * grid.width), (int) Math.floor(v * grid.height));
    }

    private void release() {
        if (id != null) Minecraft.getInstance().getTextureManager().release(id);
        id = null;
        texture = null;
        displayed = null;
    }

    @Override public void close() {
        cancel();
        pool.shutdownNow();
        release();
        survey = null;
    }

    static int scaleColor(Layer layer, AltumSettings settings, double fraction) {
        float value = (float) ((fraction - 0.5) * (layer == Layer.HUMIDITY ? 2.8 : 3.2));
        int low = settings.world().seaLevel() - settings.usableDepth(settings.oceans().maxDepth());
        float y = (float) (low + fraction * (settings.world().height() - low));
        return 0xff000000 | color(new Point(0, 0, y, 0, value, value, 0, 0), layer, settings);
    }

    private static int color(Point p, Layer layer, AltumSettings settings) {
        if (layer == Layer.TEMPERATURE) return ramp(p.temperature, -1.6, 0, 1.6, 0x6184c8, 0xebe6bf, 0xdd563b);
        if (layer == Layer.HUMIDITY) return ramp(p.humidity, -1.4, 0, 1.4, 0xd88745, 0xe9dc96, 0x227985);
        int sea = settings.world().seaLevel();
        if (layer == Layer.HEIGHT) return p.y < sea
                ? mix(0x102453, 0x48bfcc, 1 - (sea - p.y) / settings.usableDepth(settings.oceans().maxDepth()))
                : ramp(p.y, sea, (sea + settings.world().height()) / 2.0, settings.world().height(),
                        0x4d9362, 0xb59a62, 0xf6f5f2);
        int base = biomeColor(p.path());
        if (layer == Layer.BIOMES) return switch (p.path()) {
            case "deep_ocean" -> 0x142d60;
            case "deep_frozen_ocean" -> 0x6e8ac8;
            case "deep_lukewarm_ocean" -> 0x155b87;
            case "deep_cold_ocean" -> 0x0d2151;
            case "warm_ocean" -> 0x36c0b9;
            case "lake" -> 0x75bddd;
            case "old_growth_birch_forest" -> 0x629637;
            case "old_growth_pine_taiga" -> 0x173b40;
            case "old_growth_spruce_taiga" -> 0x168365;
            case "snowy_taiga" -> 0xacc9c2;
            case "snowy_slopes" -> 0xafcbe4;
            case "snowy_beach" -> 0xb8c3d0;
            case "frozen_peaks" -> 0xfaeeff;
            case "jagged_peaks" -> 0xaca8d0;
            case "ice_spikes" -> 0x71b9e8;
            case "eroded_badlands" -> 0x98472a;
            case "wooded_badlands" -> 0x966d42;
            case "dry_riverbed" -> 0xf7a565;
            case "stony_shore" -> 0xaca391;
            case "windswept_forest" -> 0x56806d;
            case "windswept_hills" -> 0x679678;
            case "bamboo_jungle" -> 0x55ab34;
            case "sparse_jungle" -> 0x80b734;
            case "mangrove_swamp" -> 0x726836;
            case "willow_swamp" -> 0x62884b;
            case "sunflower_plains" -> 0xe9cc4c;
            case "savanna_plateau" -> 0xb88e55;
            case "windswept_savanna" -> 0xd79c4f;
            case "flower_forest" -> 0xbc73a4;
            case "mushroom_fields" -> 0x926496;
            default -> base;
        };
        if (p.wet()) {
            double depth = p.water - p.y;
            return ramp(depth, 0, 47, Math.max(64, settings.usableDepth(settings.oceans().maxDepth())),
                    0x58c4c4, 0x24639a, 0x102953);
        }
        double rise = Math.max(0, p.y - sea);
        int rock = mix(base, 0xaba18a, Math.clamp((rise - 170) / 620, 0.0, 0.78));
        return mix(rock, 0xf6f7fa, (p.y - settings.terrain().snowLine() + 55) / 120.0);
    }

    private static int biomeColor(String path) {
        return switch (path) {
            case "frozen_ocean", "deep_frozen_ocean", "frozen_river" -> 0x95c1de;
            case "river", "lake" -> 0x3c9acc;
            case "ocean", "deep_ocean" -> 0x245889;
            case "warm_ocean", "lukewarm_ocean", "deep_lukewarm_ocean" -> 0x198c9b;
            case "cold_ocean", "deep_cold_ocean" -> 0x253d75;
            case "beach" -> 0xefe1a4;
            case "desert" -> 0xe7be77;
            case "badlands", "eroded_badlands", "wooded_badlands", "dry_riverbed" -> 0xbd6846;
            case "jungle", "bamboo_jungle", "sparse_jungle" -> 0x2d8440;
            case "forest", "windswept_forest" -> 0x427344;
            case "dark_forest" -> 0x204934;
            case "birch_forest", "old_growth_birch_forest" -> 0x82a84e;
            case "swamp", "mangrove_swamp", "willow_swamp" -> 0x557c56;
            case "taiga", "old_growth_pine_taiga", "old_growth_spruce_taiga" -> 0x2b6053;
            case "snowy_taiga", "grove" -> 0x75968f;
            case "meadow", "sunflower_plains" -> 0xb0c856;
            case "savanna", "savanna_plateau", "windswept_savanna" -> 0xbca354;
            case "stony_shore", "stony_peaks", "windswept_gravelly_hills" -> 0x8c928b;
            case "cherry_grove", "flower_forest" -> 0xde94aa;
            case "mushroom_fields" -> 0xad7599;
            case "snowy_plains", "snowy_slopes", "snowy_beach", "frozen_peaks", "jagged_peaks", "ice_spikes" -> 0xdce9ea;
            default -> 0x88af61;
        };
    }

    private static int ramp(double x, double a, double b, double c, int lo, int mid, int hi) {
        return x <= b ? mix(lo, mid, (x - a) / (b - a)) : mix(mid, hi, (x - b) / (c - b));
    }

    private static int mix(int a, int b, double t) {
        int f = (int) (256 * Math.clamp(t, 0.0, 1.0));
        int rb = ((a & 0xff00ff) * (256 - f) + (b & 0xff00ff) * f) >>> 8 & 0xff00ff;
        int green = ((a & 0xff00) * (256 - f) + (b & 0xff00) * f) >>> 8 & 0xff00;
        return rb | green;
    }

    private static int shade(int rgb, double factor) {
        return factor < 1 ? mix(0x071827, rgb, factor) : mix(rgb, 0xfffaeb, (factor - 1) * 0.85);
    }
}
