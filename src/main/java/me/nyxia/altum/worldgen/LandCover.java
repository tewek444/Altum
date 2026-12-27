package me.nyxia.altum.worldgen;

import me.nyxia.altum.worldgen.noise.Fbm;
import me.nyxia.altum.worldgen.noise.Hash;

/**
 * The regional climate chooses the forest. The relief decides where it opens up, on the scale
 * of a view across a valley. The original climate pick still controls terrain displacement.
 * The cover never feeds back into the heights sampled for the next stand of trees.
 */
final class LandCover {
    private static final int GRID = 96;
    private final TerrainEngine.SharedCache<Site> samples = new TerrainEngine.SharedCache<>(128, 128);
    private final TerrainEngine.SharedCache<Profile> openings = new TerrainEngine.SharedCache<>(128, 128);
    private final BiomeCatalog.Resolved biomes;
    private final double size;
    private final Fbm district, stand, margins, clearings;

    LandCover(long seed, BiomeCatalog.Resolved biomes, double size) {
        this.biomes = biomes;
        this.size = size;
        // Independent streams so the existing river and mountain seeds stay fixed.
        district = new Fbm(Hash.mix(seed, 0x4C414E44L), 2, 0.36);
        stand = new Fbm(Hash.mix(seed, 0x5354414EL), 2, 0.32);
        margins = new Fbm(Hash.mix(seed, 0x474C4144L), 2, 0.43);
        clearings = new Fbm(Hash.mix(seed, 0x4652414DL), 2, 0.37);
    }

    private static double fade(double lo, double hi, double value) {
        double f = Math.clamp((value - lo) / (hi - lo), 0, 1);
        return f * f * (3 - 2 * f);
    }

    record Site(double height, double temperature, double humidity, double region) {}

    private Site site(TerrainEngine engine, int x, int z) {
        var hit = samples.get(x, z);
        if (hit != null) return hit.value();
        Site sample = engine.groundForCover(x * (double) GRID, z * (double) GRID);
        samples.put(x, z, sample);
        return sample;
    }

    record Profile(double open, double foothill, double steep, double elevation, double temperature, double humidity,
                   double region) {
        /** Quadratic B-spline. One anomalous ridge sample cannot dictate an entire biome. */
        Profile smooth(Profile left, Profile right, double offset) {
            double a = 0.5 * (0.5 - offset) * (0.5 - offset);
            double b = 0.75 - offset * offset;
            double c = 1 - a - b;
            return new Profile(a * left.open + b * open + c * right.open,
                    a * left.foothill + b * foothill + c * right.foothill,
                    a * left.steep + b * steep + c * right.steep,
                    a * left.elevation + b * elevation + c * right.elevation,
                    a * left.temperature + b * temperature + c * right.temperature,
                    a * left.humidity + b * humidity + c * right.humidity,
                    a * left.region + b * region + c * right.region);
        }
    }

    private Profile opening(TerrainEngine engine, int x, int z) {
        var hit = openings.get(x, z);
        if (hit != null) return hit.value();
        Site center = site(engine, x, z);
        double h = center.height;
        double w = site(engine, x - 2, z).height, e = site(engine, x + 2, z).height;
        double n = site(engine, x, z - 2).height, s = site(engine, x, z + 2).height;
        double low = Math.min(Math.min(w, e), Math.min(n, s));
        double high = Math.max(Math.max(w, e), Math.max(n, s));
        double hollow = (w + e + n + s) * 0.25 - h;
        // A wall on one side of a valley is useful. A drop in front of it means we are still on the slope.
        double floor = fade(44, 1, h - low);
        double rim = fade(40, 170, high - h) * fade(110, 15, h - low);
        double steep = fade(0.24, 0.78, (h - low) / (GRID * 2));
        Profile open = new Profile(0.39 * floor + 0.20 * fade(-18, 19, hollow) + 0.24 * rim, rim, steep,
                h - engine.sea, center.temperature, center.humidity, center.region);
        openings.put(x, z, open);
        return open;
    }

    // A worker normally spends hundreds of columns in one 96-block cell.
    // Transpose its nine immutable profiles once, then evaluate the rows directly.
    // Nothing here retains the engine or a reference to the shared cache.
    static final class Window {
        int x = Integer.MIN_VALUE, z = Integer.MIN_VALUE;
        private final double[] open = new double[9], foothill = new double[9], steep = new double[9];
        private final double[] elevation = new double[9], temperature = new double[9], humidity = new double[9], region = new double[9];

