package me.nyxia.altum.worldgen;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import me.nyxia.altum.config.AltumSettings;
import me.nyxia.altum.worldgen.BiomeCatalog.Role;
import me.nyxia.altum.worldgen.BiomeCatalog.Shape;
import me.nyxia.altum.worldgen.noise.Fbm;
import me.nyxia.altum.worldgen.noise.Hash;

/**
 * Deterministic description of the whole Overworld surface. Every value depends only on the world seed,
 * the settings and the queried coordinates, never on the order in which chunks are generated.
 *
 * <p>Instances are shared between threads; per-thread caches only memoize pure results.
 */
public final class TerrainEngine {
    private static final Map<Key, TerrainEngine> ENGINES = new ConcurrentHashMap<>();

    private record Key(long seed, AltumSettings settings) {}

    public static TerrainEngine get(long seed, AltumSettings settings) {
        if (ENGINES.size() > 8) ENGINES.clear();
        return ENGINES.computeIfAbsent(new Key(seed, settings), key -> new TerrainEngine(key.seed, key.settings, true));
    }

    /** An isolated sampler. Moving a large overview must not evict live chunk tiles or retain many draft worlds. */
    public static TerrainEngine preview(long worldSeed, AltumSettings settings) {
        return new TerrainEngine(EngineSeed.ofWorldSeed(worldSeed), settings.validate(), false);
    }

    public Column samplePreview(int x, int z) {
        return compute(x, z, true);
    }

    public final AltumSettings settings;
    /** Rocks of the underground layers. */
    public final Geology geology;
    public final BiomeCatalog.Resolved biomes;
    public final long seed;
    public final int minY;
    public final int top;
    public final int sea;
    private final double sizeMul;
    /** The [terrain] settings. */
    private final me.nyxia.altum.config.AltumSettings.Terrain terrain;
    private final int oceanUsableDepth;
    private final int lakeUsableDepth;

    private final Fbm warpX;
    private final Fbm warpZ;
    private final Fbm continent;
    private final Fbm temperature;
    private final Fbm humidity;
    private final Fbm mountainBelt;
    private final Fbm peaks;
    private final Fbm hillMask;
    private final Fbm hills;
    private final Fbm lowland;
    private final Fbm oceanDepth;
    private final Fbm underwaterRidges;
    private final Fbm trenches;
    private final Fbm detail;
    private final Fbm archipelagoMask;
    private final Fbm shapeNoise;
    private final Fbm biomeWarp;
    private final Fbm specialNoise;
    private final Fbm riverWarpX;
    private final Fbm riverWarpZ;
    private final Fbm riverWidth;
    private final Fbm[] riverLayers;
    private final double[] riverWidths;
    private final double[] riverPeriods;
    private final Fbm delta;
    private final Fbm rough;
    // Plateaus with escarpments, mountain kinds and giant ranges.
    private final Fbm provinces;
    private final Fbm tablelands;
    private final Fbm stepHeight;
    private final Fbm giantBelt;
    private final Fbm mountainClass;
    private final Fbm mountainSharpness;
    private final Fbm mountainWidth;
    private final Fbm mountainDetail;
    private final Fbm uplift;
    private final Fbm lavaField;
    private final Fbm lavaWidth;
    /** New worlds: which variant of a climate's biome (birch or flower forest, bamboo jungle...), in large patches. */
    private final Fbm variety;
    final LandCover landCover;
    // Creased hills and the warp that bends their creases.
    private final Fbm creases;
    private final Fbm creaseWarp;
    // Frayed biome borders: broad fingers and fine fray that displace the climate sample near region edges.
    private final Fbm biomeEdge;
    private final Fbm biomeFray;

    private final double oceanThreshold;
    private final double continentSigma;
    private final double continentMean;
    private final double temperatureSigma;
    private final double humiditySigma;

    private final int lake = BiomeCatalog.index("lake");
    private final int river = BiomeCatalog.index("river");
    private final int frozenRiver = BiomeCatalog.index("frozen_river");
    private final int beach = BiomeCatalog.index("beach");
    private final int snowyBeach = BiomeCatalog.index("snowy_beach");
    private final int stonyShore = BiomeCatalog.index("stony_shore");
    private final int lushCaves = BiomeCatalog.index("lush_caves");
    private final int glowingCaves = BiomeCatalog.index("glowing_caves");
    private final int dryRiverbed = BiomeCatalog.index("dry_riverbed");
    private final int willowSwamp = BiomeCatalog.index("willow_swamp");
    private final int mushroom = BiomeCatalog.index("mushroom_fields");
    private final int deepDark = BiomeCatalog.index("deep_dark");
    private final int lavaRivers = BiomeCatalog.index("lava_rivers");

    // Resolve fixed climate boundaries once, including for preview engines.
    private final Belt[][] lowlands, highlands;
    private final double[] oceanLevels, deepOceanLevels;
    private final double riverFreeze, beachFreeze, rockLimit, dryFraction;
    private final double lushStart, glowStart, darkShift, lavaPeriod, lavaScale;

    private final SharedCache<Site> siteCache = new SharedCache<>(16, 16, Role.values().length * 6);
    private final SharedCache<LakeShape> lakeCache = new SharedCache<>(32, 32);
    private final SharedCache<Formation> formationCache = new SharedCache<>(128, 64);
    private final SharedCache<IslandSpec> islandCache = new SharedCache<>(32, 16, TerrainEngine.ISLAND_SCALES);
    private final SharedCache<SwampSpec> swampCache = new SharedCache<>(32, 32);