        void set(int index, Profile p) {
            open[index] = p.open;
            foothill[index] = p.foothill;
            steep[index] = p.steep;
            elevation[index] = p.elevation;
            temperature[index] = p.temperature;
            humidity[index] = p.humidity;
            region[index] = p.region;
        }

        private record Weights(double a, double b, double c) {
            static Weights at(double offset) {
                double a = 0.5 * (0.5 - offset) * (0.5 - offset);
                double b = 0.75 - offset * offset;
                return new Weights(a, b, 1 - a - b);
            }

            double sample(double[] p, Weights vertical) {
                double top = a * p[0] + b * p[1] + c * p[2];
                double middle = a * p[3] + b * p[4] + c * p[5];
                double bottom = a * p[6] + b * p[7] + c * p[8];
                return vertical.a * top + vertical.b * middle + vertical.c * bottom;
            }
        }

        Profile sample(double u, double v) {
            var h = Weights.at(u);
            var vertical = Weights.at(v);
            return new Profile(h.sample(open, vertical), h.sample(foothill, vertical), h.sample(steep, vertical),
                    h.sample(elevation, vertical), h.sample(temperature, vertical), h.sample(humidity, vertical),
                    h.sample(region, vertical));
        }
    }

    private final ThreadLocal<Window> window = ThreadLocal.withInitial(Window::new);

    private Profile relief(TerrainEngine engine, double x, double z) {
        double gx = x / GRID, gz = z / GRID;
        int i = (int) Math.floor(gx + 0.5), j = (int) Math.floor(gz + 0.5);
        var w = window.get();
        if (w.x != i || w.z != j) {
            int k = 0;
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) w.set(k++, opening(engine, i + dx, j + dz));
            }
            w.x = i;
            w.z = j;
        }
        return w.sample(gx - i, gz - j);
    }

    private double bias(String path) {
        return biomes.tuned ? 0.27 * biomes.bias(path) : 0;
    }

    /** Follow each base belt on both sides of a boundary. Named variants retain their local footprint. */
    private static boolean belt(String name) {
        return switch (name) {
            case "forest", "dark_forest", "taiga", "old_growth_spruce_taiga", "jungle", "sparse_jungle",
                    "desert", "savanna", "savanna_plateau", "snowy_taiga", "snowy_plains", "plains", "meadow" -> true;
            default -> false;
        };
    }

    boolean floodplain(TerrainEngine engine, double x, double z, double elevation) {
        if (elevation <= 6) return true;
        Profile p = relief(engine, x, z);
        double shelf = Math.clamp(p.elevation - elevation, -2, 7) * fade(6, 12, elevation);
        return elevation + 0.48 * shelf <= 12.5 + 2.4 * margins.sample(x, z, 740);
    }

    double grovePatch(double x, double z) {
        return clearings.sample(x, z, 1000);
    }

    int place(TerrainEngine engine, TerrainEngine.Column col, double x, double z, double t, double humidity,
              double mountain, double valleyDepth, String name, int original) {
        if (col != null) {
            col.woodland = 1;
            col.copse = 0;
            col.glade = 0;
        }
        boolean ordinary = belt(name);
        if (!ordinary && !name.startsWith("old_growth_") && !name.equals("flower_forest")
                && !name.equals("bamboo_jungle") && !name.equals("birch_forest")) return original;

        double fringe = engine.settings.climate().biomeEdge();
        double local = margins.sample(x, z, 740);
        Profile ground = relief(engine, x + 34 * local, z + 34 * margins.sample(z, x, 540));
        double localTemperature = t;
        if (ordinary) {
            double blend = 0.95 - 0.19 * fringe;
            t += blend * (ground.temperature - t);
            humidity += blend * (ground.humidity - humidity);
            String cover = engine.baseBelt(t, humidity, ground.region);
            if (belt(cover) && biomes.on(cover)) {
                name = cover;
                original = BiomeCatalog.index(name);
            }
        }
        if (name.equals("desert") || name.equals("snowy_plains")) return original;
        // A few sheltered stands break up an otherwise treeless plain. Keep the centre of wide,
        // flat basins open. Natural fields produced below already have their own edge gradient.
        if (name.equals("plains") || name.equals("meadow")) {
            if (col != null && t > -0.75 && ground.open < 0.69 && ground.steep < 0.54) {
                double grove = engine.standPatch(x, z) + 0.50 * grovePatch(x, z)
                        + 0.50 * (0.50 - ground.open) + 0.10 * local;
                col.copse = fade(0.37, 0.61, grove) * fade(0.69, 0.51, ground.open)
                        * fade(0.54, 0.18, ground.steep);
            }
            return original;
        }
        boolean rare = name.startsWith("old_growth_") || name.equals("flower_forest") || name.equals("bamboo_jungle");
        double province = district.sample(x, z, 4100 * size);
        boolean deciduous = name.equals("forest") || name.equals("dark_forest");
        boolean boreal = name.equals("taiga") || name.equals("snowy_taiga");
        boolean tropical = name.equals("jungle");
        double exposure = ground.open + 0.50 * province + 0.045 * local * fringe
                + 0.14 * fade(6, 55, valleyDepth) - 0.555 - 0.17 * humidity - 0.08 * mountain;

        if (tropical) {
            // A sparse canopy on the cool side of a rain forest and in its broad lowland clearings.
            // On a steep climb the local air can already be cold while the valley average is still warm.
            double front = Math.min(t, localTemperature + 0.015);
            exposure = Math.max(0.65 * exposure - 0.085, 0.54 - front + 0.078 * province);
            if (biomes.on("sparse_jungle") && exposure + bias("sparse_jungle") - bias(name) > 0) {
                return BiomeCatalog.index("sparse_jungle");
            }
        } else if (deciduous || boreal) {
            boolean snowy = name.equals("snowy_taiga");
            if (boreal) exposure -= 0.060 + 0.10 * fade(0.26, -0.5, humidity);
            boolean upland = t > -0.75 && ground.elevation + 180 * ground.foothill + 105 * mountain > 104;
            String field = snowy ? "snowy_plains" : upland ? "meadow" : "plains";
            if (biomes.on(field)) {
                if (biomes.tuned) exposure += bias(field) - bias(name);
                if (exposure > 0) {
                    if (col != null && !snowy) {
                        double shelter = Math.clamp((engine.standPatch(x, z) - 0.14) * 2.3, 0, 1);
                        col.copse = (0.16 + 0.84 * fade(0.25, 0, exposure)) * shelter;
                    }
                    return BiomeCatalog.index(field);
                }
            }
            if (deciduous) {
                // A light grove is a continuous piece of woodland, never a particular contour.
                double light = stand.sample(x + 7300, z - 2500, 3050 * size * biomes.sizeOf("birch_forest"));
                light += 0.15 * ground.open - 0.18 * Math.abs(humidity - 0.18) + 0.08 * local;
                double grove = stand.sample(x, z, 3000 * size * biomes.sizeOf("cherry_grove"));
                double bloom = grove + 0.37 * ground.foothill - 0.25 * Math.abs(t - 0.05)
                        + 0.14 * fade(25, 115, ground.elevation) - 0.42 * ground.steep;
                if (biomes.on("cherry_grove") && bloom + bias("cherry_grove") > 0.70) {
                    original = BiomeCatalog.index("cherry_grove");
                    exposure -= 0.10;
                } else if (biomes.on("birch_forest") && light + bias("birch_forest") > 0.53) {
                    name = "birch_forest";
                    original = BiomeCatalog.index(name);
                }
            }
        }
        if (col != null) {
            double floor = rare ? 0.54 : name.equals("birch_forest") ? 0.34 : 0.06;
            col.woodland = floor + (1 - floor) * fade(0.014, -0.29, exposure);
            // Within a large stand the crest and the hollow can share a biome, but not a canopy.
            // Both the tree pass and the plants beneath it use this same continuous field.
            if (ground.open > 0.18 && ground.steep < 0.30) {
                switch (BiomeCatalog.get(original).path()) {
                    case "forest", "dark_forest", "taiga", "old_growth_spruce_taiga", "old_growth_pine_taiga" -> {
                        double clump = engine.standPatch(x, z);
                        double sun = ground.open + 0.43 * ground.foothill + 0.12 * local
                                + 0.27 * grovePatch(x, z) + 0.077 * clump;
                        double gap = fade(0.525, 0.69, sun) * fade(0.30, 0.06, ground.steep)
                                * fade(0.18, 0.39, ground.open) * fade(5, 20, ground.elevation);
                        // Retain small groups in a few sheltered pockets inside a larger glade.
                        if (gap > 0) {
                            double pocket = 0.48 * clump - 0.85 * engine.groundPatch(x, z);
                            gap *= 1 - 0.94 * fade(0.31, 0.55, pocket);
                        }
                        col.glade = (float) gap;
                        col.woodland *= 1 - 0.985 * gap;
                    }
                }
            }
        }
        return original;
    }
}