    private TerrainEngine(long seed, AltumSettings settings, boolean active) {
        this.seed = seed;
        this.settings = settings;
        this.geology = new Geology(seed);
        this.biomes = new BiomeCatalog.Resolved(settings);
        lowlands = tuneBelts(false);
        highlands = tuneBelts(true);
        oceanLevels = tuneOcean("frozen_ocean", "cold_ocean", "ocean", "lukewarm_ocean", "warm_ocean");
        deepOceanLevels = tuneOcean("deep_frozen_ocean", "deep_cold_ocean", "deep_ocean", "deep_lukewarm_ocean", "deep_lukewarm_ocean");
        riverFreeze = T_LEVELS[0] + 0.25 * biomes.boundary(frozenRiver, river);
        beachFreeze = T_LEVELS[0] + 0.25 * biomes.boundary(snowyBeach, beach);
        rockLimit = 0.48 - 0.25 * biomes.boundary(stonyShore, beach);
        dryFraction = 0.85 + 0.15 * biomes.influence(dryRiverbed);
        // Keep tunnels continuous when the player changes their vegetation.
        lushStart = -0.12 - 0.12 * biomes.influence(lushCaves);
        glowStart = 0.18 + 0.15 * biomes.boundary(lushCaves, glowingCaves);
        darkShift = 0.24 * biomes.influence(deepDark);
        lavaPeriod = LAVA_PERIOD / Math.sqrt(Math.clamp(biomes.weightRatio("lava_rivers"), 0.125, 8));
        lavaScale = Math.sqrt(biomes.size[lavaRivers]);
        var w = settings.world();
        this.minY = w.minY();
        this.top = w.height();
        this.sea = w.seaLevel();
        this.sizeMul = settings.biomes().globalSizeMultiplier();
        this.terrain = settings.terrain();
        this.landCover = new LandCover(seed, biomes, sizeMul);
        if (active) SnowLine.start = SnowLine.startFor(terrain);
        this.oceanUsableDepth = settings.usableDepth(settings.oceans().maxDepth());
        this.lakeUsableDepth = settings.usableDepth(settings.lakes().maxDepth());
        int salt = 0;
        warpX = new Fbm(Hash.mix(seed, ++salt), 3, 0.5);
        warpZ = new Fbm(Hash.mix(seed, ++salt), 3, 0.5);
        continent = new Fbm(Hash.mix(seed, ++salt), 8, 0.55);
        temperature = new Fbm(Hash.mix(seed, ++salt), 4, 0.35);
        humidity = new Fbm(Hash.mix(seed, ++salt), 4, 0.35);
        mountainBelt = new Fbm(Hash.mix(seed, ++salt), 4, 0.5);
        peaks = new Fbm(Hash.mix(seed, ++salt), 6, 0.5);
        hillMask = new Fbm(Hash.mix(seed, ++salt), 3, 0.5);
        hills = new Fbm(Hash.mix(seed, ++salt), 4, 0.5);
        lowland = new Fbm(Hash.mix(seed, ++salt), 3, 0.5);
        oceanDepth = new Fbm(Hash.mix(seed, ++salt), 3, 0.5);
        underwaterRidges = new Fbm(Hash.mix(seed, ++salt), 4, 0.5);
        trenches = new Fbm(Hash.mix(seed, ++salt), 3, 0.45);
        detail = new Fbm(Hash.mix(seed, ++salt), 3, 0.5);
        archipelagoMask = new Fbm(Hash.mix(seed, ++salt), 3, 0.5);
        shapeNoise = new Fbm(Hash.mix(seed, ++salt), 3, 0.5);
        biomeWarp = new Fbm(Hash.mix(seed, ++salt), 3, 0.5);
        specialNoise = new Fbm(Hash.mix(seed, ++salt), 3, 0.5);
        riverWarpX = new Fbm(Hash.mix(seed, ++salt), 2, 0.5);
        riverWarpZ = new Fbm(Hash.mix(seed, ++salt), 2, 0.5);
        riverWidth = new Fbm(Hash.mix(seed, ++salt), 2, 0.5);
        delta = new Fbm(Hash.mix(seed, ++salt), 2, 0.4);
        rough = new Fbm(Hash.mix(seed, ++salt), 2, 0.5);
        provinces = new Fbm(Hash.mix(seed, ++salt), 4, 0.5);
        tablelands = new Fbm(Hash.mix(seed, ++salt), 2, 0.5);
        stepHeight = new Fbm(Hash.mix(seed, ++salt), 2, 0.5);
        giantBelt = new Fbm(Hash.mix(seed, ++salt), 3, 0.5);
        mountainClass = new Fbm(Hash.mix(seed, ++salt), 2, 0.5);
        mountainSharpness = new Fbm(Hash.mix(seed, ++salt), 2, 0.5);
        mountainWidth = new Fbm(Hash.mix(seed, ++salt), 2, 0.5);
        mountainDetail = new Fbm(Hash.mix(seed, ++salt), 7, 0.42);
        uplift = new Fbm(Hash.mix(seed, ++salt), 3, 0.5);
        lavaField = new Fbm(Hash.mix(seed, ++salt), 2, 0.4);
        lavaWidth = new Fbm(Hash.mix(seed, ++salt), 2, 0.5);
        variety = new Fbm(Hash.mix(seed, ++salt), 2, 0.45);
        creases = new Fbm(Hash.mix(seed, ++salt), 5, 0.5);
        creaseWarp = new Fbm(Hash.mix(seed, ++salt), 2, 0.5);
        biomeEdge = new Fbm(Hash.mix(seed, ++salt), 3, 0.55);
        biomeFray = new Fbm(Hash.mix(seed, ++salt), 3, 0.6);
        var r = settings.rivers();
        int layers = r.maxWidth() == r.minWidth() ? 1 : r.maxWidth() <= 2 * r.minWidth() ? 2 : 4;
        riverLayers = new Fbm[layers];
        riverWidths = new double[layers];
        riverPeriods = new double[layers];
        for (int i = 0; i < layers; i++) {
            riverLayers[i] = new Fbm(Hash.mix(seed, 1000 + i), 2, 0.35);
            double f = layers == 1 ? 1 : (double) (layers - 1 - i) / (layers - 1);
            riverWidths[i] = r.minWidth() * Math.pow((double) r.maxWidth() / r.minWidth(), f);
            // Wider rivers are rarer: each layer covers roughly 0.5-0.7 % of the land.
            riverPeriods[i] = 2.9 * riverWidths[i] / (0.006 + 0.002 * riverWidths[i] / r.maxWidth()) / r.frequency();
        }

        // Calibrate the ocean threshold so the requested share of a very large area is ocean.
        int n = 96;
        double[] samples = new double[n * n];
        double[] temps = new double[n * n];
        double[] hums = new double[n * n];
        double sum = 0;
        double sumSq = 0;
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                double x = (i - n / 2.0) * 9001.0 + 517;
                double z = (j - n / 2.0) * 9001.0 - 311;
                double c = rawContinent(x, z);
                samples[i * n + j] = c;
                sum += c;
                sumSq += c * c;
                temps[i * n + j] = temperature.sample(x, z, temperaturePeriod());
                hums[i * n + j] = humidity.sample(x, z, humidityPeriod());
            }
        }
        continentMean = sum / samples.length;
        continentSigma = Math.sqrt(Math.max(1e-9, sumSq / samples.length - continentMean * continentMean));
        Arrays.sort(samples);
        // Islands take a little of the ocean area; aim slightly higher to compensate.
        double target = Math.min(0.97, settings.oceans().coverage() * 1.02 + 0.004);
        oceanThreshold = samples[(int) Math.min(samples.length - 1, Math.max(0, target * samples.length))];
        temperatureSigma = sigma(temps);
        humiditySigma = sigma(hums);
    }

    private static double sigma(double[] values) {
        double s = 0;
        double sq = 0;
        for (double v : values) {
            s += v;
            sq += v * v;
        }
        double mean = s / values.length;
        return Math.sqrt(Math.max(1e-9, sq / values.length - mean * mean));
    }

    private double rawContinent(double x, double z) {
        double wx = x + 3400 * warpX.sample(x, z, 13000);
        double wz = z + 3400 * warpZ.sample(x, z, 13000);
        return continent.sample(wx, wz, 52000);
    }

    // ------------------------------------------------------------------------------------------------------
    // Column model

    /** Everything known about one block column. Values are immutable once returned. */
    public static final class Column {
        public double height;
        public double land;
        public double temperature;
        public double humidity;
        public double mountain;
        public double jag;
        public int biome;
        public int caveBiome = -1;
        public double deepDark;
        /** Water surface Y of an elevated lake covering this column, or {@link Integer#MIN_VALUE}. */
        public int lakeLevel = Integer.MIN_VALUE;
        public double pillars;
        /** Optional upper limit for rock formations, or NaN. */
        public double formationTop = Double.NaN;
        public boolean river;
        /** Open river margin, including bars and cut-off channels. Positive bend is the inside of a turn. */
        float riverBank, riverBend, bankErosion;
        /** Bit k set where the channel of river layer k (0 = widest) covers this column; for diagnostics. */
        public int riverChannels;
        /** For diagnostics: lowest share of a river kept here (1 = full river, 0 = faded out), or NaN off any channel. */
        public double riverKeep = Double.NaN;
        /** River tunnel through a mountain: air between floor and top (absolute Y); kind 0 = none. */
        public double tunnelFloor;
        public double tunnelTop = Double.NEGATIVE_INFINITY;
        public int tunnelKind;
        /** Willow swamp (bayou) strength, 0 outside. */
        public double swamp;
        /** Flooded forest density, zero in reserved boat lanes and outside Atchafalaya. */
        public double grove;
        /**
         * Cavern of a lava river near the bottom of the world: air between floor and ceiling (absolute Y), lava up to
         * {@link TerrainEngine#lavaLevel} where {@code lavaChannel}; ceiling below floor = none. {@code lavaDistance}: from
         * the river's centre line, {@code lavaHalf}: half the width of the lava.
         */
        public double lavaFloor;
        public double lavaCeiling = Double.NEGATIVE_INFINITY;
        public boolean lavaChannel;
        public double lavaDistance = Double.MAX_VALUE;
        public double lavaHalf;
        /** 1 well inside a biome region, towards 0 at its border (new worlds; trees and flowers thin out there). */
        public double edge = 1;
        /** Proximity to a climate zone or humidity belt boundary. */
        public double fringe;
        /** Additional tree retention at an opening. Does not thin the flowers in a meadow. */
        public double woodland = 1;
        /** Chance for each tree attempt in a small copse on a field or at a forest edge. */
        double copse;
        /** Light reaching the floor of a sheltered forest clearing, without changing its biome. */
        float glade;
        double shoreDistance = Double.POSITIVE_INFINITY;
        double rockCoast;
        /** Bed of a dried-up river (hot, dry country): the dry riverbed biome. */
        public boolean dryRiver;
        /**
         * In the channel of a dried-up river, which lies as deep as the river it continues: no water here, also below
         * the water level ({@code AltumChunkGenerator.fillLakes} drains it).
         */
        public boolean dryBed;
    }

    /**
     * Columns shared by all threads, one tile of 16x16 per chunk: generation steps of one chunk run on different worker
     * threads and neighbours ask for border columns, so a per-thread cache recomputed most columns several times.
     */
    private static final int TILE_WIDTH = 64;
    private static final int TILE_DEPTH = 32;
    private static final int TILES = TILE_WIDTH * TILE_DEPTH;
    private final java.util.concurrent.atomic.AtomicReferenceArray<Tile> tiles = new java.util.concurrent.atomic.AtomicReferenceArray<>(TILES);

    private static final class Tile {
        final long key;
        final java.util.concurrent.atomic.AtomicReferenceArray<Column> columns = new java.util.concurrent.atomic.AtomicReferenceArray<>(256);

        Tile(long key) {
            this.key = key;
        }
    }

    public Column column(int x, int z) {
        int tx = x >> 4;
        int tz = z >> 4;
        long key = ((long) tx << 32) ^ (tz & 0xFFFFFFFFL);
        int slot = (tx & (TILE_WIDTH - 1)) + TILE_WIDTH * (tz & (TILE_DEPTH - 1));
        Tile tile = tiles.get(slot);
        if (tile == null || tile.key != key) {
            tile = new Tile(key);
            tiles.set(slot, tile);
        }
        int index = (x & 15) | (z & 15) << 4;
        Column column = tile.columns.get(index);
        if (column == null) {
            column = compute(x, z, true);
            tile.columns.set(index, column);
        }
        return column;
    }

    private static double smooth(double edge0, double edge1, double v) {
        double t = (v - edge0) / (edge1 - edge0);
        if (t <= 0) return 0;
        if (t >= 1) return 1;
        return t * t * (3 - 2 * t);
    }

    private static double lerp(double t, double a, double b) { return a + (b - a) * t; }

    private int level(double z, double[] thresholds) {
        int i = 0;
        while (i < thresholds.length && z > thresholds[i]) i++;
        return i;
    }

    private static final double[] T_LEVELS = {-1.175, -0.385, 0.44, 0.915};
    private static final double[] H_LEVELS = {-0.84, -0.25, 0.25, 0.84};

    public double baseTemperature(double x, double z) {
        double t = temperature.sample(x, z, temperaturePeriod()) / temperatureSigma;
        // Latitude belts: a warm "equator" near Z 0 and cold "poles" half a period away, on top of the noise.
        double latitude = settings.climate().latitude();
        if (latitude > 0) t += latitude * Math.cos(z * (2 * Math.PI / (90000 * sizeMul)));
        return t;
    }

    public double baseHumidity(double x, double z) {
        return humidity.sample(x, z, humidityPeriod()) / humiditySigma;
    }

    // Shore, wind and both height offsets are shared by the range, pre-river and final
    // elevations. Keep the two offsets separate to preserve floating-point summation.
    private record Moisture(double shore, double broad, double fine, double wind) {}

    private Moisture moisture(double x, double z, double land) {
        var climate = settings.climate();
        if (climate.coastalMoisture() <= 0 && climate.rainShadow() <= 0) return null;
        double shore = land + 0.15 * biomeFray.sample(x + 800, z - 300, 620) + 0.06 * biomeFray.sample(x - 1200, z + 2100, 240);
        double wind = land > 0 && climate.rainShadow() > 0
                ? windExposure(x, z) * climate.rainShadow() * smooth(0, 0.18, land) : 0;
        return new Moisture(shore, 130 * biomeEdge.sample(x - 400, z + 900, 800),
                45 * biomeEdge.sample(x + 1600, z - 700, 260), wind);
    }

    /**
     * Humidity after the lay of the land: the sea moistens the nearby low land (fading inland and uphill), and high
     * ground dries the air — a rain shadow that grows with elevation. Wet air loses the most, near-saturated air keeps
     * its moisture, so coasts and valleys stay green while high plateaus turn dry. {@code elevation} is the height the
     * climate is taken at (for slopes and peaks: the whole range's, so a range dries as one, not ridge by ridge).
     * The land and height fades are dithered by noise, so the bands they create fray like the climate borders instead
     * of following clean contours of the coast or the relief.
     */
    private double adjustHumidity(double hu, double elevation, Moisture field) {
        if (field == null) return hu;
        var climate = settings.climate();
        // Preserve the central climate bands while softening saturated tails.
        double tail = Math.max(0, Math.abs(hu) - 0.74);
        if (tail > 0) hu = Math.copySign(0.74 + 0.26 * tail / (tail + 0.26), hu);
        double wet = 0.5 + 0.5 * hu;
        double shore = field.shore;
        double height = elevation + field.broad + field.fine;
        double coastal = climate.coastalMoisture() * smooth(0.35, 0, shore) * smooth(320, 40, height);
        wet += (1 - wet) * coastal;
        double span = Math.max(240, top - sea);
        double dry = climate.rainShadow() * Math.pow(Math.max(0, Math.min(1, height / span)), 1.4);
        wet *= 1 - dry * (1 - wet);
        double wind = field.wind;
        wet += wind * (wind > 0 ? 1 - wet : wet);
        return 2 * wet - 1;
    }

    // Sample the large-scale relief, never column(): climate must not depend on biome selection.
    private final SharedCache<Double> windCache = new SharedCache<>(128, 64);
    private static final int WIND_GRID = 512;

    private double windExposure(double x, double z) {
        double gx = x / WIND_GRID, gz = z / WIND_GRID;
        int i = (int) Math.floor(gx), j = (int) Math.floor(gz);
        double t = smooth(0, 1, gx - i);
        return lerp(smooth(0, 1, gz - j),
                lerp(t, windAt(i, j), windAt(i + 1, j)),
                lerp(t, windAt(i, j + 1), windAt(i + 1, j + 1)));
    }

    private double windAt(int i, int j) {
        var hit = windCache.get(i, j);
        if (hit != null) return hit.value();
        double x = i * (double) WIND_GRID, z = j * (double) WIND_GRID;
        double angle = 0.85 * warpX.sample(x, z, 35000);
        double dx = 1600 * Math.cos(angle), dz = 1600 * Math.sin(angle);
        double here = base(x, z).ranges;
        double up = Math.max(base(x - dx, z - dz).ranges, base(x - dx * 2, z - dz * 2).ranges - 65);
        double down = base(x + dx, z + dz).ranges;
        double exposure = 0.34 * smooth(65, 430, down - here) - 0.62 * smooth(75, 490, up - here);
        windCache.put(i, j, exposure);
        return exposure;
    }

    /** Land/sea value: negative in the ocean, about 1 deep inland. */
    public double land(double x, double z) {
        if (!settings.oceans().enabled()) return 0.6 + 0.4 * (rawContinent(x, z) - continentMean) / continentSigma;
        return (rawContinent(x, z) - oceanThreshold) / continentSigma;
    }

    /** Spacing of the climate: it changes slowly, so its regions (and their biomes) are large. */
    private double temperaturePeriod() {
        return 60000 * sizeMul;
    }

    private double humidityPeriod() {
        return 40000 * sizeMul;
    }

    /** {@code valley}: the land without hills and mountains, where rivers flow (sea level for ocean columns). */
    /** {@code ranges}: the valley plus the mean height of the mountains on it (no hills, no single ridges). */
    /**
     * {@code regional}: the land before river valleys are cut into it; {@code whole}: how much the column belongs to a
     * mountain range, which river valleys leave whole (1 inside a range, 0 away from one).
     * {@code rock}: the part of the ground that is a mountain's (river valleys never lower it).
     */
    private record Base(double height, double land, double mountain, double hilliness, double depthFactor, double valley, double ranges,
                        double regional, double whole, double rock) {}

    /** Continents, mountains and ocean floor before islands, biome shaping, lakes and rivers. */
    private Base base(double x, double z) {
        return naturalBase(x, z);
    }

    /** Unshaped land and climate around a stand of trees. Never sample a finished column here. */
    LandCover.Site groundForCover(double x, double z) {
        Base b = naturalBase(x, z);
        double height = Math.max(sea, b.height);
        ClimatePoint climate = landClimate(x, z, b, height, moisture(x, z, b.land));
        // A warm mountain gets the highland cover even if its valley floor is below the highland belt.
        // Interpolate the signed distance to both limits, as landRole does for each individual column.
        double region = regionalElevation(b, x, z);
        if (b.mountain > 0.04) {
            double slope = Math.min(height - sea + zoneDither(x, z), b.ranges - sea + 80) - slopeElevation();
            region = Math.max(region, HIGHLAND_ELEVATION + Math.min(slope, (b.mountain - 0.12) * 500));
        }
        return new LandCover.Site(height, climate.t, climate.hu, region);
    }

    double groundPatch(double x, double z) {
        return specialNoise.sample(x, z, 39) + 0.32 * detail.sample(x + 190, z, 11);
    }

    double standPatch(double x, double z) {
        return hills.sample(x - 730, z + 520, 134) + 0.21 * detail.sample(z - 920, x, 45);
    }

    private double coastType(double x, double z) {
        return provinces.sample(x - 1000, z + 3800, 6500) + 0.23 * rough.sample(x, z, 1050);
    }

    /** The sea floor at a column of the ocean ({@code l < 0}). */
    private Base ocean(double x, double z, double l) {
        double u = -l;
        double normal = 40 + 110 * (0.5 + 0.5 * oceanDepth.sample(x, z, 9000));
        if (u > 0.45) {
            double basin = smooth(0.13, 0.56, lowland.sample(x - 8100, z, 19500));
            normal += 86 * basin * smooth(0.45, 1.6, u);
        }
        // Coastal drop-off to 3-12 blocks within the first few hundred blocks, then a gradual shelf to the open ocean.
        // A long 1-block-deep shelf made noise poke out of the water as thin strips of land along every coast.
        double d = 2.5 + 10 * smooth(0, 0.06, u) + (normal - 12.5) * Math.pow(smooth(0.02, 1.1, u), 0.85);
        d -= 5 * detail.sample(x, z, 420) * smooth(0, 0.3, u);
        if (u > 0.35 && settings.oceans().underwaterMountains()) {
            double ridge = underwaterRidges.ridged(x, z, 4200);
            d -= smooth(0.55, 0.95, ridge) * smooth(0.35, 0.9, u) * normal * 0.85;
        }
        if (u > 0.75 && settings.oceans().trenches()) {
            double tx = x + 2500 * warpZ.sample(x, z, 6000);
            double t = trenches.ridged(tx, z * 0.45, 15000);
            d += smooth(0.88, 0.985, t) * smooth(0.75, 1.5, u) * Math.max(0, oceanUsableDepth - d);
        }
        if (u < 0.48) {
            double shelf = smooth(-0.02, -0.45, coastType(x, z)) * smooth(0.48, 0.06, u);
            double bank = 1.6 + 4 * smooth(0, 0.22, u) + 1.2 * detail.sample(x, z, 310);
            d = lerp(shelf, d, bank);
        }
        d = Math.min(oceanUsableDepth, Math.max(1.35, d));
        return new Base(sea - d, l, 0, 0, smooth(0.3, 1.0, u), sea, sea, sea, 0, 0);
    }

    /**
     * One continuous relief. The land rises from
     * the coast into highlands and sinks into broad basins (the regional elevation, smooth over tens of kilometres);
     * where a river flows, which only happens on low land, the land slopes down to it in a valley as wide as the height
     * it loses needs; creased hills cover everything, rugged on high ground and at the foot of mountains, smooth on
     * valley floors; the mountain ranges stand on top as in Alpha 3. Optional stepped plateaus.
     */
    private Base naturalBase(double x, double z) {
        return naturalBase(x, z, Double.NaN, Double.NaN);
    }

    private Base naturalBase(double x, double z, double temperature, double humidity) {
        double l = land(x, z);
        if (l < 0) return ocean(x, z, l);
        double span = top - sea;
        double relief = terrain.relief();
        double coastFade = smooth(0, 0.18, l);

        // ---- regional elevation: the rise from the coast, highlands and basins
        double rise = Math.pow(smooth(0, 0.6, l), 0.7);
        double highland = 0.5 + 0.5 * uplift.sample(x + 2100, z - 8800, 26000);
        double basins = 0.5 + 0.5 * lowland.sample(x, z, 9000);
        // A continuous coastal province field controls both the shelf and the dry bank.
        double coast = l < 0.36 ? coastType(x, z) : 0;
        double estuary = smooth(-0.02, -0.45, coast) * smooth(0.36, 0.04, l);
        double headland = smooth(0.20, 0.62, coast) * smooth(0.22, 0.04, l);
        double low = lerp(estuary, 1.3, 0.18) + 6 * smooth(0, 0.07, l) * (1 - estuary)
                + 3 * Math.max(0, detail.sample(x, z, 180)) * coastFade
                + headland * (1.4 + 30 * smooth(0, 0.045, l));
        rise *= 1 - 0.88 * estuary;
        coastFade *= 1 - 0.92 * estuary;
        double regional = sea + low + span * 0.12 * relief * rise * (0.3 + 0.7 * Math.pow(highland, 1.3)) * (0.65 + 0.35 * basins);
        double pw = 1100;
        double px = x + pw * warpX.sample(x + 7100, z - 2300, 4200);
        double pz = z + pw * warpZ.sample(x - 5300, z + 6100, 4200);
        if (l > 0.04 && terrain.plateaus() > 0) {
            // Tablelands: flat levels separated by escarpments, as in Alpha 3 but only as strong as the setting.
            double inland = smooth(0.04, 0.5, l);
            double level = Math.max(0, (provinces.sample(px, pz, 12000) + 0.12) / 0.15);
            if (level > 0) {
                double table = smooth(-0.05, 0.35, tablelands.sample(x, z, 18000));
                int k = (int) level;
                double f = level - k;
                double cliff = 0.1 + 0.08 * (0.5 + 0.5 * stepHeight.sample(x + 900, z, 700));
                double stepped = k + smooth(1 - cliff, 1, f);
                double levels = Math.min(4.5, lerp(table, level * 0.8, stepped));
                double stepH = (30 + 22 * (0.5 + 0.5 * stepHeight.sample(x, z, 6000))) * Math.min(1, span / 400.0);
                regional += levels * stepH * inland * relief * terrain.plateaus();
            }
        }

        // ---- river valleys: only low land has rivers (they flow at sea level); the valley floor slopes down to them
        double valley = regional;
        double open = 1;
        if (settings.rivers().enabled()) {
            double drop = Math.max(0, regional - sea - 4);
            double presence = riverPresence(regional);
            if (presence > 0 && drop > 0) {
                double[] distances = valleyDistances(x, z);
                double vary = 0.6 + 0.9 * smooth(-0.6, 0.6, rough.sample(x + 700, z - 300, 5000));
                for (int k = 0; k < riverLayers.length; k++) {
                    double reach = terrain.valleyWidth() * (450 + 4 * riverWidths[k] + 7 * drop) * vary;
                    double t = distances[k] / reach;
                    if (t >= 1) continue;
                    double side = smooth(0, 1, t);
                    valley = Math.min(valley, regional - drop * presence * (1 - side));
                    open = Math.min(open, lerp(presence, 1, side));
                }
            }
        }

        // ---- mountains
        double[] m = mountains(x, z, l, px, pz, span);
        double mountain = m[0];
        double mountainHeight = m[1];
        double envelope = m[2];

        // Mountains are left alone by river valleys: neither their footing nor their own relief is lowered (a river reaching a
        // range goes through it in a gorge or a tunnel). A range on the lowered valley floor sank towards every river near
        // it and split from its own upper part (a second layer), and its ridges were smoothed away like a flood plain.
        double whole = smooth(30, 250, envelope);
        open = lerp(whole, open, 1);
        double footing = valley + (regional - valley) * whole;

        // ---- creased hills
        double hilliness = smooth(-0.35, 0.5, hillMask.sample(x, z, 6500));
        double foothills = smooth(0, 0.45, mountain);
        double elevation = footing - sea;
        double amp = (70 + 150 * hilliness + 60 * foothills) * (0.7 + 0.3 * smooth(0, 200, elevation))
                * coastFade * terrain.roughness() * relief * (0.2 + 0.8 * smooth(0.1, 0.9, open));
        double wx = x + 260 * creaseWarp.sample(x, z, 2600);
        double wz = z + 260 * creaseWarp.sample(z + 5100, x - 3300, 2600);
        // A broad plain can span several hill crests. Use continuous climate, not the final biome ID:
        // a hard biome multiplier would put a step at every boundary.
        double warmth = Double.isNaN(temperature) ? baseTemperature(x, z) : temperature;
        double aridity = smooth(-0.2, -0.95, Double.isNaN(humidity) ? baseHumidity(x, z) : humidity);
        double grassland = aridity * smooth(0.86, 0.28, warmth);
        double sheltered = smooth(0.24, 0.02, mountain) * (1 - whole);
        double basin = smooth(-0.32, 0.37, lowland.sample(x + 1700, z - 3300, 5300) + 0.21 * grassland);
        double levelGround = sheltered * basin * (0.76 + 0.24 * aridity);
        double rolling = levelGround == 0 ? 0 : 0.09 * hills.sample(x, z, 1800) + 0.012 * detail.sample(x, z, 260);
        double creased = creases.creased(wx, wz, 2200, 0.0015) - 0.3;
        double hill = amp * lerp(levelGround, creased, rolling * (1 - 0.92 * grassland));
        // Hills never dig below the sea: low ground stays dry land.
        if (elevation > 2) hill = Math.max(hill, 2 - elevation);
        return new Base(footing + hill + mountainHeight, l, mountain, Math.max(hilliness, foothills), 0, valley, footing + envelope, regional,
                whole, mountainHeight);
    }

    /**
     * Natural style: how fully a river flows over land of a regional elevation (before valleys). Rivers flow at sea
     * level, so they cut valleys into the land as deep as it lies; above about 150 blocks they fade out, their valleys
     * running on up into the hills.
     */
    private double riverPresence(double regional) {
        return smooth(230, 150, regional - sea);
    }

    /** Grid step of the river valley distances (they change smoothly over hundreds of blocks). */
    private static final int VALLEY_GRID = 16;
    private final SharedCache<double[]> valleyCache = new SharedCache<>(256, 256);

    /** Distance from a column to the large-scale course of each river layer, interpolated from a 16-block grid. */
    private double[] valleyDistances(double x, double z) {
        double gx = x / VALLEY_GRID;
        double gz = z / VALLEY_GRID;
        int ix = (int) Math.floor(gx);
        int iz = (int) Math.floor(gz);
        double tx = gx - ix;
        double tz = gz - iz;
        double[] a = valleyAt(ix, iz);
        double[] b = valleyAt(ix + 1, iz);
        double[] c = valleyAt(ix, iz + 1);
        double[] d = valleyAt(ix + 1, iz + 1);
        // Consumed synchronously before any further elevation query on this thread.
        // Never reuse one of the shared immutable grid entries as output.
        double[] out = samples().valleys;
        for (int k = 0; k < out.length; k++) out[k] = lerp(tz, lerp(tx, a[k], b[k]), lerp(tx, c[k], d[k]));
        return out;
    }

    private double[] valleyAt(int ix, int iz) {
        var hit = valleyCache.get(ix, iz);
        if (hit != null) return hit.value();
        double x = (double) ix * VALLEY_GRID;
        double z = (double) iz * VALLEY_GRID;
        double[] out = new double[riverLayers.length];
        for (int k = 0; k < out.length; k++) {
            // The course without its meanders: a smooth field, and the meanders stay inside the valley.
            double n = riverCourse(k, x, z);
            double e = 16;
            double fx = (riverCourse(k, x + e, z) - n) / e;
            double fz = (riverCourse(k, x, z + e) - n) / e;
            out[k] = Math.abs(n) / Math.max(Math.sqrt(fx * fx + fz * fz), 1e-7);
        }
        valleyCache.put(ix, iz, out);
        return out;
    }

    /** Mountain share, height and the mean height of the range (envelope) at a column of land. */
    private double[] mountains(double x, double z, double l, double px, double pz, double span) {
        if (l <= 0.03) return new double[3];
        // ---- mountains: ranges along ridged belts, each with its own size, sharpness and width
        double width = 0.5 + 0.5 * mountainWidth.sample(x, z, 15000);
        double belt = mountainBelt.ridged(x + 900, z - 1300, 17000);
        // terrain.mountains moves the edge of the belts: fewer and narrower ranges below 1, more above.
        double shift = 0.3 * (1 - terrain.mountains());
        double mountain = smooth(lerp(width, 0.56, 0.36) + shift, lerp(width, 0.74, 0.62) + shift, belt) * smooth(0.03, 0.4, l);
        double massif = smooth(0.35, 0.7, hillMask.sample(x - 4000, z + 2500, 9000)) * smooth(0.1, 0.8, l) * 0.6
                * Math.min(1.5, terrain.mountains());
        mountain = Math.max(mountain, massif * smooth(0.3, 0.55, belt));
        double mountainHeight = 0;
        double envelope = 0;
        if (mountain > 0) {
            double size = smooth(-0.35, 0.45, mountainClass.sample(x, z, 21000));
            double sharp = smooth(-0.3, 0.4, mountainSharpness.sample(x, z, 16000));
            double maxH = Math.min(span - 50, span * lerp(size, 0.11, 0.36));
            double range = maxH * Math.pow(mountain, 0.7);
            envelope = range * 0.5;
            // Mixing wavelengths inside x / period compresses mountains into stripes far from
            // the origin. Crossfade two stationary fields instead, preserving both end members.
            double small = size < 1 ? mountainRelief(x, z, 1100, sharp, 0) : 0;
            double large = size > 0 ? mountainRelief(x, z, 1900, sharp, 0) : 0;
            double relief = lerp(size, small, large);
            mountainHeight = range * (0.12 + 0.88 * relief);
            // Wide ranges with soft relief become table mountains: steep sides, a broad top.
            double flatTop = smooth(0.62, 0.9, width) * (1 - 0.7 * sharp);
            if (flatTop > 0) {
                double cap = maxH * (0.45 + 0.1 * relief);
                double capped = cap + 8 * Math.tanh((mountainHeight - cap) / 24);
                mountainHeight = lerp(flatTop, mountainHeight, Math.min(mountainHeight, capped));
            }
        }

        // ---- giant ranges: rare, long cordilleras up to the top of the world
        double giant = giantMask(x, z, l, px, pz);
        if (giant > 0) {
            double relief = mountainRelief(x + 5000, z - 3000, 4200, 0.45, 1);
            double range = (span - 40) * Math.pow(giant, 0.6);
            double giantHeight = range * (0.1 + 0.9 * relief);
            if (giantHeight > mountainHeight) mountainHeight = giantHeight;
            envelope = Math.max(envelope, range * 0.5);
            mountain = Math.max(mountain, giant);
        }
        return new double[]{mountain, mountainHeight, envelope};
    }

    /**
     * Mountain relief in [0, 1] at a period (spacing of the main ridges): sharp = ridged multifractal (knife-edge crests,
     * V-shaped valleys), soft = eroded fbm (rounded summits, broad valleys). Domain-warped so ridges curve and branch.
     * {@code extra} raises the contrast for giant ranges.
     */
    private double mountainRelief(double x, double z, double period, double sharp, int extra) {
        double wx = x + 0.3 * period * warpX.sample(x + 300, z, period * 0.9);
        double wz = z + 0.3 * period * warpZ.sample(x, z - 300, period * 0.9);
        double soft = 0.5 + 0.5 * mountainDetail.eroded(wx, wz, period * 1.3);
        double ridged = sharp == 0 ? 0 : Math.min(1, mountainDetail.ridgedSoft(wx, wz, period, 0.02) * 1.35);
        double r = lerp(sharp, soft, 0.75 * ridged + 0.25 * soft);
        return Math.pow(Math.max(0, r), 1.25 + 0.35 * extra);
    }

    private static final ThreadLocal<StringBuilder> DEBUG_RIVERS = new ThreadLocal<>();

    /** Diagnostics: base height, valley floor, mountain mask, giant mask and the column height without lakes. */
    public String debugColumn(int x, int z) {
        Base b = base(x, z);
        DEBUG_RIVERS.set(new StringBuilder());
        Column noLakes = compute(x, z, false);
        String riverLog = DEBUG_RIVERS.get().toString();
        DEBUG_RIVERS.remove();
        double dither = zoneDither(x, z);
        double region = regionalElevation(b, x, z);
        Role role = landRole(b.height, b, dither, region);
        Pick pick = role == null ? null : climatePick(role, x, z, b, b.height, null, moisture(x, z, b.land));
        String shape = pick == null ? "-" : BiomeCatalog.get(pick.biome).path() + "/" + BiomeCatalog.get(pick.terrainBiome).shape() + " w=" + String.format(java.util.Locale.ROOT, "%.2f", pick.weight)
                + " shaped=" + String.format(java.util.Locale.ROOT, "%.1f", shapeTerrain(x, z, b.height, BiomeCatalog.get(pick.terrainBiome).shape(), pick.weight * roleFade(b.height, b, dither, region), new Column()));
        return String.format(java.util.Locale.ROOT, "base %.1f valley %.1f regional %.1f mountain %.2f giant %.2f role %s pick %s noLakes %.1f final %.1f",
                b.height, b.valley, b.regional, b.mountain, giantMask(x, z), role, shape, noLakes.height, column(x, z).height) + riverLog
                + lakeLog(x, z, noLakes.height) + String.format(java.util.Locale.ROOT, "%n    valley distances %s, river presence %.2f",
                java.util.Arrays.toString(java.util.Arrays.stream(valleyDistances(x, z)).mapToLong(Math::round).toArray()), riverPresence(b.regional));
    }

    private String lakeLog(double x, double z, double h) {
        LakeHit hit = lake(x, z, h);
        if (hit == null) return String.format(java.util.Locale.ROOT, "%n    no lake (at h %.1f)", h);
        return String.format(java.util.Locale.ROOT, "%n    lake level %d radius %.0f q %.3f inside %b shore %b -> height %.1f (from h %.1f)",
                hit.level, hit.radius, hit.q, hit.inside, hit.shore, hit.height, h);
    }

    private double valley(double x, double z) {
        return base(x, z).valley;
    }

    /** Strength of a giant range at a column (0 outside); px, pz are the warped coordinates of {@link #base}. */
    private double giantMask(double x, double z, double l, double px, double pz) {
        if (l <= 0.12) return 0;
        // Stretched along a direction that turns slowly: long cordilleras, not rings.
        double turn = 0.9 * warpX.sample(x - 9000, z + 4000, 90000);
        double ga = Math.cos(turn) * px + Math.sin(turn) * pz;
        double gb = -Math.sin(turn) * px + Math.cos(turn) * pz;
        // Giant ranges thin out less than the others: the few high mountains of a world (and its snow) stay.
        double shift = 0.06 * (1 - terrain.mountains());
        return smooth(0.6 + shift, 0.8 + shift, giantBelt.ridged(ga * 0.35, gb, 42000)) * smooth(0.12, 0.5, l);
    }

    /** Strength of a giant range at a column, for tools (0 outside, 1 in the core). */
    public double giantMask(double x, double z) {
        double l = land(x, z);
        if (l < 0) return 0;
        double pw = 1100;
        double px = x + pw * warpX.sample(x + 7100, z - 2300, 4200);
        double pz = z + pw * warpZ.sample(x - 5300, z + 6100, 4200);
        return giantMask(x, z, l, px, pz);
    }

    /** Deterministic single-island profile. Returns NaN outside the island's influence. */
    private double island(double x, double z, double cx, double cz, double radius, long h, double peakScale) {
        double dx = x - cx;
        double dz = z - cz;
        double reach = radius * 2.2 + 64;
        if (Math.abs(dx) > reach || Math.abs(dz) > reach) return Double.NaN;
        double angle = Hash.unit(h, 7) * Math.PI;
        double aspect = 1 + 0.6 * Hash.unit(h, 8);
        double rx = (dx * Math.cos(angle) + dz * Math.sin(angle)) / aspect;
        double rz = -dx * Math.sin(angle) + dz * Math.cos(angle);
        double dist = Math.sqrt(rx * rx + rz * rz);
        double theta = Math.atan2(rz, rx);
        double wobble = 0.24 * shapeNoise.first(Math.cos(theta) * 1.3 + Hash.unit(h, 9) * 50, Math.sin(theta) * 1.3, 1)
                + 0.1 * shapeNoise.sample(x + Hash.unit(h, 10) * 1e4, z, Math.max(40, radius * 0.7));
        double q = dist / (radius * (1 + wobble));
        if (q > 2.2) return Double.NaN;
        double peak = Math.max(3, Math.min(radius * 0.13, 170)) * peakScale;
        if (q < 1) {
            double profile = Math.pow(1 - q, 0.8);
            double relief = 0.65 + 0.35 * hills.sample(x, z, Math.max(60, radius * 0.5));
            double mountain = radius > 400 ? Math.pow(peaks.ridged(x, z, 1400), 2) * smooth(0.2, 0.7, 1 - q) * peak * 0.8 : 0;
            return sea + 1 + peak * profile * relief + mountain;
        }
        return sea - 1 - (q - 1) * radius * 0.45;
    }

    private static final int SHORE = -2;

    // Estimate signed distance in blocks from the continental contour. The scale of land()
    // varies greatly between broad bays and steep promontories. Use the same profile on both sides.
    private double shoreline(int x, int z, Base b, Column col, double temperature, double humidity) {
        double l = b.land;
        if (!settings.oceans().enabled() || Math.abs(l) >= 0.12) return b.height;
        double dx = land(x + 24, z) - land(x - 24, z);
        double dz = land(x, z + 24) - land(x, z - 24);
        double distance = l / Math.max(0.00016, Math.sqrt(dx * dx + dz * dz) / 48);
        if (Math.abs(distance) >= 112) return b.height;

        double province = coastType(x, z);
        double local = rough.sample(x + 310, z - 170, 390);
        double rock = smooth(0.18, 0.62, province + 0.42 * local + 0.16 * smooth(0.2, -0.5, temperature));
        double tidal = smooth(-0.06, -0.48, province + 0.24 * local);
        double sand = smooth(-0.35, 0.48, temperature - 0.45 * humidity + local);
        double ripple = detail.sample(x, z, 32);
        double bay = specialNoise.sample(x + 815, z, 145);
        double d = distance + (19 * bay + 6 * ripple + 1.8 * detail.sample(x, z, 11))
                * smooth(108, 24, Math.abs(distance));
        col.shoreDistance = d;
        col.rockCoast = rock;
        double weight = smooth(112, 42, Math.abs(distance)) * smooth(0.12, 0.055, Math.abs(l));
        double slope = 0.127 + 0.048 * local - 0.053 * tidal + 0.24 * rock;
        // The highest water block is sea - 1. Leave space for that block at the contour.
        double profile = -0.88 + d * slope + 0.52 * ripple;
        if (d > 0) {
            double back = smooth(4, 27, d);
            double ridge = Math.max(0, 0.5 + detail.sample(x, z, 52));
            profile += back * (1.45 * ripple + sand * (1 - tidal) * 3.2 * ridge * ridge
                    + rock * (7 + 4 * bay));
        } else {
            // Interrupted offshore bars shelter shallow lagoons, with gaps at either end.
            double bar = smooth(16, 0, Math.abs(d + 26 + 9 * bay));
            double crest = smooth(0.04, 0.51, lowland.sample(x, z, 270) + 0.24 * ripple);
            profile += (1 - rock) * (bar * crest * (3.5 + 0.6 * ripple)
                    + smooth(2, 28, -d) * (1.65 * ripple + 1.25 * bay));
        }
        // Keep coastal mountain faces and merge gradually into the original inland relief.
        double relief = Math.max(0, b.height - sea - 6);
        profile += smooth(0, 30, distance) * smooth(6, 28, relief) * relief;
        return lerp(weight, b.height, sea + profile);
    }

    private Column compute(int x, int z, boolean withLakes) {
        var col = new Column();
        double t0 = baseTemperature(x, z);
        double h0 = baseHumidity(x, z);
        Base b = naturalBase(x, z, t0, h0);
        col.land = b.land;
        col.mountain = b.mountain;
        var moisture = moisture(x, z, b.land);
        double h = shoreline(x, z, b, col, t0, h0);
        int special = -1;

        // ---- islands, archipelagos, mushroom islands (all gated at their own centre, never per column)
        if (b.land < 0.05) {
            for (int scale = 0; scale < ISLAND_SCALES; scale++) {
                double cell = islandCell(scale);
                if (cell <= 0) continue;
                int gx = (int) Math.floor(x / cell);
                int gz = (int) Math.floor(z / cell);
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        IslandSpec spec = islandSpec(scale, gx + dx, gz + dz);
                        if (spec == null) continue;
                        double ih = island(x, z, spec.x, spec.z, spec.radius, spec.hash, spec.kind == IslandKind.MUSHROOM ? 0.5 : 1);
                        if (!Double.isNaN(ih) && ih > h) {
                            h = ih;
                            if (spec.kind == IslandKind.MUSHROOM && ih > sea - 12) special = mushroom;
                        }
                    }
                }
            }
        }

        // ---- biome region selection and biome-driven shaping
        double elevation = h - sea;
        double tEff = cooled(t0, elevation);
        // These two fields depend only on this column, even if a lake or river changes its height later.
        // At mountain <= 0.06 both mountain factors in roleFade are already saturated, regardless of dither.
        double dither = h >= sea && b.mountain > 0.06 ? zoneDither(x, z) : 0;
        double region = h >= sea ? regionalElevation(b, x, z) : 0;
        Role role = landRole(h, b, dither, region);
        Pick pick = role == null ? null : climatePick(role, x, z, b, h, col, moisture);
        double shaped = h;
        if (pick != null && h >= sea && biomes.enabled[pick.terrainBiome]) {
            Shape shape = BiomeCatalog.get(pick.terrainBiome).shape();
            // The relief is the land's own. Meadows used to lower the ground at every border.
            double w = shape == Shape.NONE || shape == Shape.MEADOW ? 0
                    : pick.weight * roleFade(h, b, dither, region) * terrain.biomeShapes();
            // Terraces (badlands, savanna plateaus) belong to tablelands: on mountain slopes they stack into layers.
            if (shape == Shape.BADLANDS || shape == Shape.WOODED_BADLANDS || shape == Shape.ERODED || shape == Shape.SAVANNA_PLATEAU) {
                w *= smooth(0.55, 0.3, b.mountain);
            }
            shaped = shapeTerrain(x, z, h, shape, w, col);
        }
        h = shaped;
        col.jag = Math.min(1, col.jag + 0.4 * b.mountain * b.mountain + 0.1 * b.hilliness);

        // ---- lakes
        LakeHit lakeHit = null;
        if (withLakes && settings.lakes().enabled() && biomes.on("lake") && b.land > 0.08) {
            lakeHit = lake(x, z, h);
            if (lakeHit != null) {
                h = lakeHit.height;
                if (lakeHit.inside && lakeHit.level > sea) col.lakeLevel = lakeHit.level;
            }
        }

        // ---- rivers
        boolean riverHere = false;
        boolean riverFlat = false;
        // Rivers see the climate the land sees: coasts a little wetter, high ground drier.
        double climateHeight = Math.max(0, h - sea);
        double hEff = adjustHumidity(h0, climateHeight, moisture);
        if (settings.rivers().enabled() && b.land > -0.06 && (lakeHit == null || lakeHit.level <= sea || !lakeHit.inside)) {
            // The river fades out only where the land itself rises into highlands; mountains and plateau shapes on it
            // are crossed by a gorge or a tunnel as before.
            double carved = rivers(x, z, h, b.land, t0, hEff, b.regional, b.mountain, b.whole, b.rock, col);
            boolean cut = carved < h;
            // Lakes keep their water too.
            if (lakeHit != null && lakeHit.inside) col.dryBed = false;
            if (cut) h = carved;
            // No overhangs or spires of the 3D relief noise over the water or its banks.
            if (cut || col.riverChannels != 0) col.jag = 0;
            // A solid block at sea - 1 is dry even when the height field is fractionally below sea.
            // Include the far side of the floodplain, beyond the strip that gets bank vegetation.
            riverFlat = (cut || col.riverBank > 0) && b.land > 0 && h >= sea - 1 && h < sea && !col.dryBed;
            riverHere = (cut || col.riverChannels != 0) && !riverFlat && h < sea - 0.5 && b.land > -0.02 && !col.dryBed;
        }

        // Shape the Atchafalaya floodplain around the existing river, after lakes and rivers have chosen their beds.
        boolean swampBiome = false;
        if (withLakes && settings.rivers().enabled() && biomes.enabled[willowSwamp] && lakeHit == null
                && !col.dryBed && col.tunnelKind == 0 && b.land > 0 && shaped < sea + 56) {
            SwampHit swamp = atchafalaya(x, z);
            if (swamp != null) {
                double bank = smooth(0, 0.04, b.land) * smooth(sea + 56, sea + 9, shaped);
                col.swamp = bank * smooth(0.2, 0.65, swamp.mask);
                swampBiome = col.swamp > 0.5;
                double target = sea - 0.2 + 3.8 * specialNoise.sample(x, z, 90) + detail.sample(x, z, 21);
                if (!riverHere && col.riverChannels == 0) {
                    h = lerp(bank * smooth(0, 0.8, swamp.mask) * smooth(sea - 4, sea + 1, h), h, target);
                }
                var channels = swamp.spec.channels;
                SwampChannel main = channels.getFirst();
                double mainDistance = main.distance(x, z) / main.width;
                double side = 0;
                double clearance = mainDistance * main.width;
                for (int i = 1; i < channels.size(); i++) {
                    SwampChannel arm = channels.get(i);
                    double distance = arm.distance(x, z);
                    clearance = Math.min(clearance, distance);
                    side = Math.max(side, smooth(1, 0.56, distance / arm.width));
                }
                double channel = Math.max(smooth(1, 0.56, mainDistance), side);
                if (channel > 0) {
                    double edge = bank * smooth(0.08, 0.38, swamp.mask);
                    double core = smooth(0.50, 0.68, col.swamp);
                    double cut = Math.max(edge, core) * channel;
                    h = lerp(cut, h, Math.min(h, sea - 4));
                    if (cut > 0 && h < sea - 1) {
                        col.jag = 0;
                        if (swampBiome) riverHere = true;
                    }
                }

                // Separate the treeless channel from bands of flooded forest. Vary the width of
                // the open reaches independently of the shallows so trees can stand out in water.
                if (swampBiome && clearance > 14) {
                    double stand = specialNoise.sample(x - 1741, z + 807, 68) + 0.32 * detail.sample(x, z, 23);
                    double margin = smooth(14, 26, clearance);
                    col.grove = margin * (0.035 + 0.82 * smooth(-0.19, 0.34, stand));
                    double shelf = margin * smooth(0.54, 0.85, col.swamp) * smooth(-0.08, 0.24, stand);
                    h = lerp(shelf, h, Math.max(h, sea - 3.8 + 1.4 * stand));
                }

                // Build low alluvial islets along the outer main channel. Leave the thread of the river and the
                // full width of the connecting arms clear, including where they approach or cross these margins.
                double shoal = smooth(0.31, 0.48, mainDistance) * smooth(0.93, 0.68, mainDistance)
                        * smooth(0.52, 0.83, col.swamp) * smooth(0.30, 0, side);
                if (shoal > 0) {
                    double patch = specialNoise.sample(x + 1508, z - 1090, 52) + 0.22 * detail.sample(x, z, 24);
                    double rise = smooth(0.22, 0.53, patch);
                    h = lerp(shoal * smooth(0.04, 0.32, rise), h, Math.max(h, sea - 6 + 9 * rise));
                    if (h >= sea - 1) {
                        riverHere = false;
                        col.riverChannels = 0;
                    }
                }
            }
        }

        // Soft ceiling: the last couple of hundred blocks under the top of the generator rise ever slower, so peaks stay
        // peaks instead of being cut flat at the limit.
        double knee = top - 220;
        if (h > knee) h = knee + 180 * Math.tanh((h - knee) / 180);
        h = Math.max(minY + 14, Math.min(top - 10, h));
        col.height = h;
        elevation = h - sea;
        tEff = cooled(t0, elevation);
        col.temperature = tEff;
        col.humidity = climateHeight == Math.max(0, elevation) ? hEff : adjustHumidity(h0, Math.max(0, elevation), moisture);
        int tl = level(tEff, T_LEVELS);
        int hl = level(col.humidity, H_LEVELS);

        // ---- final surface biome
        if (lakeHit != null && lakeHit.inside && h < lakeHit.level) {
            col.biome = tl == 0 ? landBiome(Role.LOWLAND, x, z) : lake;
        } else if (swampBiome) {
            col.biome = willowSwamp;
            col.river = riverHere;
        } else if (riverHere && !riverMouthIsSea(x, z, b)) {
            col.river = true;
            col.biome = tEff <= riverFreeze ? frozenRiver : river;
        } else if (riverHere) {
            // The mouth of a river: river and sea water mix over a frayed band instead of meeting at a line.
            col.river = true;
            col.biome = choose(Role.OCEAN, x, z, level(t0, oceanLevels)).biome;
        } else if ((col.dryRiver && h < sea + 12) || (col.dryBed && h < sea)) {
            // The drained margin extends beyond the centre of a dry channel. Below sea
            // level it would otherwise be classified as ocean, despite containing no water.
            col.biome = dryRiverbed;
        } else if (special >= 0 && h < sea + 40) {
            col.biome = special;
        } else if (h >= sea - 1 && h < sea && Math.abs(col.shoreDistance) < 18
                && !col.dryBed && lakeHit == null && col.riverChannels == 0) {
            // A beach can be flush with the water surface. Ocean rules here would create
            // a grass strip separating the sand from the sea.
            col.biome = tEff <= beachFreeze ? snowyBeach : col.rockCoast > rockLimit ? stonyShore : beach;
        } else if (h < sea && !riverFlat) {
            double fray = detail.sample(x - 2200, z + 3700, 160);
            Role water = (sea - h + 14 * fray > 55 && b.land + 0.06 * fray < -0.25) ? Role.DEEP_OCEAN : Role.OCEAN;
            int oceanLevel = level(t0 + 0.12 * detail.sample(x + 5300, z - 800, 260)
                    + 0.04 * (Hash.unit(Hash.cell(seed, Math.floorDiv((int) x, 4), Math.floorDiv((int) z, 4), 812), 0) - 0.5),
                    water == Role.OCEAN ? oceanLevels : deepOceanLevels);
            Pick p = choose(water, x, z, oceanLevel);
            col.biome = p.biome;
        } else if (isShore(x, z, h, b, lakeHit, col) && (pick == null || (pick.biome != BiomeCatalog.index("swamp")
                && pick.biome != BiomeCatalog.index("mangrove_swamp")))) {
            if (tEff <= beachFreeze) col.biome = snowyBeach;
            else if (b.mountain > 0.15 || col.rockCoast > rockLimit || coastType(x, z) > 0.37 || rough.sample(x, z, 900) > 0.45 || (lakeHit != null && lakeHit.radius < 160)) col.biome = stonyShore;
            else col.biome = beach;
            if (lakeHit != null && tl > 0 && lakeHit.radius < 160) col.biome = landBiome(Role.LOWLAND, x, z);
        } else {
            if (role == null) {
                dither = zoneDither(x, z);
                region = regionalElevation(b, x, z);
            }
            Role finalRole = landRole(Math.max(h, sea), b, dither, region);
            if (pick != null && finalRole == role) col.biome = pick.biome;
            else col.biome = climatePick(finalRole, x, z, b, h, col, moisture).biome;
        }
        if (col.biome == SHORE) col.biome = beach;
        if (!biomes.enabled[col.biome]) col.biome = substitute(col.biome, tl, hl);
        if (pick == null || col.biome != pick.biome) {
            col.woodland = 1;
            col.copse = 0;
            col.glade = 0;
        }
        // The range mask can leave an isolated summit classified as a slope right up to its top.
        // Fade tree density by elevation on both sides of that boundary, including the last conifers.
        if (b.mountain > 0.04 && h > terrain.snowLine() - 320 && h > sea + 80) {
            double limit = terrain.snowLine() - 92 + 96 * Math.clamp(t0, -0.75, 1.15);
            double exposure = h + 62 * standPatch(x, z) + 32 * rough.sample(x, z, 460);
            double forest = 1 - smooth(0.04, 0.25, b.mountain) * smooth(sea + 80, sea + 180, h)
                    * smooth(limit - 123, limit + 12, exposure);
            col.woodland *= forest;
            col.copse *= forest;
        }

        if (biomes.enabled[lavaRivers]) lavaRiver(x, z, col);

        // ---- caves
        Pick cave = choose(Role.CAVE, x, z);
        col.caveBiome = cave.biome;
        if (biomes.enabled[deepDark]) {
            col.deepDark = smooth(0.35 - darkShift, 0.65 - darkShift, b.mountain);
        }
        return col;
    }

    /**
     * Temperature at an elevation. Legacy: cools from 150 blocks above the sea, snow from about 550 in a temperate
     * climate. New worlds: the same fall, placed so that temperate mountains turn white at {@code terrain.snowLine}.
     */
    private double cooled(double t0, double elevation) {
        double start = terrain.snowLine() - sea - 420;
        return t0 - Math.max(0, elevation - start) / 330.0;
    }

    /** Elevation (above the sea) where peaks begin: just under the snow line in new worlds. */
    private double peakElevation() {
        double span = top - sea;
        return terrain.snowLine() - sea - 70;
    }

    private double slopeElevation() {
        double span = top - sea;
        return Math.min(0.5 * span, Math.max(260, 0.42 * (terrain.snowLine() - sea)));
    }

    /**
     * New worlds: the limits of slopes and peaks wander by a few dozen blocks (and fray by a few), so a zone of the
     * mountain does not end along a contour line.
     */
    private double zoneDither(double x, double z) {
        return 28 * rough.sample(x + 3100, z - 1700, 700) + 5 * detail.sample(x - 900, z + 400, 36);
    }

    /** The height of the land that decides lowland or highland in new worlds: the valley floor, not the hills on it. */
    private double regionalElevation(Base b, double x, double z) {
        return b.valley - sea + 18 * rough.sample(x - 5100, z + 2300, 900);
    }

    private static final double HIGHLAND_ELEVATION = 120;

    /** New worlds: at a river mouth, whether this column of the river already takes the sea's biome (frayed by noise). */
    private boolean riverMouthIsSea(double x, double z, Base b) {
        if (b.land > 0.07) return false;
        double towardsSea = (0.07 - Math.max(0, b.land)) / 0.07;
        return towardsSea + 0.45 * detail.sample(x + 1100, z + 900, 48) > 0.85;
    }

    private boolean isShore(double x, double z, double h, Base b, LakeHit lakeHit, Column col) {
        if (lakeHit != null && lakeHit.shore && h < lakeHit.level + 2.5 && lakeHit.radius >= 100) return true;
        if (b.land >= 0.16 || h >= sea + 12) return false;
        if (Double.isFinite(col.shoreDistance) && lakeHit == null) {
            double forest = smooth(0.2, -0.35, col.temperature) * smooth(-0.5, 0.2, col.humidity);
            double width = 29 - 17 * forest - 14 * col.rockCoast + 14 * rough.sample(x, z, 220)
                    + 6 * detail.sample(x, z, 44);
            if (biomes.tuned) {
                int type = col.temperature <= beachFreeze ? snowyBeach : col.rockCoast > rockLimit ? stonyShore : beach;
                width *= 1 + 0.6 * biomes.influence(type);
            }
            return col.shoreDistance < Math.max(3, width) && h < sea + 6 + 6 * col.rockCoast;
        }
        double coast = coastType(x, z);
        double width = 2 + 5 * smooth(0.18, -0.36, coast) + 1.6 * detail.sample(x, z, 190);
        return h < sea + width || (coast > 0.37 && h < sea + 11);
    }

    /** Replacement for a disabled fixed-purpose biome (river, beach, ...). */
    private int substitute(int biome, int tl, int hl) {
        String path = BiomeCatalog.get(biome).path();
        String fallback = switch (path) {
            case "frozen_river" -> "river";
            case "snowy_beach", "stony_shore" -> "beach";
            case "mushroom_fields" -> "ocean";
            default -> "plains";
        };
        int index = BiomeCatalog.index(fallback);
        if (biomes.enabled[index]) return index;
        return biomes.pick(Role.LOWLAND, tl, hl, 0.5);
    }

    /**
     * The kind of land a column belongs to. Slopes and peaks by its own height (the zones of a mountain); in new worlds
     * lowland or highland by the height of the valley floor around it, so a region keeps its biome over its hills
     * (deciding by each hill made thin rings of the highland biome on every rise: badlands around every desert).
     */
    private Role landRole(double h, Base b, double dither, double region) {
        if (h < sea) return null;
        double e = h - sea + dither;
        // New worlds: a zone also needs the range around to stand high (single ridges of lower ranges made thin
        // stripes of the slope biome along every crest).
        double range = b.ranges - sea + 80;
        // Absolute heights in tall worlds: peaks start where the trees end, not at a share of the world.
        if (e > peakElevation() && range > peakElevation() && b.mountain > 0.3) return Role.PEAK;
        if (e > slopeElevation() && range > slopeElevation() && b.mountain > 0.12) return Role.SLOPE;
        return region > HIGHLAND_ELEVATION ? Role.HIGHLAND : Role.LOWLAND;
    }

    /**
     * 1 away from the heights and mountain shares where {@link #landRole} changes, 0 on them. Biome shapes fade out
     * there, so the shapes of two roles (raised badlands terraces and a meadow) never meet in a step.
     */
    private double roleFade(double h, Base b, double dither, double region) {
        double e = h - sea + dither;
        double range = b.ranges - sea + 80;
        double peak = Math.min(Math.min((e - peakElevation()) / 30, (range - peakElevation()) / 30), (b.mountain - 0.3) / 0.06);
        double slope = Math.min(Math.min((e - slopeElevation()) / 30, (range - slopeElevation()) / 30), (b.mountain - 0.12) / 0.06);
        double highland = (region - HIGHLAND_ELEVATION) / 30;
        return smooth(0, 1, Math.abs(peak)) * smooth(0, 1, Math.abs(slope)) * smooth(0, 1, Math.abs(highland));
    }

    // ------------------------------------------------------------------------------------------------------
    // Biomes of new worlds: straight from a smooth, warped climate

    /**
     * A belt of humidity within a temperature zone: up to {@code upper} (normalized humidity) the biome {@code base},
     * its variant {@code variant} where the variety noise is above {@code variantAbove} (below it when negative), on
     * highland {@code highland} (null: the same), and how many trees grow there compared with the biome's own
     * ({@code trees}: 0.3 makes woodland of a forest).
     */
    private record Belt(double upper, String base, String variant, double variantAbove, String highland, double trees) {}

    private static Belt belt(double upper, String base, double trees) {
        return new Belt(upper, base, null, 9, null, trees);
    }

    private static Belt belt(double upper, String base, String variant, double above, String highland, double trees) {
        return new Belt(upper, base, variant, above, highland, trees);
    }

    /** Temperature zones (upper bounds of normalized temperature) and their humidity belts, from dry to wet. */
    private static final double[] ZONES = {-1.175, -0.385, 0.44, 0.915, Double.MAX_VALUE};
    private static final Belt[][] BELTS = {
            // frozen: snowy plains, a thin snowy taiga, snowy taiga
            {belt(-0.3, "snowy_plains", "ice_spikes", 0.62, null, 1), belt(0.25, "snowy_taiga", 0.3),
                    belt(Double.MAX_VALUE, "snowy_taiga", 1)},
            // cold: steppe, a thin taiga, taiga, old spruce taiga
            {belt(-0.85, "plains", null, 9, "windswept_hills", 1), belt(-0.3, "taiga", null, 9, "windswept_forest", 0.3),
                    belt(0.6, "taiga", "old_growth_pine_taiga", 0.5, null, 1), belt(Double.MAX_VALUE, "old_growth_spruce_taiga", 1)},
            // temperate: plains, woodland, forest, broadleaf forest
            {belt(-0.75, "plains", "sunflower_plains", 0.55, "meadow", 1), belt(-0.25, "forest", "birch_forest", -0.45, "meadow", 0.3),
                    belt(0.45, "forest", "flower_forest", 0.55, null, 1), belt(Double.MAX_VALUE, "dark_forest", "birch_forest", -0.4, null, 1)},
            // warm: desert edge, savanna, sparse jungle, jungle
            {belt(-0.85, "desert", null, 9, null, 1), belt(0.15, "savanna", "windswept_savanna", 0.6, "savanna_plateau", 1),
                    belt(0.6, "sparse_jungle", 1), belt(Double.MAX_VALUE, "jungle", "bamboo_jungle", 0.6, null, 1)},
            // hot: desert, dry savanna, sparse jungle, jungle
            {belt(0.0, "desert", "badlands", 0.5, null, 1), belt(0.35, "savanna", 0.35),
                    belt(0.75, "sparse_jungle", 1), belt(Double.MAX_VALUE, "jungle", "bamboo_jungle", 0.55, null, 1)}};

    /** Width (in normalized climate) over which neighbouring belts and zones blend their trees and shapes. */
    private static final double BLEND_H = 0.14;
    private static final double BLEND_T = 0.12;

    private record ClimatePoint(double t, double hu, double variety, double lowlandTemperature) {}

    /** Shared between individual columns and the surrounding stands. No biome decisions here. */
    private ClimatePoint landClimate(double x, double z, Base b, double h, Moisture moisture) {
        double wx = x + 1800 * biomeWarp.sample(x + 9100, z - 4300, 9000) + 260 * biomeWarp.sample(x - 2700, z + 6100, 1500);
        double wz = z + 1800 * biomeWarp.sample(z - 7300, x + 3900, 9000) + 260 * biomeWarp.sample(z + 5500, x - 1200, 1500);
        // Border fray: displace the climate sample by a few hundred blocks at two scales. Deep inside a region the
        // displacement changes nothing; at a border it pushes the boundary into fingers (period ~2800) with a fine
        // ragged edge (period ~360), so the biomes mix along the band instead of meeting at a line.
        double edge = settings.climate().biomeEdge();
        if (edge > 0) {
            wx += edge * (700 * biomeEdge.sample(x + 4100, z - 2600, 2800) + 180 * biomeFray.sample(x - 1800, z + 5200, 360));
            wz += edge * (700 * biomeEdge.sample(z + 6300, x - 4900, 2800) + 180 * biomeFray.sample(z + 2700, x - 3600, 360));
        }
        // Blend continuously into the range climate, even when the land role changes.
        double alpine = smooth(slopeElevation() - 190, peakElevation(), h - sea)
                * smooth(0.04, 0.35, b.mountain);
        double coolAt = lerp(alpine, Math.min(h, b.ranges + 60), b.ranges + 120);
        double lowlandTemperature = baseTemperature(wx, wz);
        double t = cooled(lowlandTemperature, coolAt - sea);
        double hu = adjustHumidity(baseHumidity(wx, wz), Math.max(0, coolAt - sea), moisture);
        return new ClimatePoint(t, hu, variety.sample(wx, wz, 9000), lowlandTemperature);
    }

    private static int zone(double t) {
        int zone = 0;
        while (t > ZONES[zone]) zone++;
        return zone;
    }

    private static int beltIndex(Belt[] belts, double hu) {
        int k = 0;
        while (hu > belts[k].upper) k++;
        return k;
    }

    private double[] tuneOcean(String... types) {
        if (!biomes.tuned) return T_LEVELS;
        double[] limits = T_LEVELS.clone();
        for (int i = 0; i < limits.length; i++) {
            limits[i] += 0.19 * biomes.boundary(BiomeCatalog.index(types[i]), BiomeCatalog.index(types[i + 1]));
        }
        return limits;
    }

    private static int beltBiome(Belt belt, boolean high) {
        return BiomeCatalog.index(high && belt.highland != null ? belt.highland : belt.base);
    }

    /** Move shared boundaries, preserving continuous patches and the order of the climate belts. */
    private Belt[][] tuneBelts(boolean high) {
        if (!biomes.tuned) return BELTS;
        Belt[][] result = new Belt[BELTS.length][];
        for (int i = 0; i < BELTS.length; i++) {
            Belt[] row = BELTS[i];
            result[i] = new Belt[row.length];
            for (int j = 0; j < row.length; j++) {
                Belt b = row[j];
                int base = beltBiome(b, high);
                double upper = b.upper, threshold = b.variantAbove;
                if (j + 1 < row.length) upper += 0.12 * biomes.boundary(base, beltBiome(row[j + 1], high));
                if (b.variant != null) {
                    double shift = 0.34 * biomes.boundary(base, BiomeCatalog.index(b.variant));
                    threshold = Math.copySign(Math.max(0.02, Math.abs(threshold) + shift), threshold);
                }
                result[i][j] = new Belt(upper, b.base, b.variant, threshold, b.highland, b.trees);
            }
        }
        return result;
    }

    String baseBelt(double t, double hu, double region) {
        Belt[] belts = (region > HIGHLAND_ELEVATION ? highlands : lowlands)[zone(t)];
        var belt = belts[beltIndex(belts, hu)];
        return region > HIGHLAND_ELEVATION && belt.highland != null ? belt.highland : belt.base;
    }

    /** A cold biome picked for a whole mountain range may reach far down a warm shoulder.
     *  Mix in the local air at the actual slope height before committing to deep snow. */
    private int slopeCover(int biome, ClimatePoint climate, double x, double z, double h) {
        String path = BiomeCatalog.get(biome).path();
        if (!path.equals("grove") && !path.equals("snowy_slopes")) return biome;
        double air = lerp(0.64, climate.t, cooled(climate.lowlandTemperature, h - sea))
                + 0.125 * rough.sample(x + 1270, z - 440, 590) + 0.022 * detail.sample(x, z, 140);
        // Keep a continuous snowfield below the summit even on a narrow warm ridge.
        double upper = smooth(terrain.snowLine() - 300, terrain.snowLine() - 100, h);
        double frost = -0.66 + 0.24 * upper - 0.16 * smooth(-0.2, -0.8, climate.hu);
        if (air <= frost) return biome;
        String apron = climate.hu < -0.3 ? "meadow" : "taiga";
        return biomes.on(apron) ? BiomeCatalog.index(apron) : biome;
    }

    /** Climate selects belts, variants and terrain shapes. Smooth the cover independently of the shape. */
    private Pick climatePick(Role role, double x, double z, Base b, double h, Column col, Moisture moisture) {
        ClimatePoint climate = landClimate(x, z, b, h, moisture);
        double t = climate.t, hu = climate.hu, v = climate.variety, lowlandTemperature = climate.lowlandTemperature;
        // Slopes of warm and hot climates keep the biome of their belt; mountain biomes of their own (meadows,
        // groves, snowy slopes) belong to the cooler climates.
        if (role == Role.SLOPE && t > ZONES[2]) role = Role.HIGHLAND;
        // Wet mountain foothills: a mixed forest, then conifers before a freezing grove.
        boolean warmFoothill = role != Role.PEAK && b.mountain > 0.06 && hu > -0.15
                && h > sea + slopeElevation() - 95 && lowlandTemperature > 0.42;
        if (warmFoothill && t > -0.58 && t <= 0.44) {
            String transition = t < -0.15 ? "taiga" : "forest";
            if (biomes.on(transition)) {
                if (col != null) col.edge = 0.75;
                return new Pick(BiomeCatalog.index(transition), 0);
            }
        }
        if (role == Role.SLOPE || role == Role.PEAK) {
            int biome = biomes.pick(role, level(t, T_LEVELS), level(hu, H_LEVELS), Math.max(0, Math.min(0.999, 0.5 + 0.5 * v)));
            if (role == Role.SLOPE) biome = slopeCover(biome, climate, x, z, h);
            if (col != null) col.edge = 1;
            return new Pick(biome, 1);
        }
        int zone = zone(t);
        Belt[] belts = (role == Role.HIGHLAND ? highlands : lowlands)[zone];
        int k = beltIndex(belts, hu);
        Belt here = belts[k];
        boolean highland = role == Role.HIGHLAND;
        String name = here.base;
        if (here.variant != null && (here.variantAbove >= 0 ? v > here.variantAbove : v < here.variantAbove)) name = here.variant;
        if (highland && here.highland != null && !name.equals(here.variant)) name = here.highland;
        // Regional variants share the parent climate. Fade any additional relief at their margins.
        double variantBlend = 1;
        if (name.equals("birch_forest") || name.equals("windswept_hills") || name.equals("badlands")) {
            String alt = switch (name) {
                case "birch_forest" -> "old_growth_birch_forest";
                case "windswept_hills" -> "windswept_gravelly_hills";
                default -> hu < -0.52 ? "eroded_badlands" : "wooded_badlands";
            };
            double patch = specialNoise.sample(x + 7300, z - 1800, 2900 * biomes.sizeOf(alt));
            double threshold = 0.18 - 0.22 * Math.log(Math.max(0.01, biomes.weightRatio(alt)));
            if (biomes.on(alt)) {
                variantBlend = smooth(0, 0.15, Math.abs(patch - threshold));
                if (name.equals("badlands")) variantBlend *= smooth(0, 0.09, Math.abs(hu + 0.52));
                if (patch > threshold) name = alt;
            }
        }
        // Swamps in the wettest lowland right by the water, mangroves on hot wet coasts.
        double e = h - sea;
        String upland = name;
        // Keep the original basin and any water it contains. The forest can descend onto the dry lip.
        if (!highland && k == belts.length - 1 && e <= 16 && b.land > 0) {
            if (zone == 2 && v > 0.18 - 0.30 * biomes.bias("swamp") && b.land < 0.48 && biomes.on("swamp")) name = "swamp";
            if (zone >= 3 && v < -0.23 + 0.30 * biomes.bias("mangrove_swamp") && b.land < 0.22 && biomes.on("mangrove_swamp")) name = "mangrove_swamp";
        }
        int terrainBiome = BiomeCatalog.index(name);
        if (!name.equals(upland) && !landCover.floodplain(this, x, z, e)) name = upland;
        int biome = BiomeCatalog.index(name);
        // Natural style: the shape of a variant (badlands in the desert) fades in across the edge of its patch instead of
        // starting with a step.
        double variantFade = here.variant != null ? smooth(0, 0.08, Math.abs(v - here.variantAbove)) : 1;
        // How far inside its belt and zone the column is (0 on a border), and the trees blended with the neighbour.
        double lower = k == 0 ? Double.MAX_VALUE : hu - belts[k - 1].upper;
        double upper = here.upper == Double.MAX_VALUE ? Double.MAX_VALUE : here.upper - hu;
        double trees = here.trees;
        if (lower < BLEND_H) trees = lerp(0.5 + 0.5 * lower / BLEND_H, belts[k - 1].trees, trees);
        else if (upper < BLEND_H) trees = lerp(0.5 + 0.5 * upper / BLEND_H, belts[k + 1].trees, trees);
        double tLower = zone == 0 ? Double.MAX_VALUE : t - ZONES[zone - 1];
        double tUpper = ZONES[zone] == Double.MAX_VALUE ? Double.MAX_VALUE : ZONES[zone] - t;
        double inside = Math.min(Math.min(lower / BLEND_H, upper / BLEND_H), Math.min(tLower / BLEND_T, tUpper / BLEND_T));
        if (col != null) {
            double clearing = smooth(0.25, 0.62, hills.sample(x + 1170, z, 630)
                    + 0.22 * detail.sample(x, z, 120));
            double fringe = smooth(0, 1, inside);
            col.edge = Math.max(0.05, Math.min(1, trees * (0.55 + 0.45 * fringe) * (1 - 0.76 * clearing)));
            col.fringe = 1 - fringe;
        }
        biome = landCover.place(this, col, x, z, t, hu, b.mountain, (b.regional - b.valley) * (1 - b.whole), name, biome);
        // Adjacent stands use a wider climate sample. Match the same foothill forest on the warm side.
        if (warmFoothill && t > 0.44 && biome == BiomeCatalog.index("dark_forest") && biomes.on("forest")) {
            biome = BiomeCatalog.index("forest");
        }
        return new Pick(biome, smooth(0, 1, inside) * variantFade * variantBlend, terrainBiome);
    }

    private int landBiome(Role role, double x, double z) {
        Base base = base(x, z);
        return climatePick(role, x, z, base, Math.max(sea, base.height), null, moisture(x, z, base.land)).biome;
    }

    // ------------------------------------------------------------------------------------------------------
    // Islands

    private enum IslandKind { PLAIN, MUSHROOM }

    private record IslandSpec(IslandKind kind, double x, double z, double radius, long hash) {}

    private static final int ISLAND_SCALES = 5;

    /** Grid size of each island scale: 0 isolated, 1-3 archipelago large/medium/small, 4 mushroom. */
    private double islandCell(int scale) {
        var ar = settings.archipelagos();
        double lo = ar.minIslandRadius();
        double hi = ar.maxIslandRadius();
        double split1 = Math.max(lo, Math.min(hi, 64));
        double split2 = Math.max(lo, Math.min(hi, 512));
        return switch (scale) {
            case 0 -> settings.oceans().generateIslands() ? 3600 : 0;
            case 1 -> ar.enabled() && hi > split2 ? Math.max(5200, hi * 3.2) : 0;
            case 2 -> ar.enabled() && split2 > split1 ? Math.max(1300, split2 * 3) : 0;
            case 3 -> ar.enabled() && (split1 > lo || lo == hi) ? Math.max(260, split1 * 4.5) : 0;
            case 4 -> biomes.weightRatio("mushroom_fields") > 0 ? 15000 * Math.max(1, biomes.sizeOf("mushroom_fields")) : 0;
            default -> 0;
        };
    }

    private IslandSpec islandSpec(int scale, int gx, int gz) {
        var hit = islandCache.get(gx, gz, scale);
        if (hit != null) return hit.value();
        IslandSpec spec = buildIsland(scale, gx, gz);
        islandCache.put(gx, gz, scale, spec);
        return spec;
    }

    private IslandSpec buildIsland(int scale, int gx, int gz) {
        double cell = islandCell(scale);
        long h = Hash.cell(seed, gx, gz, 21 + scale);
        var ar = settings.archipelagos();
        double lo = ar.minIslandRadius();
        double hi = ar.maxIslandRadius();
        double split1 = Math.max(lo, Math.min(hi, 64));
        double split2 = Math.max(lo, Math.min(hi, 512));
        double minR;
        double maxR;
        IslandKind kind = IslandKind.PLAIN;
        switch (scale) {
            case 0 -> { minR = 40; maxR = 600; }
            case 1 -> { minR = split2; maxR = hi; }
            case 2 -> { minR = split1; maxR = split2; }
            case 3 -> { minR = lo; maxR = Math.max(lo, split1); }
            case 4 -> {
                kind = IslandKind.MUSHROOM;
                minR = 260 * biomes.sizeOf("mushroom_fields");
                maxR = 820 * biomes.sizeOf("mushroom_fields");
            }
            default -> throw new IllegalArgumentException("Invalid island scale " + scale);
        }
        double radius = minR * Math.pow(maxR / minR, Math.pow(Hash.unit(h, 3), 1.4));
        double margin = Math.min(0.45, radius * 1.2 / cell);
        double cx = (gx + 0.5 + (Hash.unit(h, 1) - 0.5) * (1 - 2 * margin)) * cell;
        double cz = (gz + 0.5 + (Hash.unit(h, 2) - 0.5) * (1 - 2 * margin)) * cell;
        double u = -land(cx, cz);
        double roll = Hash.unit(h, 0);
        double probability = switch (scale) {
            case 0 -> 0.16 * smooth(0.25, 0.5, u);
            case 1, 2, 3 -> {
                double mask = smooth(0.25, 0.6, archipelagoMask.sample(cx, cz, 26000)) * smooth(0.12, 0.35, u);
                // Islands cluster inside an archipelago instead of being spread evenly.
                double cluster = smooth(-0.35, 0.45, shapeNoise.sample(cx * 1.7, cz * 1.7, scale == 3 ? 2600 : 9000));
                yield mask * cluster * (scale == 1 ? 0.55 : scale == 2 ? 0.8 : 0.95);
            }
            case 4 -> u > 0.45 ? 0.14 * biomes.weightRatio("mushroom_fields") : 0;
            default -> throw new IllegalArgumentException("Invalid island scale " + scale);
        };
        if (roll >= probability) return null;
        return new IslandSpec(kind, cx, cz, radius, h);
    }

    // ------------------------------------------------------------------------------------------------------
    // Biome-specific terrain

    private double shapeTerrain(double x, double z, double h, Shape shape, double w, Column col) {
        if (w <= 0) return h;
        double e = h - sea;
        switch (shape) {
            case SWAMP, MANGROVE, WILLOW -> {
                double base = switch (shape) {
                    case SWAMP -> 0.4;
                    case MANGROVE -> -0.1;
                    default -> -0.3;
                };
                double target = sea + base + 1.9 * specialNoise.sample(x, z, 70);
                if (shape == Shape.WILLOW && Math.abs(specialNoise.first(x + 500, z, 160)) < 0.07) target -= 2.5;
                return lerp(w * (1 - smooth(10, 18, e)), h, target);
            }
            case DUNES -> {
                // Warp coordinates locally. Rotating absolute coordinates by a varying angle creates
                // arbitrarily tight stripes far from the origin.
                double along = 0.825 * x + 0.565 * z;
                double across = -0.565 * x + 0.825 * z + 390 * warpZ.sample(x, z, 4700);
                double sandSea = smooth(-0.24, 0.38, specialNoise.sample(x, z, 5100));
                double crest = 1 - Math.abs(specialNoise.first(along / 3.2, across, 220));
                double ripple = 1 - Math.abs(detail.first(along / 2.4, across, 75));
                double dune = (6 + 29 * sandSea) * crest * crest + 5 * ripple * ripple;
                return h + w * dune * smooth(1, 9, e);
            }
            case BADLANDS, WOODED_BADLANDS, ERODED, SAVANNA_PLATEAU -> {
                double lift = switch (shape) {
                    case BADLANDS -> 34;
                    case WOODED_BADLANDS -> 70;
                    case ERODED -> 24;
                    default -> 52;
                };
                double step = shape == Shape.SAVANNA_PLATEAU ? 26 : shape == Shape.ERODED ? 9 : 15;
                double raised = h + lift * smooth(2, 14, e) * (0.75 + 0.25 * specialNoise.sample(x, z, 900));
                if (shape == Shape.ERODED) {
                    raised += 22 * (Math.pow(specialNoise.ridged(x, z, 260), 3) - 0.3);
                }
                double v = raised - sea;
                double terraced = Math.floor(v / step) * step + smooth(0.7, 1.0, (v / step) - Math.floor(v / step)) * step;
                return lerp(w, h, sea + lerp(0.8, v, terraced));
            }
            case WINDSWEPT -> {
                return h + w * 34 * (specialNoise.ridged(x, z, 420) - 0.35) * smooth(2, 20, e);
            }
            case JAGGED -> {
                col.jag = Math.min(1, col.jag + 0.5 * w);
                return h;
            }
            case MEADOW -> {
                return lerp(0.35 * w, h, sea + e * 0.92 + 4 * hills.sample(x, z, 400));
            }
            default -> {
                return h;
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------
    // Atchafalaya: trace the widest river layer, whose centre is independent of tributary deflection.

    private record SwampPoint(double x, double z) {
        double distance(SwampPoint p) { return Math.hypot(x - p.x, z - p.z); }
    }

    private record SwampChannel(SwampPoint[] points, double width) {
        double distance(double x, double z) {
            double nearest = Double.POSITIVE_INFINITY;
            for (int i = 1; i < points.length; i++) {
                SwampPoint a = points[i - 1], b = points[i];
                double dx = b.x - a.x, dz = b.z - a.z;
                double px = x - a.x, pz = z - a.z;
                double length = dx * dx + dz * dz;
                double t = length == 0 ? 0 : Math.clamp((px * dx + pz * dz) / length, 0, 1);
                px -= t * dx;
                pz -= t * dz;
                nearest = Math.min(nearest, px * px + pz * pz);
            }
            return Math.sqrt(nearest);
        }
    }

    private record SwampSpec(SwampPoint center, double radius, long hash, java.util.List<SwampChannel> channels) {}
    private record SwampHit(SwampSpec spec, double mask) {}

    private double swampCell() { return 4800 * Math.max(1, biomes.sizeOf("willow_swamp")); }

    private SwampSpec swampSpec(int gx, int gz) {
        var hit = swampCache.get(gx, gz);
        if (hit != null) return hit.value();
        SwampSpec spec = buildSwamp(gx, gz);
        swampCache.put(gx, gz, spec);
        return spec;
    }

    private SwampSpec buildSwamp(int gx, int gz) {
        double cell = swampCell();
        long hash = Hash.cell(seed, gx, gz, 63);
        if (Hash.unit(hash, 0) >= 0.6 * biomes.weightRatio("willow_swamp")) return null;
        double radius = (350 + 450 * Hash.unit(hash, 3)) * biomes.sizeOf("willow_swamp");
        double width = riverWidths[0];
        // Leave space for a strip of land between the main river and its side channels.
        if (radius < Math.max(90, 1.45 * width)) return null;
        double search = Math.min(1.05 * radius, cell * 0.18);
        for (int attempt = 0; attempt < 24; attempt++) {
            double x = (gx + Hash.unit(hash, 20 + attempt)) * cell;
            double z = (gz + Hash.unit(hash, 45 + attempt)) * cell;
            Base b = base(x, z);
            if (b.land < 0.005 || b.land > 0.65 || b.height > sea + 115 || b.mountain > 0.22) continue;
            SwampPoint start = new SwampPoint(x, z);
            SwampPoint center = projectToSwampRiver(start, search * 0.65, search);
            if (center == null) continue;
            // Keep wetland cores spaced across their placement cells.
            double margin = 0.85 * radius;
            if (center.x < gx * cell + margin || center.x > (gx + 1) * cell - margin
                    || center.z < gz * cell + margin || center.z > (gz + 1) * cell - margin) continue;
            b = base(center.x, center.z);
            int tl = level(baseTemperature(center.x, center.z), T_LEVELS);
            int hl = level(baseHumidity(center.x, center.z), H_LEVELS);
            boolean climate = (tl >= 3 && hl >= 2) || (tl == 2 && hl >= 3);
            if (!climate || b.land < 0.04 || b.land > 0.6 || b.mountain > 0.1
                    || riverPresence(b.regional) < 0.995) continue;

            int steps = (int) Math.ceil(1.38 * radius / 16);
            double step = 1.38 * radius / steps;
            SwampPoint[] course = traceSwampRiver(center, steps, step);
            if (course == null || center.distance(course[0]) < radius * 1.15
                    || center.distance(course[steps * 2]) < radius * 1.15) continue;

            int span = Math.max(3, (int) (0.62 * radius / step));
            var main = new SwampPoint[span * 2 + 1];
            System.arraycopy(course, steps - span, main, 0, main.length);
            double mainWidth = Math.min(radius * 0.36, Math.max(width * 0.68, 11));
            SwampChannel left = swampArm(main, 1, radius, width, hash);
            SwampChannel right = swampArm(main, -1, radius, width, hash);
            if (left == null && right == null) continue;
            var channels = new java.util.ArrayList<SwampChannel>(3);
            // Include the approach and outlet, not just the stretch between the two forks.
            channels.add(new SwampChannel(course, mainWidth));
            if (left != null) channels.add(left);
            if (right != null) channels.add(right);
            return new SwampSpec(center, radius, hash, java.util.List.copyOf(channels));
        }
        return null;
    }

    private SwampPoint projectToSwampRiver(SwampPoint start, double maxStep, double maxDistance) {
        SwampPoint p = start;
        for (int i = 0; i < 7; i++) {
            double field = riverField(0, p.x, p.z);
            RiverGradient g = riverGradient(0, p.x, p.z, field);
            double distance = field / g.length;
            if (Math.abs(distance) < 0.65) return p;
            double shift = Math.clamp(distance, -maxStep, maxStep) / g.length;
            p = new SwampPoint(p.x - shift * g.x, p.z - shift * g.z);
            if (start.distance(p) > maxDistance) return null;
        }
        return null;
    }

    private SwampPoint[] traceSwampRiver(SwampPoint center, int steps, double step) {
        var course = new SwampPoint[2 * steps + 1];
        course[steps] = center;
        for (int side : new int[]{-1, 1}) {
            SwampPoint p = center;
            for (int i = 1; i <= steps; i++) {
                RiverGradient g = riverGradient(0, p.x, p.z, riverField(0, p.x, p.z));
                var next = new SwampPoint(p.x - side * step * g.z / g.length, p.z + side * step * g.x / g.length);
                p = projectToSwampRiver(next, step * 0.55, step * 0.85);
                if (p == null) return null;
                if (i % 4 == 0 || i == steps) {
                    Base b = base(p.x, p.z);
                    if (b.land < 0.025 || b.height > sea + 55 || riverPresence(b.regional) < 0.995) return null;
                }
                course[steps + side * i] = p;
            }
        }
        return course;
    }

    /** A side channel leaves and rejoins the same traced course, with its greatest offset near the middle. */
    private SwampChannel swampArm(SwampPoint[] course, int side, double radius, double width, long hash) {
        var points = new SwampPoint[course.length];
        double excursion = Math.min(radius * 0.56, width * 0.68 + radius * (side > 0 ? 0.19 : 0.25));
        double half = Math.clamp(radius * (side > 0 ? 0.046 : 0.058), 8, 39);
        int last = course.length - 1;
        for (int i = 0; i <= last; i++) {
            SwampPoint a = course[Math.max(0, i - 1)], b = course[Math.min(last, i + 1)];
            double length = a.distance(b);
            if (length < 1) return null;
            SwampPoint p = course[i];
            double t = (double) i / last;
            double envelope = Math.sin(Math.PI * t);
            double bend = 0.83 + 0.17 * specialNoise.sample(p.x + Hash.unit(hash, 12) * 4000, p.z, 170);
            double offset = side * excursion * envelope * bend / length;
            points[i] = new SwampPoint(p.x - offset * (b.z - a.z), p.z + offset * (b.x - a.x));
            if (i % 4 == 0) {
                Base terrain = base(points[i].x, points[i].z);
                if (terrain.land < 0.04 || terrain.height > sea + 34) return null;
            }
        }
        return new SwampChannel(points, half);
    }

    private SwampHit atchafalaya(double x, double z) {
        double cell = swampCell();
        int gx = (int) Math.floor(x / cell);
        int gz = (int) Math.floor(z / cell);
        SwampHit best = null;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                SwampSpec s = swampSpec(gx + dx, gz + dz);
                if (s == null) continue;
                double px = x - s.center.x, pz = z - s.center.z;
                double reach = s.radius * 1.4;
                if (Math.abs(px) > reach || Math.abs(pz) > reach) continue;
                double theta = Math.atan2(pz, px);
                double wobble = 0.25 * shapeNoise.first(Math.cos(theta) * 1.8 + Hash.unit(s.hash, 9) * 50,
                        Math.sin(theta) * 1.8, 1)
                        + 0.1 * shapeNoise.sample(x + Hash.unit(s.hash, 10) * 1e4, z, 160);
                double q = Math.hypot(px, pz) / (s.radius * (1 + wobble));
                double mask = smooth(1.0, 0.72, q);
                if (mask > 0 && (best == null || mask > best.mask)) best = new SwampHit(s, mask);
            }
        }
        return best;
    }

    // ------------------------------------------------------------------------------------------------------
    // Weighted Voronoi biome regions

    private record Site(double x, double z, int biome, double size, double roll2, int t, int h) {}

    /** A biome at a column and its weight: 0 on the border of its region (or belt), 1 well inside. */
    // Let vegetation cross the edge of a landform without moving the dunes or terraces underneath.
    private record Pick(int biome, double weight, int terrainBiome) {
        Pick(int biome, double weight) { this(biome, weight, biome); }
    }

    private double cellSize(Role role) {
        // New worlds: larger regions of one biome.
        double base = switch (role) {
            case OCEAN, DEEP_OCEAN -> 3400;
            case LOWLAND, HIGHLAND -> 2100;
            case SLOPE, PEAK -> 1400;
            case CAVE -> 640;
        };
        return base * sizeMul;
    }

    private Site site(Role role, int cx, int cz, int fixedT) {
        int layer = role.ordinal() * 6 + (fixedT + 1);
        var hit = siteCache.get(cx, cz, layer);
        if (hit != null) return hit.value();
        long h = Hash.cell(seed, cx, cz, 100 + role.ordinal());
        double cell = cellSize(role);
        double px = (cx + 0.1 + 0.8 * Hash.unit(h, 0)) * cell;
        double pz = (cz + 0.1 + 0.8 * Hash.unit(h, 1)) * cell;
        double t = baseTemperature(px, pz);
        if (role == Role.SLOPE) t -= 0.6;
        if (role == Role.PEAK) t -= 1.3;
        int tl = fixedT >= 0 ? fixedT : level(t, T_LEVELS);
        int hl = level(baseHumidity(px, pz), H_LEVELS);
        int biome = biomes.pick(role, tl, hl, Hash.unit(h, 2));
        double size = biome < 0 ? 1 : biomes.size[biome];
        Site s = new Site(px, pz, biome, size, Hash.unit(h, 4), tl, hl);
        siteCache.put(cx, cz, layer, s);
        return s;
    }

    private Pick choose(Role role, double x, double z) { return choose(role, x, z, -1); }

    /** Nearest site under a multiplicatively weighted metric: larger {@code size} claims larger regions. */
    private Pick choose(Role role, double x, double z, int fixedT) {
        double cell = cellSize(role);
        double wx = x + 0.38 * cell * biomeWarp.sample(x, z, cell * 1.3);
        double wz = z + 0.38 * cell * biomeWarp.sample(z + 777, x - 333, cell * 1.3);
        // Frayed borders: a finer warp, and on water a per-cell jitter, so a border is not a smooth line (on the sea
        // the colours of two waters then mix along it, as with vanilla's biome fuzzing).
        boolean water = role == Role.OCEAN || role == Role.DEEP_OCEAN;
        double fine = (water ? 0.07 : 0.035) * cell;
        wx += fine * biomeWarp.sample(x + 4100, z - 2900, cell * 0.08);
        wz += fine * biomeWarp.sample(z - 6100, x + 1900, cell * 0.08);
        if (water) {
            long j = Hash.cell(seed, Math.floorDiv((int) x, 4), Math.floorDiv((int) z, 4), 811);
            wx += (Hash.unit(j, 0) - 0.5) * 0.012 * cell;
            wz += (Hash.unit(j, 1) - 0.5) * 0.012 * cell;
        }
        int gx = (int) Math.floor(wx / cell);
        int gz = (int) Math.floor(wz / cell);
        double best = Double.MAX_VALUE;
        double second = Double.MAX_VALUE;
        int bestBiome = -1;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                Site s = site(role, gx + dx, gz + dz, fixedT);
                double ddx = wx - s.x;
                double ddz = wz - s.z;
                double score = Math.sqrt(ddx * ddx + ddz * ddz) / s.size;
                if (score < best) {
                    if (s.biome != bestBiome) second = best;
                    best = score;
                    bestBiome = s.biome;
                } else if (score < second && s.biome != bestBiome) {
                    second = score;
                }
            }
        }
        double margin = (second - best) / Math.max(cell * 0.05, best + 1);
        return new Pick(bestBiome, smooth(0, 0.35, margin));
    }

    // ------------------------------------------------------------------------------------------------------
    // Lakes

    private record LakeShape(double cx, double cz, double radius, int level, double depth, long hash, double aspect,
                             double angle, boolean valid) {}

    private record LakeHit(double height, int level, boolean inside, boolean shore, double radius, double q) {}

    private double lakeCell() {
        return Math.max(2400, settings.lakes().maxRadius() * biomes.sizeOf("lake") * 3.4);
    }

    private LakeShape lakeShape(int gx, int gz) {
        var hit = lakeCache.get(gx, gz);
        if (hit != null) return hit.value();
        // Cells without a lake (null) are cached too: they cost as much to rule out as a lake costs to build.
        LakeShape shape = buildLake(gx, gz);
        lakeCache.put(gx, gz, shape);
        return shape;
    }

    private LakeShape buildLake(int gx, int gz) {
        var cfg = settings.lakes();
        double cell = lakeCell();
        long h = Hash.cell(seed, gx, gz, 61);
        double ratio = biomes.weightRatio("lake");
        if (Hash.unit(h, 0) > 0.42 * Math.min(2, ratio)) return new LakeShape(0, 0, 0, 0, 0, h, 1, 0, false);
        double size = biomes.sizeOf("lake");
        double lo = cfg.minRadius() * size;
        double hi = cfg.maxRadius() * size;
        double radius = lo * Math.pow(hi / lo, Math.pow(Hash.unit(h, 3), 1.8));
        double margin = Math.min(0.45, radius * 1.7 / cell);
        double cx = (gx + 0.5 + (Hash.unit(h, 1) - 0.5) * (1 - 2 * margin)) * cell;
        double cz = (gz + 0.5 + (Hash.unit(h, 2) - 0.5) * (1 - 2 * margin)) * cell;
        Column center = compute((int) cx, (int) cz, false);
        double alpine = smooth(140, 540, center.height - sea);
        double aspect = 1 + (0.8 + 0.75 * alpine) * Hash.unit(h, 4);
        double angle = Hash.unit(h, 5) * Math.PI;
        if (center.land < 0.1 || center.height < sea + 1 || center.height > top - 70) {
            return new LakeShape(cx, cz, radius, 0, 0, h, aspect, angle, false);
        }
        double rim = center.height;
        boolean riverNear = center.river;
        // The water stands as high as the lowest point of the ground around it, found on two dense rings, so the lake
        // fills a basin instead of being held up by a raised rim.
        int samples = 36;
        for (int ringIndex = 0; ringIndex < 2; ringIndex++) {
            double scale = ringIndex == 0 ? 1.1 : 1.4;
            for (int i = 0; i < samples; i++) {
                double a = i * Math.PI * 2 / samples;
                double rx = Math.cos(a) * radius * scale * aspect;
                double rz = Math.sin(a) * radius * scale;
                double px = cx + rx * Math.cos(angle) - rz * Math.sin(angle);
                double pz = cz + rx * Math.sin(angle) + rz * Math.cos(angle);
                Column ring = compute((int) px, (int) pz, false);
                if (ring.land < 0.02) return new LakeShape(cx, cz, radius, 0, 0, h, aspect, angle, false);
                rim = Math.min(rim, ring.height);
                riverNear |= ring.river;
            }
        }
        int level = (int) Math.floor(rim - 1.5);
        if (level - sea < 4 || riverNear) level = sea;
        if (riverNear && !cfg.connectToRivers()) return new LakeShape(cx, cz, radius, 0, 0, h, aspect, angle, false);
        if (level > sea && center.height - level > radius * 1.2 + 40) {
            // A basin on a steep mountainside would need a huge cut; skip it.
            return new LakeShape(cx, cz, radius, 0, 0, h, aspect, angle, false);
        }
        double depth = cfg.depthScalesWithSize() ? 5 + radius * 0.5 : cfg.maxDepth();
        depth = Math.min(depth, Math.min(lakeUsableDepth, level - minY - 12));
        return new LakeShape(cx, cz, radius, level, Math.max(2, depth), h, aspect, angle, true);
    }

    /**
     * Lakes standing above the sea are left out entirely when any part of them would reach the transition around old
     * chunks of a converted world: the reshaped ground there would break their banks.
     */
    private boolean nearOldChunks(LakeShape s) {
        if (s.level <= sea) return false;
        LegacyIndex index = LegacyIndex.currentAny();
        if (index == null || index.isEmpty() || index.blendingDistance() <= 0) return false;
        double reach = index.blendingDistance() + s.radius * 2.6 * s.aspect + 64;
        return index.anyNear((int) Math.floor(s.cx / 16), (int) Math.floor(s.cz / 16), (int) Math.ceil(reach / 16));
    }

    private LakeHit lake(double x, double z, double h) {
        double cell = lakeCell();
        int gx = (int) Math.floor(x / cell);
        int gz = (int) Math.floor(z / cell);
        LakeHit result = null;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                LakeShape s = lakeShape(gx + dx, gz + dz);
                if (!s.valid || nearOldChunks(s)) continue;
                double ddx = x - s.cx;
                double ddz = z - s.cz;
                double reach = s.radius * 2.6 * s.aspect + 64;
                if (Math.abs(ddx) > reach || Math.abs(ddz) > reach) continue;
                double rx = (ddx * Math.cos(s.angle) + ddz * Math.sin(s.angle)) / s.aspect;
                double rz = -ddx * Math.sin(s.angle) + ddz * Math.cos(s.angle);
                double dist = Math.sqrt(rx * rx + rz * rz);
                double theta = Math.atan2(rz, rx);
                double wobble = 0.17 * shapeNoise.first(Math.cos(theta) * 1.5 + Hash.unit(s.hash, 9) * 50, Math.sin(theta) * 1.5, 1)
                        + 0.07 * shapeNoise.sample(x, z, Math.max(20, s.radius * 0.3));
                double radius = s.radius * (1 + wobble);
                double q = dist / radius;
                double band = Math.max(0.06, 10 / radius);
                // One continuous bank on either side of the waterline.
                double inset = radius - dist;
                double apron = Math.min(42, radius * 0.55);
                double bank = s.level + 0.5 - inset * 0.35;
                if (q < 1) {
                    double profile = Math.pow(1 - q * q, 0.6);
                    double floorNoise = 0.22 * detail.sample(x, z, Math.max(30, s.radius * 0.25));
                    double bed = s.level - 1 - (s.depth - 1) * profile * (1 + floorNoise);
                    if (settings.lakes().generateIslands() && s.radius > 90) {
                        double bump = smooth(0.5, 0.75, specialNoise.sample(x + s.cx, z, Math.max(40, s.radius * 0.33)));
                        bed = Math.max(bed, lerp(bump * smooth(0.15, 0.4, q) * smooth(1, 0.75, q), bed, s.level + 3));
                    }
                    // Ground far above the water is not cut away: the lake ends at the foot of a slope instead of cutting
                    // a sheer wall into a mountain that its basin reaches.
                    double cut = smooth(s.level + 40, s.level + 12, h);
                    if (cut <= 0) continue;
                    double carved = Math.min(h, bed);
                    // Shallow margin: the shore slopes into the water.
                    carved = lerp(smooth(0, apron, inset), Math.min(h, bank), carved);
                    carved = lerp(cut, h, carved);
                    return new LakeHit(carved, s.level, carved < s.level, false, s.radius, q);
                }
                // Rim and shore run on until they meet the ground (a zone of fixed width ended in a wall where the
                // ground stood higher or lower than the ramp at its edge).
                // ...and fade out before the end of the lake's reach, where it is no longer looked at.
                double qMax = (s.radius * 2.6 + 64) / radius;
                double fade = smooth(qMax, qMax * 0.7, q);
                double trim = fade * smooth(-apron * 2, 0, inset) * smooth(s.level + 40, s.level + 12, h);
                h = lerp(trim, h, Math.min(h, bank));
                if (s.level > sea) {
                    double outer = q - 1;
                    double rimHeight = s.level + 0.5 + 0.8 * smooth(0, band, outer)
                            - Math.max(0, outer - band) * radius * 0.55;
                    // The ground around the lake is never raised more than a couple of blocks (the level comes from
                    // the lowest ground around it, so a rim is rarely needed at all).
                    rimHeight = Math.min(rimHeight, h + 2.5);
                    if (rimHeight > h || outer < band * 2 || inset > -2 * apron) {
                        double raised = lerp(fade, h, Math.max(h, rimHeight));
                        result = new LakeHit(raised, s.level, false, outer < band * 2, s.radius, q);
                        h = raised;
                    }
                } else {
                    double over = q - 1 - band * 3;
                    double shoreHeight = s.level + 0.5 + (q - 1) * radius * 0.35 + Math.max(0, over) * radius * 1.2;
                    if (shoreHeight < h && fade > 0) {
                        // As inside the lake: ground far above the water is not cut away.
                        double lowered = lerp(fade * smooth(s.level + 40, s.level + 12, h), h, shoreHeight);
                        result = new LakeHit(lowered, s.level, false, over < 0, s.radius, q);
                        h = lowered;
                    }
                }
            }
        }
        return result;
    }

    // ------------------------------------------------------------------------------------------------------
    // Rivers

    private double riverField(int layer, double x, double z) {
        return riverSample(layer, x, z, true);
    }

    /** The large-scale course of a river layer: {@link #riverField} without the meanders. */
    private double riverCourse(int layer, double x, double z) {
        return riverSample(layer, x, z, false);
    }

    /**
     * The gradients sample neighbouring columns at offsets 3 and 8. Retain the exact
     * integer samples (and their common warp) on this worker. Fractional coordinates
     * of bent tributaries never use the grid.
     */
    private static final class RiverSamples {
        private final long[] keys;
        private final double[] warpedX, warpedZ, field, course;
        private final double[] bentX, bentZ, valleys;
        private final RiverProbe[] probes;

        RiverSamples(int layers) {
            valleys = new double[layers];
            bentX = new double[layers];
            bentZ = new double[layers];
            probes = new RiverProbe[layers];
            for (int i = 0; i < layers; i++) probes[i] = new RiverProbe();
            int size = 32 * 32 * layers;
            keys = new long[size];
            java.util.Arrays.fill(keys, Long.MIN_VALUE);
            warpedX = new double[size];
            warpedZ = new double[size];
            field = new double[size];
            course = new double[size];
        }
    }

    private final ThreadLocal<RiverSamples> riverSamples = new ThreadLocal<>();

    private RiverSamples samples() {
        var grid = riverSamples.get();
        if (grid == null) {
            grid = new RiverSamples(riverLayers.length);
            riverSamples.set(grid);
        }
        return grid;
    }

    private double riverSample(int layer, double x, double z, boolean meander) {
        double p = riverPeriods[layer];
        int ix = (int) x, iz = (int) z;
        if (x != ix || z != iz || ix == Integer.MIN_VALUE) {
            double rx = x + 0.2 * p * riverWarpX.sample(x, z, p * 0.7);
            double rz = z + 0.2 * p * riverWarpZ.sample(x, z, p * 0.7);
            return warpedRiver(layer, rx, rz, p, meander);
        }
        var grid = samples();
        int i = (layer << 10) | ((iz & 31) << 5) | (ix & 31);
        long key = ((long) ix << 32) | (iz & 0xFFFFFFFFL);
        if (grid.keys[i] != key) {
            grid.keys[i] = key;
            grid.warpedX[i] = x + 0.2 * p * riverWarpX.sample(x, z, p * 0.7);
            grid.warpedZ[i] = z + 0.2 * p * riverWarpZ.sample(x, z, p * 0.7);
            grid.field[i] = grid.course[i] = Double.NaN;
        }
        double[] values = meander ? grid.field : grid.course;
        double value = values[i];
        if (Double.isNaN(value)) values[i] = value = warpedRiver(layer, grid.warpedX[i], grid.warpedZ[i], p, meander);
        return value;
    }

    private double warpedRiver(int layer, double rx, double rz, double p, boolean meander) {
        if (!meander) return riverLayers[layer].sample(rx, rz, p);
        double w = riverWidths[layer];
        double wavelength = 11 * w + 100;
        double amplitude = 2.2 * (w + 10);
        double mx = rx + amplitude * riverWarpX.first(rx + 9137 * layer, rz, wavelength);
        double mz = rz + amplitude * riverWarpZ.first(rx, rz - 7411 * layer, wavelength);
        return riverLayers[layer].sample(mx, mz, p);
    }

    /** Distance in blocks to the large-scale course of a river layer (no meanders), from the field and its gradient. */
    private double courseDistance(int layer, double x, double z) {
        double n = riverCourse(layer, x, z);
        double e = 8;
        double gx = (riverCourse(layer, x + e, z) - n) / e;
        double gz = (riverCourse(layer, x, z + e) - n) / e;
        return Math.abs(n) / Math.max(Math.sqrt(gx * gx + gz * gz), 1e-7);
    }

    private static final class RiverGradient {
        double x, z, length;
    }

    /** Shared by channel distance, tributary deflection and the curvature estimate. */
    private RiverGradient riverGradient(int layer, double x, double z, double n) {
        return riverGradient(layer, x, z, n, new RiverGradient());
    }

    private RiverGradient riverGradient(int layer, double x, double z, double n, RiverGradient out) {
        double e = 3;
        double gx = (riverField(layer, x + e, z) - n) / e;
        double gz = (riverField(layer, x, z + e) - n) / e;
        out.x = gx;
        out.z = gz;
        out.length = Math.max(Math.sqrt(gx * gx + gz * gz), 1e-7);
        return out;
    }

    // Sample along the tangent of the local contour. Its signed second difference points toward
    // the inside of a turn on either side of the zero crossing. No neighbouring columns are needed.
    private double riverBend(int layer, double x, double z, double field, RiverGradient g) {
        double span = 12 + 0.55 * riverWidths[layer];
        double dx = -g.z * span / g.length, dz = g.x * span / g.length;
        double curve = riverField(layer, x + dx, z + dz) + riverField(layer, x - dx, z - dz) - 2 * field;
        return Math.tanh(-3.2 * Math.signum(field) * curve / (span * g.length));
    }

    /** Signed distance from the waterline in blocks. Keep both the height and slope continuous at zero. */
    private double openBank(int layer, double x, double z, double d, double half, double bank,
                            double h, double depth, double bend, double strength, Column col) {
        double width = riverWidths[layer];
        double broad = smooth(24, 136, width);
        double edge = sea - 1; // the top solid block first replaces a water block here
        double steep = smooth(12, 72, h - sea);
        double texture = rough.sample(x + 870, z - 1800, 94 + width * 0.45);
        // Erosion acts over runs of many blocks. Exposed outside bends cut into a bank,
        // while sheltered reaches grade out into shallows even on the same river.
        double exposure = riverWidth.first(x - 1370, z + 1780, 175 + width * 0.68);
        double erosion = smooth(0.12, 0.65, 0.86 * exposure - 0.53 * bend + 0.32 * steep)
                * smooth(0.6, 4, h - edge);
        double slope = Math.max(0.065, 0.24 - 0.19 * bend + 0.23 * steep + 0.22 * texture + 0.42 * erosion);
        // Avoid a hump near the centre even with a wide, constant-depth custom channel.
        slope = Math.min(slope, 2.5 * depth / half);
        double margin = smooth(13 + 6 * broad, 2, Math.abs(d));
        double value;
        if (d < 0) {
            double u = -d / half;
            double t = u - 0.9 * bend * u * u * (1 - u);
            value = edge - depth * smooth(0, 1, t) - slope * half * u * (1 - u) * (1 - u);
        } else {
            // A short foreshore at the water, followed by a rolling floodplain. Meet the
            // original ground at the unmodified outer edge of the valley.
            double toe = 7 + 7 * broad;
            double shelf = edge + slope * d / (1 + d / toe) + erosion * 2.4 * smooth(0, 4.5, d);
            shelf += smooth(1, 13, d) * (0.65 + 1.65 * broad) * detail.sample(x - 640, z + 570, 54 + width * 0.16);
            double lag = Math.min(bank * 0.24, (3.5 + 2.8 * bend) * (1 - steep));
            value = lerp(smooth(lag, bank, d), shelf, h);
        }
        // Abandoned bends follow a second, wandering contour in low floodplains. Let
        // the cut continue into the shallows so a side arm can open at either end.
        double flood = smooth(34, 86, width) * smooth(44, 13, h - sea)
                * smooth(0.78, 0.38, d / bank) * smooth(-12, -3, d);
        if (flood > 0) {
            double extent = 14 + Math.min(width, 256) * 0.105;
            double arc = riverWidth.first(x + 3200, z - 1450, 5 * extent);
            double oxbow = Math.abs(d - extent * (0.52 + 0.65 * arc));
            double activity = smooth(0.02, 0.42, riverWarpZ.first(x - 800, z + 2400, 9 * extent));
            double pool = flood * activity * smooth(0.46 * extent, 0.08 * extent, oxbow);
            pool *= smooth(7, 2, value - edge);
            value = lerp(pool, value, Math.min(value, edge - 1.8 + 0.5 * texture));
            margin = Math.max(margin, flood * activity * smooth(0.6 * extent, 0.2 * extent, oxbow));
        }
        if (margin * strength > col.riverBank) {
            col.riverBank = (float) (margin * strength);
            col.riverBend = (float) bend;
            col.bankErosion = (float) erosion;
        }
        return value;
    }

    /** Per-layer river diagnostics: width, field value and estimated distance to the channel centre. */
    public String describeRivers(double x, double z) {
        var sb = new StringBuilder();
        for (int k = 0; k < riverLayers.length; k++) {
            double n = riverField(k, x, z);
            sb.append(String.format(java.util.Locale.ROOT, "[w=%.0f p=%.0f n=%.4f d=%.1f] ", riverWidths[k], riverPeriods[k],
                    n, Math.abs(n) / riverGradient(k, x, z, n).length));
        }
        return sb.toString();
    }

    private double rivers(double x, double z, double h, double land, double temperature, double humidity, double valleyHere,
                          double mountainShare, double whole, double rock, Column col) {
        var r = settings.rivers();
        double e = Math.max(0, h - sea);
        double fade = riverPresence(valleyHere);
        // Even when every channel has faded, the coastal delta still reads largerReach.
        boolean deltaPossible = land > 0 && land < 0.09 && e < 7;
        if (fade == 0 && !deltaPossible && DEBUG_RIVERS.get() == null) return h;
        double estuary = 1 + 0.9 * smooth(0.08, 0.0, land);
        double carved = h;
        double largerReach = Double.MAX_VALUE;
        // Hot, dry country (deserts, dry savanna) has far fewer rivers; the widest ones mostly survive.
        double arid = smooth(0.44, 1.0, temperature) * smooth(-0.1, -0.75, humidity);
        // Where it meets a wider river, a narrower one is bent along it, the two halves in opposite directions, so they
        // flow in as two tributaries at different places instead of crossing. Each river is probed where it really
        // flows, at its own bent position: probed unbent, a river bent away by a still wider one split its tributaries
        // along a line where it no longer was, and their beds ended there in a wall.
        int layers = riverLayers.length;
        // This pass doesn't recurse into column computation. Every bent position is written before use.
        var samples = samples();
        double[] bentX = samples.bentX;
        double[] bentZ = samples.bentZ;
        RiverProbe[] probes = samples.probes;
        boolean wetChannel = false;
        for (int k = 0; k < layers; k++) {
            double rx = x;
            double rz = z;
            if (r.connectedNetworks()) {
                for (int j = 0; j < k; j++) {
                    RiverProbe pj = probes[j];
                    double reach = riverWidths[j] * 0.5 + 80 + 3 * riverWidths[k];
                    if (pj.distance >= reach) continue;
                    double shift = (riverWidths[j] * 0.6 + 30 + 2 * riverWidths[k]) * smooth(reach, reach * 0.3, pj.distance) * pj.fade * Math.signum(pj.field);
                    rx += pj.dirX * shift;
                    rz += pj.dirZ * shift;
                    if (DEBUG_RIVERS.get() != null) DEBUG_RIVERS.get().append(String.format(java.util.Locale.ROOT,
                            "%n    layer %d bent by layer %d: n %.3f dist %.0f reach %.0f shift %.1f", k, j, pj.field, pj.distance, reach, shift));
                }
            }
            bentX[k] = rx;
            bentZ[k] = rz;
            // Each tributary reads only probes from earlier layers. The final layer never bends another.
            if (r.connectedNetworks() && k + 1 < layers) riverProbe(k, rx, rz, probes[k]);
        }
        for (int k = layers - 1; k >= 0; k--) {
            double width = riverWidths[k];
            double rx = bentX[k];
            double rz = bentZ[k];
            // Base width, before local variations at the open banks.
            double variation = r.widthVariation() * riverWidth.sample(x + k * 7919, z, riverPeriods[k] * 3);
            double half = width * 0.5 * (1 + variation) * estuary;
            // Deep gorges widen so their walls stay steep but not sheer; at most ~320 blocks, as far as the distance to
            // the river is reliable (further out the estimate jumps and the slope would break into walls). In mountain
            // ranges a river that can tunnel keeps narrow banks (up to 48 blocks): it goes under the mountain (see
            // tunnelWeight), and wide banks cut into the slopes beside it, leaving a shelf below the rest of the range.
            boolean tunnels = r.mountainTunnels() && r.allowMountainGorges() && k > 0;
            double above = Math.max(0, h - sea);
            double cap = tunnels ? lerp(whole, 320, 48) : 320;
            double bank = r.allowMountainGorges() ? Math.min(cap, 10 + 0.38 * above + 0.5 * Math.max(0, above - 150)) + width * 0.5
                    : Math.min(320, 24 + 1.25 * above) + width;
            // Quick reject on the raw field before paying for the gradient.
            double reachBlocks = half + bank;
            // The tributary pass sampled this exact bent coordinate already. Keep the
            // unblended gradient and course as the two passes use different falloffs.
            RiverProbe probe = r.connectedNetworks() && k + 1 < layers ? probes[k] : null;
            double signed = probe == null ? riverField(k, rx, rz) : probe.field;
            double field = Math.abs(signed);
            // Rejects on the raw field, only where the banks cannot reach that far (a bound by height alone cut the banks
            // of a deep valley off mid-slope in a wall once the land was lower).
            if ((field > 0.35 && reachBlocks < riverPeriods[k] * 0.06) || (field > 0.55 && reachBlocks < riverPeriods[k] * 0.1)) {
                if (DEBUG_RIVERS.get() != null) DEBUG_RIVERS.get().append(String.format(java.util.Locale.ROOT, "%n    layer %d skipped: quick %.2f reach %.0f", k, field, reachBlocks));
                continue;
            }
            RiverGradient gradient = probe != null && probe.gradient.length > 0
                    ? probe.gradient : riverGradient(k, rx, rz, signed, probes[k].gradient);
            double dist = field / gradient.length;
            // Far out on the banks of a deep gorge the estimate from the meandering field jumps (its gradient swings with
            // the meanders): there the smooth course gives the distance, close to the water the meanders do.
            double near = 4 * (width + 10);
            if (reachBlocks > near) {
                double course = probe != null && !Double.isNaN(probe.course) ? probe.course : courseDistance(k, rx, rz);
                dist = lerp(smooth(near, 2.5 * near, course), dist, course);
            }
            if (!r.connectedNetworks() && largerReach < 1.4 && k < riverLayers.length - 1) continue;
            if (dist >= reachBlocks) {
                largerReach = Math.min(largerReach, dist / reachBlocks);
                if (DEBUG_RIVERS.get() != null) DEBUG_RIVERS.get().append(String.format(java.util.Locale.ROOT, "%n    layer %d skipped: dist %.0f >= reach %.0f", k, dist, reachBlocks));
                continue;
            }
            largerReach = Math.min(largerReach, dist / reachBlocks);
            double wet = 1;
            // Only the narrower rivers dry up; the wide ones flow through deserts too.
            if (arid > 0 && k >= 2) {
                double share = 1 - arid * dryFraction;
                double gate = 0.5 + 1.2 * riverWidth.sample(x - 4111 * k, z + 2237 * k, riverPeriods[k] * 0.8);
                wet = smooth(share + 0.06, share - 0.06, gate);
            }
            // Rivers flow at sea level (Minecraft water cannot run downhill). Where the valley climbs into the
            // highlands the river fades out: an ever shallower valley up to its source.
            double keep = wet * fade;
            // Where the climate dried the river up, its bed is left: the same river without water, in the same valley
            // and the same tunnels through mountains, its floor a little above the water so it never fills.
            double dryKeep = biomes.on("dry_riverbed") ? (1 - wet) * fade : 0;
            double presence = keep + dryKeep;
            double surface0 = sea;
            if (presence <= 0) {
                if (DEBUG_RIVERS.get() != null) DEBUG_RIVERS.get().append(String.format(java.util.Locale.ROOT, "%n    layer %d skipped: keep %.2f", k, keep));
                continue;
            }
            double dryShare = dryKeep / presence;
            double depth = r.depthScalesWithWidth() ? Math.max(3, Math.min(48, 2 + width * 0.14)) : 6;
            depth = Math.min(depth, sea - minY - 16);
            // Whether the river tunnels does not depend on how much of it is kept (faded or dried up): a threshold there
            // switched between an untouched slope and a half-deep gorge from one column to the next.
            double tunnel = tunnels && h - surface0 > 12 ? tunnelWeight(width, surface0, mountainShare, rock, h) : 0;
            // Preserve tunnel clearances, dry channels, gorges and the seaward end of deltas.
            double strength = smooth(0.0, 0.06, land) * smooth(105, 38, above)
                    * smooth(0.82, 0.99, keep) * smooth(0.25, 0, tunnel) * smooth(5, 12, width);
            double naturalHalf = half;
            if (strength > 0 && r.widthVariation() > 0) {
                // Multiple local scales break long straight stretches without moving the river axis.
                // Keep the configured variation bound and leave the outer valley boundary fixed.
                double local = 0.82 * riverWarpX.first(x + 2577, z, 2.4 * width + 76)
                        + 0.42 * riverWarpZ.first(x, z - 3380, 0.58 * width + 49)
                        + 0.12 * detail.first(x - 462, z, 38);
                double limit = r.widthVariation();
                double v = Math.max(-limit, Math.min(limit, variation + limit * local));
                double offset = width * 0.5 * (v - variation);
                naturalHalf += strength * Math.max(-0.45 * half, Math.min(0.35 * bank, offset));
            }
            double value;
            if (dist < naturalHalf) {
                col.riverKeep = Double.isNaN(col.riverKeep) ? keep : Math.min(col.riverKeep, keep);
                if (keep > 0.95) col.riverChannels |= 1 << k;
                if (dryShare > 0.5 && land > 0.04) col.dryBed = true;
                else wetChannel = true;
            }
            double bedDepth = strength > 0 || dist < half ? depth * (0.85 + 0.15 * detail.sample(x, z, 60)) : depth;
            if (dist < half) {
                double t = dist / half;
                // A dried-up river keeps the bed of the river: as deep, only without water (a raised dry bed made the
                // river grow shallow towards it and lay above the water).
                value = surface0 - 0.6 - bedDepth * (1 - t * t);
            } else {
                double t = (dist - half) / bank;
                value = lerp(smooth(0, 1, t), surface0 + 1.1, h);
                // The low foot of the banks too: the blocks are interpolated from 4-block cells and dip a few blocks
                // below the engine's height there, under the water level, and water left in them ran into the dry bed.
                if (dryShare > 0.5 && land > 0.04 && lerp(presence, h, value) < surface0 + 8) col.dryBed = true;
            }
            if (strength > 0) {
                double bend = riverBend(k, rx, rz, signed, gradient);
                double shaped = openBank(k, x, z, dist - naturalHalf, naturalHalf, reachBlocks - naturalHalf,
                        h, Math.max(0.5, bedDepth - 0.4), bend, strength, col);
                value = lerp(strength, value, shaped);
            }
            // A dry bed (mostly dry, in its channel, open to the sky) is the dry riverbed biome.
            boolean dryChannel = dryShare > 0.5 && presence > 0.5 && dist < half * 0.85;
            // A river is either there with its water or not at all; upstream of it only its valley goes on, fading
            // out (a dry ditch climbing over the hills looked like a scratch in the land).
            double open = lerp(smooth(0.85, 1, presence), h, value);
            if (tunnel > 0) {
                // Under the mountain the river goes underground: low ground keeps the banks, high ground stays whole.
                double surface = lerp(tunnel, open, h);
                double arch = Math.max(8, Math.min(36, 7 + width * 0.3));
                double tunnelHalf = half * 1.15 + 3;
                if (dist < tunnelHalf) {
                    double t = dist / tunnelHalf;
                    double ceiling = surface0 + 1 + arch * Math.sqrt(1 - t * t) * (0.85 + 0.15 * rough.sample(x, z, 18));
                    // The arch is cut also where the river is still open (the tunnel mouth): the steep ground next to
                    // the gorge would otherwise leave spikes and a raised bed in the way.
                    // Where tunnels of two rivers overlap: the highest arch and the lowest bed, so no ledge of one
                    // stands in the channel of the other.
                    double floor = dist < half ? value : surface0 + 1;
                    if (col.tunnelKind == 0) {
                        col.tunnelTop = ceiling;
                        col.tunnelFloor = floor;
                        double kind = riverWidth.sample(x - 3331 * k, z + 4441 * k, 3200);
                        if (kind < lushStart) col.tunnelKind = TUNNEL_PLAIN;
                        else if (kind < glowStart) col.tunnelKind = biomes.enabled[lushCaves] ? TUNNEL_GLOWING : TUNNEL_PLAIN;
                        else col.tunnelKind = biomes.enabled[glowingCaves] ? TUNNEL_GLOWWORMS : TUNNEL_PLAIN;
                    } else {
                        col.tunnelTop = Math.max(col.tunnelTop, ceiling);
                        col.tunnelFloor = Math.min(col.tunnelFloor, floor);
                    }
                    // Rock over the arch keeps the slope whole, down to a roof of a few blocks; under that the ground comes
                    // down to the top of the arch and the tunnel itself opens the mouth (lowered towards the river, the
                    // roof left a slot in the face above the mouth, as high as the roof it took away).
                    carved = Math.min(carved, lerp(smooth(1, 5, surface - ceiling), Math.min(surface, ceiling), surface));
                    if (DEBUG_RIVERS.get() != null) DEBUG_RIVERS.get().append(String.format(java.util.Locale.ROOT,
                            "%n    layer %d (tunnel arch) dist %.0f half %.0f tunnel %.2f surface %.1f floor %.1f ceiling %.1f carved %.1f", k, dist, half, tunnel, surface, floor, ceiling, carved));
                    continue;
                }
                carved = Math.min(carved, surface);
                if (dryChannel && tunnel < 0.3) col.dryRiver = true;
                if (DEBUG_RIVERS.get() != null) DEBUG_RIVERS.get().append(String.format(java.util.Locale.ROOT,
                        "%n    layer %d (tunnel approach) dist %.0f half %.0f bank %.0f tunnel %.2f value %.1f surface %.1f", k, dist, half, bank, tunnel, value, surface));
                continue;
            }
            carved = Math.min(carved, open);
            if (dryChannel) col.dryRiver = true;
            if (DEBUG_RIVERS.get() != null) DEBUG_RIVERS.get().append(String.format(java.util.Locale.ROOT,
                    "%n    layer %d dist %.0f half %.0f bank %.0f keep %.2f dry %.2f tunnel %.2f value %.1f open %.1f", k, dist, half, bank, keep, dryKeep, tunnel, value, open));
        }
        // Deltas: braided channels on very low coastal plains, only at a river mouth (alone on a coast they were short
        // dead-end ditches).
        if (deltaPossible && largerReach < 4) {
            double d = Math.abs(delta.sample(x, z, 650));
            double strength = smooth(0.09, 0.02, land) * smooth(7, 2, e);
            double channel = deltaWidth(x, z) * strength;
            if (d < channel || (land < 0.03 && channelInland(x, z, land, channel))) carved = Math.min(carved, sea - 1.5);
        }
        // A river with water crossing a dried-up one keeps its water.
        if (wetChannel) col.dryBed = false;
        return carved;
    }

    /** Lava surface of the lava rivers: 20 blocks above the bottom of the world. */
    public int lavaLevel() {
        return minY + 20;
    }

    /** Spacing of the lava rivers (the period of their field). */
    private static final double LAVA_PERIOD = 2600;

    /**
     * Lava rivers: endless, meandering lines (zero crossings of a warped field) near the bottom of the world. Lava about
     * 40 blocks wide and up to 14 deep, gentle shores about 30 blocks to each side, a vault up to about 40 blocks high.
     * Not under deep sea floors, so lava and sea never meet.
     */
    private void lavaRiver(double x, double z, Column col) {
        int level = lavaLevel();
        if (col.height < level + 70) return;
        double wx = x + 380 * riverWarpX.sample(x - 11000, z + 7000, 1500);
        double wz = z + 380 * riverWarpZ.sample(x + 9000, z - 13000, 1500);
        double n = lavaField.sample(wx, wz, lavaPeriod);
        if (Math.abs(n) > 0.4) return;
        double e = 3;
        double gx = (lavaField.sample(wx + e, wz, lavaPeriod) - n) / e;
        double gz = (lavaField.sample(wx, wz + e, lavaPeriod) - n) / e;
        double dist = Math.abs(n) / Math.max(Math.sqrt(gx * gx + gz * gz), 1e-7);
        double half = (20 + 6 * lavaWidth.sample(x, z, 1400)) * lavaScale;
        double shore = 30 + 6 * lavaWidth.sample(x + 5000, z, 900);
        double reach = half + shore;
        if (dist > reach + 6) return;
        double floor;
        if (dist < half) {
            double t = dist / half;
            floor = level - 14 * (1 - t * t) * (0.8 + 0.2 * detail.sample(x, z, 40));
            floor = Math.max(minY + 5, floor);
        } else {
            // The shore rises gently from the lava to a few blocks above it.
            floor = level + 1 + 3.5 * smooth(half, reach, dist) + 1.2 * detail.sample(x + 300, z, 24);
        }
        // A vault: highest over the lava, coming down to the floor at the edge of the shore.
        double q = Math.min(1, dist / (reach + 6));
        double ceiling = level + 3 + 40 * Math.pow(1 - q * q, 0.85) + 4 * rough.sample(x, z, 30);
        if (ceiling <= floor + 2) return;
        col.lavaFloor = floor;
        col.lavaCeiling = ceiling;
        col.lavaChannel = dist < half;
        col.lavaDistance = dist;
        col.lavaHalf = half;
    }

    /** Tunnel kinds: plain stone, glowing (lush caves), blue glowworms (glowing caves). */
    public static final int TUNNEL_PLAIN = 1;
    public static final int TUNNEL_GLOWING = 2;
    public static final int TUNNEL_GLOWWORMS = 3;

    /**
     * Where a river crosses a mountain it goes through a tunnel and the mountain stays whole over it. How much a column
     * belongs to the tunnel follows the height of its own ground above the river: low ground keeps the river's banks,
     * high ground stays whole, and the change happens on the slope itself, where the ground rises, so the river enters
     * the mountain in a mouth in its face. Earlier some stretches (decided by noise along the river) cut a gorge instead,
     * and where the two were mixed the mountain was half lowered into the gorge: a second layer below the range.
     */
    private double tunnelWeight(double width, double water, double mountainShare, double rock, double ground) {
        double arch = Math.max(8, Math.min(36, 7 + width * 0.3));
        // In hills the river keeps its valley: a tunnel only under ground 60-90 blocks above it.
        double start = Math.max(arch + 14, lerp(smooth(0.12, 0.28, mountainShare), 90, 60));
        // Where the ground over the river is a mountain's (not hills on a valley floor), the river goes in as soon as
        // there is rock over its arch. Under the higher start the open channel cut a notch of bare rock as deep as the
        // start into the face of the mountain above the mouth: at the foot of a giant range, whose share of the
        // mountain belts is nearly zero there, 70-110 blocks.
        double mountainous = smooth(0, 12, rock);
        start = lerp(mountainous, start, arch + 6);
        // Ease into an arch over a longer approach. Thin ridges must not repeatedly open and close the roof.
        double spread = lerp(mountainous, 37, 22);
        return smooth(Math.max(arch + 3, start - spread), start + spread, ground - water);
    }

    /**
     * Field value, distance to the centre line, and unit direction along river layer {@code j} at a point; the
     * distance is infinite far from the river (cheap reject on the field before the gradient).
     */
    private static final class RiverProbe {
        double field, distance, dirX, dirZ, fade, course;
        final RiverGradient gradient = new RiverGradient();
    }

    private void riverProbe(int j, double x, double z, RiverProbe probe) {
        double n = riverField(j, x, z);
        probe.field = n;
        if (Math.abs(n) > 0.35) {
            probe.distance = Double.POSITIVE_INFINITY;
            probe.gradient.length = 0;
            probe.course = Double.NaN;
            return;
        }
        RiverGradient g = riverGradient(j, x, z, n, probe.gradient);
        double dist = Math.abs(n) / g.length;
        // Away from the water the meandering field gives a jumpy distance; the smooth course takes over there, so the
        // bend of a tributary (and its gorge) does not jerk from one column to the next.
        double near = 4 * (riverWidths[j] + 10);
        double course = Double.NaN;
        if (dist > near) {
            course = courseDistance(j, x, z);
            dist = lerp(smooth(near, 2.5 * near, dist), dist, course);
        }
        // The probe gives up beyond |n| 0.35 (sometimes within the reach of a bend): the bend fades out before that, or
        // it stopped along a line and cut the tributary's bed off.
        probe.distance = dist;
        probe.dirX = -g.z / g.length;
        probe.dirZ = g.x / g.length;
        probe.fade = smooth(0.35, 0.27, Math.abs(n));
        probe.course = course;
    }

    private static final double DELTA_SLIVER = 16;

    private double deltaWidth(double x, double z) {
        return 0.045 + 0.052 * smooth(0, -0.45, coastType(x, z));
    }

    /**
     * A delta channel running along the coast leaves only a thin strip of beach between itself and the sea, a line of
     * land in the water. True when a channel lies within {@link #DELTA_SLIVER} blocks of the coast on the inland side
     * of this column, so that the strip is flooded and the channel opens into the sea.
     */
    private boolean channelInland(double x, double z, double land, double channel) {
        double gx = (land(x + 8, z) - land(x - 8, z)) / 16;
        double gz = (land(x, z + 8) - land(x, z - 8)) / 16;
        double g = Math.sqrt(gx * gx + gz * gz);
        if (g < 1e-9) return false;
        double coast = land / g;
        if (coast >= DELTA_SLIVER) return false;
        double nx = gx / g;
        double nz = gz / g;
        // Decided once per strip, at the point of the coastline this column faces, so that the whole strip is either
        // flooded or kept and no single line of land is left at its edge.
        double qx = x - nx * coast;
        double qz = z - nz * coast;
        double width = channelEdge(qx, qz, nx, nz, channel);
        if (width > DELTA_SLIVER || coast > width + 1) return false;
        // The channel must be real there: on high ground the delta field carves nothing.
        double px = qx + nx * (width + 2);
        double pz = qz + nz * (width + 2);
        Base b = base(px, pz);
        double strength = smooth(0.09, 0.02, b.land) * smooth(7, 2, Math.max(0, b.height - sea));
        return Math.abs(delta.sample(px, pz, 650)) < deltaWidth(px, pz) * strength;
    }

    /**
     * Distance from a point to the edge of the nearest delta channel inland (along {@code nx, nz}), estimated from the
     * delta field and its gradient; infinite when the channel is not inland of the point.
     */
    private double channelEdge(double x, double z, double nx, double nz, double channel) {
        double d = Math.abs(delta.sample(x, z, 650));
        double dx = (Math.abs(delta.sample(x + 2, z, 650)) - Math.abs(delta.sample(x - 2, z, 650))) / 4;
        double dz = (Math.abs(delta.sample(x, z + 2, 650)) - Math.abs(delta.sample(x, z - 2, 650))) / 4;
        double gd = Math.sqrt(dx * dx + dz * dz);
        if (gd < 1e-9 || -(dx * nx + dz * nz) / gd < 0.5) return Double.POSITIVE_INFINITY;
        return Math.max(0, d - channel) / gd;
    }

    // ------------------------------------------------------------------------------------------------------
    // 3D rock formations

    private record Pillar(double x, double z, double radius, double bottom, double top, long hash) {}

    private record Bridge(double x1, double y1, double z1, double x2, double y2, double z2, double radius) {}

    private record Formation(Pillar[] pillars, Bridge[] bridges) {}

    private static final Formation EMPTY = new Formation(new Pillar[0], new Bridge[0]);

    private static final double PILLAR_CELL = 40;

    private Formation pillarCell(int gx, int gz) {
        var hit = formationCache.get(gx, gz);
        if (hit != null) return hit.value();
        double cell = PILLAR_CELL;
        long h = Hash.cell(seed, gx, gz, 72);
        Formation f = EMPTY;
        if (Hash.unit(h, 0) < 0.85) {
            double px = (gx + 0.2 + 0.6 * Hash.unit(h, 1)) * cell;
            double pz = (gz + 0.2 + 0.6 * Hash.unit(h, 2)) * cell;
            Column ground = column((int) px, (int) pz);
            // Fewer pillars towards the edge of a formation.
            if (ground.pillars > 0.05 && ground.height > sea && !ground.river && Hash.unit(h, 14) < 0.35 + 0.65 * ground.pillars) {
                double radius = 5 + 11 * Math.pow(Hash.unit(h, 3), 1.5);
                // Tops near the old plateau level, lower at the edge; a few stand out above it.
                double plateau = Double.isNaN(ground.formationTop) ? ground.height + 60 : ground.formationTop;
                double level = lerp(0.4 + 0.6 * ground.pillars, ground.height + 25, plateau);
                double topY = level + 22 * (Hash.unit(h, 4) - 0.5) + (Hash.unit(h, 15) < 0.1 ? 35 * Hash.unit(h, 16) : 0);
                topY = Math.min(top - 12, Math.max(ground.height + 20, topY));
                var pillar = new Pillar(px, pz, radius, ground.height - 8, topY, h);
                Bridge[] bridges = new Bridge[0];
                if (Hash.unit(h, 5) < 0.12) {
                    int nx = gx + (Hash.unit(h, 6) < 0.5 ? 1 : 0);
                    int nz = gz + (nx == gx ? 1 : 0);
                    long h2 = Hash.cell(seed, nx, nz, 72);
                    double qx = (nx + 0.25 + 0.5 * Hash.unit(h2, 1)) * cell;
                    double qz = (nz + 0.25 + 0.5 * Hash.unit(h2, 2)) * cell;
                    double y = Math.min(topY, column((int) qx, (int) qz).height + 40) - 8 - 25 * Hash.unit(h, 7);
                    if (y > ground.height + 25) {
                        bridges = new Bridge[]{new Bridge(px, y, pz, qx, y - 4 * Hash.unit(h, 8), qz, 3 + 3 * Hash.unit(h, 9))};
                    }
                }
                f = new Formation(new Pillar[]{pillar}, bridges);
            }
        }
        formationCache.put(gx, gz, f);
        return f;
    }

    /** Upper bound for formationDistance: a pillar stops at top + 6, its bridges start
     * at least 8 below the top and have radius at most 6 (7.8 including taper). */
    double formationCeiling(int x, int z) {
        int gx = Math.floorDiv(x, (int) PILLAR_CELL);
        int gz = Math.floorDiv(z, (int) PILLAR_CELL);
        double ceiling = Double.NEGATIVE_INFINITY;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (Pillar p : pillarCell(gx + dx, gz + dz).pillars) ceiling = Math.max(ceiling, p.top + 6);
            }
        }
        return ceiling;
    }

    /** Signed distance (negative inside) to rock formations, or +infinity when none are near. */
    public double formationDistance(int x, int y, int z, Column col) {
        double best = Double.POSITIVE_INFINITY;
        if (col.pillars > 0.02) {
            double cell = PILLAR_CELL;
            int gx = Math.floorDiv(x, (int) cell);
            int gz = Math.floorDiv(z, (int) cell);
            double local = Double.POSITIVE_INFINITY;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    Formation f = pillarCell(gx + dx, gz + dz);
                    for (Pillar p : f.pillars) local = Math.min(local, pillar(x, y, z, p));
                    for (Bridge b : f.bridges) local = Math.min(local, capsule(x, y, z, b));
                }
            }
            // Rough walls, but never deep enough to cut a pillar apart.
            double roughness = Math.min(2.4, 0.18 * Math.max(0, -local + 8)) * rough.sample(x + y * 0.8, z - y * 0.4, 14);
            best = Math.min(best, local - roughness);
        }
        return best;
    }

    private double pillar(double x, double y, double z, Pillar p) {
        if (y < p.bottom - 4 || y > p.top + 6) return Double.POSITIVE_INFINITY;
        double dx = x - p.x;
        double dz = z - p.z;
        if (Math.abs(dx) > p.radius * 2 + 8 || Math.abs(dz) > p.radius * 2 + 8) return Double.POSITIVE_INFINITY;
        double rel = (y - p.bottom) / Math.max(1, p.top - p.bottom);
        double wobble = 1 + 0.2 * rough.first(y / 19.0 + Hash.unit(p.hash, 11) * 100, Hash.unit(p.hash, 12) * 100, 1)
                + 0.28 * smooth(0.92, 1, Math.sin(y / 23.0 + Hash.unit(p.hash, 13) * 6.28));
        double radius = p.radius * (1 - 0.22 * rel) * wobble;
        double horizontal = Math.sqrt(dx * dx + dz * dz) - radius;
        double vertical = y - p.top + 0.5 * Math.max(0, Math.sqrt(dx * dx + dz * dz) - radius * 0.6);
        return Math.max(horizontal, vertical);
    }

    private static double capsule(double x, double y, double z, Bridge b) {
        double vx = b.x2 - b.x1;
        double vy = b.y2 - b.y1;
        double vz = b.z2 - b.z1;
        double wx = x - b.x1;
        double wy = y - b.y1;
        double wz = z - b.z1;
        double len2 = vx * vx + vy * vy + vz * vz;
        double t = Math.max(0, Math.min(1, (wx * vx + wy * vy + wz * vz) / Math.max(1e-6, len2)));
        double sag = Math.sin(t * Math.PI) * -3;
        double dx = wx - vx * t;
        double dy = wy - vy * t - sag;
        double dz = wz - vz * t;
        return Math.sqrt(dx * dx + dy * dy + dz * dz) - b.radius * (1 + 0.6 * Math.abs(t - 0.5));
    }

    // ------------------------------------------------------------------------------------------------------
    // Spawn

    /** Nearest comfortable land to the origin: dry lowland, no river, lake, mountain or ocean. */
    public net.minecraft.core.BlockPos findSpawn() {
        return findSpawn(() -> false);
    }

    /** Preview jobs may be superseded while a large ocean is being searched. */
    public net.minecraft.core.BlockPos findSpawn(java.util.function.BooleanSupplier cancelled) {
        for (int ring = 0; ring < 400; ring++) {
            int steps = Math.max(1, ring * 8);
            for (int i = 0; i < steps; i++) {
                if ((i & 31) == 0 && cancelled.getAsBoolean()) throw new java.util.concurrent.CancellationException();
                double angle = i * Math.PI * 2 / steps;
                int x = (int) Math.round(Math.cos(angle) * ring * 160);
                int z = (int) Math.round(Math.sin(angle) * ring * 160);
                Column c = column(x, z);
                String path = BiomeCatalog.get(c.biome).path();
                if (c.land > 0.12 && c.height > sea + 3 && c.height < sea + 70 && !c.river && c.lakeLevel == Integer.MIN_VALUE
                        && c.mountain < 0.2 && !path.contains("ocean") && !path.equals("lake") && !path.contains("swamp")) {
                    return new net.minecraft.core.BlockPos(x, (int) c.height, z);
                }
            }
        }
        return net.minecraft.core.BlockPos.ZERO;
    }

    /**
     * Nearest column whose surface (or, for cave biomes, underground) biome is {@code target}, searched on rings of
     * growing radius. Returns the surface position, or null.
     */
    public net.minecraft.core.BlockPos locate(int target, int originX, int originZ, int maxRadius) {
        String path = BiomeCatalog.get(target).path();
        boolean cave = path.endsWith("_caves") || path.equals("deep_dark");
        int step = 64;
        for (int r = 0; r <= maxRadius; r += step) {
            int count = Math.max(1, (int) (2 * Math.PI * r / step));
            for (int i = 0; i < count; i++) {
                double angle = i * Math.PI * 2 / count;
                int x = originX + (int) Math.round(Math.cos(angle) * r);
                int z = originZ + (int) Math.round(Math.sin(angle) * r);
                Column c = column(x, z);
                if (cave) {
                    boolean deep = target == deepDark && c.deepDark > 0.5;
                    if (c.caveBiome == target || deep) {
                        int y = deep ? minY + 20 : (int) Math.max(minY + 16, Math.min(c.height - 40, sea - 60));
                        return new net.minecraft.core.BlockPos(x, y, z);
                    }
                } else if (c.biome == target) {
                    return new net.minecraft.core.BlockPos(x, (int) Math.max(c.height, sea) + 2, z);
                }
            }
        }
        return null;
    }

    /** Nearest river tunnel of a kind ({@link #TUNNEL_PLAIN} ...), at the water inside it, or null. */
    public net.minecraft.core.BlockPos locateTunnel(int kind, int originX, int originZ, int maxRadius) {
        int step = 24;
        for (int r = 0; r <= maxRadius; r += step) {
            int count = Math.max(1, (int) (2 * Math.PI * r / step));
            for (int i = 0; i < count; i++) {
                double angle = i * Math.PI * 2 / count;
                int x = originX + (int) Math.round(Math.cos(angle) * r);
                int z = originZ + (int) Math.round(Math.sin(angle) * r);
                Column c = column(x, z);
                // Under rock, not at the open mouth.
                if (c.tunnelKind == kind && c.height > c.tunnelTop + 5) return new net.minecraft.core.BlockPos(x, sea + 1, z);
            }
        }
        return null;
    }

    // ------------------------------------------------------------------------------------------------------
    // Biome at a 3D position

    public int biomeAt(int x, int y, int z) {
        return biomeAt(column(x, z), y);
    }

    int biomeAt(Column col, int y) {
        int surface = (int) Math.floor(col.height);
        // Do not give open river mouths the underground climate. At a real arch keep
        // a few blocks of the surface biome above the ceiling, including on thin roofs.
        if (col.tunnelKind > 0 && y >= col.tunnelFloor - 4 && y <= col.tunnelTop + 4
                && col.height > col.tunnelTop + 5 && y < surface - 3) {
            int tunnelBiome = switch (col.tunnelKind) {
                case TUNNEL_GLOWING -> lushCaves;
                case TUNNEL_GLOWWORMS -> glowingCaves;
                default -> river;
            };
            return biomes.enabled[tunnelBiome] ? tunnelBiome : col.biome;
        }
        if (col.lavaCeiling > col.lavaFloor && y >= col.lavaFloor - 8 && y <= col.lavaCeiling + 8) return lavaRivers;
        if (col.deepDark > 0.5 && y < minY + 0.33 * (sea - minY) && y < surface - 40) return deepDark;
        if (col.caveBiome >= 0 && y < surface - 26 && y > minY + 8) return col.caveBiome;
        return col.biome;
    }

    // ------------------------------------------------------------------------------------------------------

    /**
     * A fixed-size cache shared by all threads: generation of one chunk runs on several worker threads, and the pool
     * replaces its threads, so per-thread caches rebuilt the same lakes, swamps and sites over and over. Values are
     * deterministic, so a lost race only repeats work. Null values are cached as well.
     */
    static final class SharedCache<V> {
        record Entry<V>(int x, int z, V value) {}

        private final java.util.concurrent.atomic.AtomicReferenceArray<Entry<V>> slots;
        private final int width;
        private final int depth;

        SharedCache(int width, int depth) {
            this(width, depth, 1);
        }

        SharedCache(int width, int depth, int layers) {
            if (Integer.bitCount(width) != 1 || Integer.bitCount(depth) != 1) throw new IllegalArgumentException();
            this.width = width;
            this.depth = depth;
            slots = new java.util.concurrent.atomic.AtomicReferenceArray<>(width * depth * layers);
        }

        // Every neighbourhood fitting in this rectangle occupies distinct slots, even across zero.
        // Mixing coordinates instead made two adjacent lakes evict each other on every column.
        private int slot(int x, int z, int layer) {
            return (x & (width - 1)) + width * ((z & (depth - 1)) + depth * layer);
        }

        Entry<V> get(int x, int z) {
            return get(x, z, 0);
        }

        Entry<V> get(int x, int z, int layer) {
            Entry<V> e = slots.get(slot(x, z, layer));
            return e != null && e.x == x && e.z == z ? e : null;
        }

        void put(int x, int z, V value) {
            put(x, z, 0, value);
        }

        void put(int x, int z, int layer, V value) {
            slots.set(slot(x, z, layer), new Entry<>(x, z, value));
        }
    }
}
