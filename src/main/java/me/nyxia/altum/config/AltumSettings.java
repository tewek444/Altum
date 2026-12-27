package me.nyxia.altum.config;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Every value that influences generation. A world keeps its own copy (see {@code WorldSnapshot});
 * the global config only provides defaults for new worlds.
 *
 * <p>Vertical values are coordinates. {@code height} is the exclusive top of generated terrain and
 * {@code heightLimit} the exclusive top of the build range.
 */
public record AltumSettings(World world, Biomes biomes, Rivers rivers, Lakes lakes, Oceans oceans,
                           Archipelagos archipelagos, Compatibility compatibility, Terrain terrain,
                           Climate climate, Sable sable) {
    /** Bumped whenever the same settings would produce different terrain. Stored in each snapshot. */
    public static final int GENERATOR_VERSION = 14;

    /**
     * The character of the land: how much of it is mountains ({@code mountains}), how far it rises and falls
     * ({@code relief}: highlands, plateaus and hills), the height of the snow line ({@code snowLine}, absolute Y where
     * temperate mountains turn white), how rugged the hills are ({@code roughness}), how wide the valleys down to the
     * rivers are ({@code valleyWidth}), how much of the land is stepped plateaus ({@code plateaus}) and how much biomes
     * shape the ground themselves ({@code biomeShapes}: dunes, terraces...).
     */
    public record Terrain(double mountains, double relief, int snowLine, double roughness, double valleyWidth,
                          double plateaus, double biomeShapes) {
        public static final Codec<Terrain> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.DOUBLE.fieldOf("mountains").forGetter(Terrain::mountains),
                Codec.DOUBLE.fieldOf("relief").forGetter(Terrain::relief),
                Codec.INT.fieldOf("snow_line").forGetter(Terrain::snowLine),
                Codec.DOUBLE.fieldOf("roughness").forGetter(Terrain::roughness),
                Codec.DOUBLE.fieldOf("valley_width").forGetter(Terrain::valleyWidth),
                Codec.DOUBLE.fieldOf("plateaus").forGetter(Terrain::plateaus),
                Codec.DOUBLE.fieldOf("biome_shapes").forGetter(Terrain::biomeShapes)).apply(i, Terrain::new));
    }

    public record World(int minY, int height, int heightLimit, int seaLevel) {
        public static final Codec<World> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.INT.fieldOf("min_y").forGetter(World::minY),
                Codec.INT.fieldOf("height").forGetter(World::height),
                Codec.INT.fieldOf("height_limit").forGetter(World::heightLimit),
                Codec.INT.fieldOf("sea_level").forGetter(World::seaLevel)).apply(i, World::new));
    }

    /**
     * How the climate behaves on top of the smooth temperature and humidity fields.
     * {@code rainShadow}: elevation and wind alter humidity (0 disables both); {@code coastalMoisture}: the sea
     * moistens the nearby land, fading inland and uphill; {@code latitude}: broad warm and cold belts along the Z axis
     * (0 = no belts, the climate is pure noise); {@code biomeEdge}: how strongly noise frays the borders between biome
     * regions into interlocking fingers (0 = the smooth borders of older worlds).
     */
    public record Climate(double rainShadow, double coastalMoisture, double latitude, double biomeEdge) {
        public static final Codec<Climate> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.DOUBLE.fieldOf("rain_shadow").forGetter(Climate::rainShadow),
                Codec.DOUBLE.fieldOf("coastal_moisture").forGetter(Climate::coastalMoisture),
                Codec.DOUBLE.fieldOf("latitude").forGetter(Climate::latitude),
                Codec.DOUBLE.fieldOf("biome_edge").forGetter(Climate::biomeEdge)).apply(i, Climate::new));
    }

    public record BiomeOverride(Optional<Boolean> enabled, Optional<Double> size, Optional<Integer> weight) {
        public static final Codec<BiomeOverride> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.BOOL.optionalFieldOf("enabled").forGetter(BiomeOverride::enabled),
                Codec.DOUBLE.optionalFieldOf("size").forGetter(BiomeOverride::size),
                Codec.INT.optionalFieldOf("weight").forGetter(BiomeOverride::weight)).apply(i, BiomeOverride::new));
    }

    public record Biomes(double globalSizeMultiplier, Map<String, BiomeOverride> overrides) {
        public static final Codec<Biomes> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.DOUBLE.fieldOf("global_size_multiplier").forGetter(Biomes::globalSizeMultiplier),
                Codec.unboundedMap(Codec.STRING, BiomeOverride.CODEC).optionalFieldOf("overrides", Map.of())
                        .forGetter(Biomes::overrides)).apply(i, Biomes::new));

        public Biomes {
            overrides = Map.copyOf(new TreeMap<>(overrides));
        }
    }

    public record Rivers(boolean enabled, int minWidth, int maxWidth, double widthVariation,
                         boolean depthScalesWithWidth, boolean connectedNetworks, boolean allowMountainGorges,
                         boolean mountainTunnels, double frequency) {
        public static final Codec<Rivers> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.BOOL.fieldOf("enabled").forGetter(Rivers::enabled),
                Codec.INT.fieldOf("min_width").forGetter(Rivers::minWidth),
                Codec.INT.fieldOf("max_width").forGetter(Rivers::maxWidth),
                Codec.DOUBLE.fieldOf("width_variation").forGetter(Rivers::widthVariation),
                Codec.BOOL.fieldOf("depth_scales_with_width").forGetter(Rivers::depthScalesWithWidth),
                Codec.BOOL.fieldOf("connected_river_networks").forGetter(Rivers::connectedNetworks),
                Codec.BOOL.fieldOf("allow_mountain_gorges").forGetter(Rivers::allowMountainGorges),
                Codec.BOOL.fieldOf("mountain_tunnels").forGetter(Rivers::mountainTunnels),
                Codec.DOUBLE.fieldOf("frequency").forGetter(Rivers::frequency)).apply(i, Rivers::new));
    }

    public record Lakes(boolean enabled, int minRadius, int maxRadius, int maxDepth,
                        boolean depthScalesWithSize, boolean generateIslands, boolean connectToRivers) {
        public static final Codec<Lakes> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.BOOL.fieldOf("enabled").forGetter(Lakes::enabled),
                Codec.INT.fieldOf("min_radius").forGetter(Lakes::minRadius),
                Codec.INT.fieldOf("max_radius").forGetter(Lakes::maxRadius),
                Codec.INT.fieldOf("max_depth").forGetter(Lakes::maxDepth),
                Codec.BOOL.fieldOf("depth_scales_with_size").forGetter(Lakes::depthScalesWithSize),
                Codec.BOOL.fieldOf("generate_islands").forGetter(Lakes::generateIslands),
                Codec.BOOL.fieldOf("connect_to_rivers").forGetter(Lakes::connectToRivers)).apply(i, Lakes::new));
    }

    public record Oceans(boolean enabled, double coverage, boolean underwaterMountains, boolean trenches,
                         int maxDepth, boolean generateIslands) {
        public static final Codec<Oceans> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.BOOL.fieldOf("enabled").forGetter(Oceans::enabled),
                Codec.DOUBLE.fieldOf("coverage").forGetter(Oceans::coverage),
                Codec.BOOL.fieldOf("underwater_mountains").forGetter(Oceans::underwaterMountains),
                Codec.BOOL.fieldOf("ocean_trenches").forGetter(Oceans::trenches),
                Codec.INT.fieldOf("max_depth").forGetter(Oceans::maxDepth),
                Codec.BOOL.fieldOf("generate_islands").forGetter(Oceans::generateIslands)).apply(i, Oceans::new));
    }

    public record Archipelagos(boolean enabled, int minIslandRadius, int maxIslandRadius) {
        public static final Codec<Archipelagos> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.BOOL.fieldOf("enabled").forGetter(Archipelagos::enabled),
                Codec.INT.fieldOf("min_island_radius").forGetter(Archipelagos::minIslandRadius),
                Codec.INT.fieldOf("max_island_radius").forGetter(Archipelagos::maxIslandRadius)).apply(i, Archipelagos::new));
    }

    public record Compatibility(boolean terrainBlending, int blendingDistance) {
        public static final Codec<Compatibility> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.BOOL.fieldOf("terrain_blending").forGetter(Compatibility::terrainBlending),
                Codec.INT.fieldOf("blending_distance").forGetter(Compatibility::blendingDistance)).apply(i, Compatibility::new));
    }

    /**
     * Sable (Create: Aeronautics) air pressure for this world. Sable's default dimension physics anchors its
     * pressure curve to {@code Level.getSeaLevel()}, which is always 63 in Minecraft 1.21.1, so in the raised
     * Altum it treats lowlands as high altitude. These values let the mod override that curve for the
     * Overworld of Altum saves only (a data pack in the save, read by Sable).
     *
     * <p>{@code basePressure}: pressure at sea level (Sable's default is 1.0); {@code scaleHeight}: blocks of
     * ascent over which pressure falls by a factor of e (Sable's default exponential is 250).
     */
    public record Sable(boolean enabled, double basePressure, int scaleHeight) {
        public static final Sable DEFAULT = new Sable(true, 1.0, 250);
        public static final Codec<Sable> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.BOOL.fieldOf("enabled").forGetter(Sable::enabled),
                Codec.DOUBLE.fieldOf("base_pressure").forGetter(Sable::basePressure),
                Codec.INT.fieldOf("scale_height").forGetter(Sable::scaleHeight)).apply(i, Sable::new));
    }

    public static final Codec<AltumSettings> CODEC = RecordCodecBuilder.create(i -> i.group(
            World.CODEC.fieldOf("world").forGetter(AltumSettings::world),
            Biomes.CODEC.fieldOf("biomes").forGetter(AltumSettings::biomes),
            Rivers.CODEC.fieldOf("rivers").forGetter(AltumSettings::rivers),
            Lakes.CODEC.fieldOf("lakes").forGetter(AltumSettings::lakes),
            Oceans.CODEC.fieldOf("oceans").forGetter(AltumSettings::oceans),
            Archipelagos.CODEC.fieldOf("archipelagos").forGetter(AltumSettings::archipelagos),
            Compatibility.CODEC.fieldOf("compatibility").forGetter(AltumSettings::compatibility),
            Terrain.CODEC.fieldOf("terrain").forGetter(AltumSettings::terrain),
            Climate.CODEC.fieldOf("climate").forGetter(AltumSettings::climate),
            Sable.CODEC.fieldOf("sable").forGetter(AltumSettings::sable)).apply(i, AltumSettings::new));

    public static final AltumSettings DEFAULT = new AltumSettings(
            new World(-64, 1600, 2032, 304),
            new Biomes(1.0, Map.of()),
            new Rivers(true, 16, 256, 0.2, true, true, true, true, 0.6),
            new Lakes(true, 32, 512, 256, true, true, true),
            new Oceans(true, 0.5, true, true, 256, true),
            new Archipelagos(true, 16, 2048),
            new Compatibility(true, 256),
            new Terrain(0.7, 1.0, 1000, 1.0, 1.0, 0.3, 0.3),
            new Climate(0.6, 0.35, 0.5, 1.0),
            Sable.DEFAULT);

    /** Highest Y (exclusive) Minecraft 1.21.1 can store. */
    public static final int MAX_BUILD_TOP = 2032;
    public static final int MIN_MIN_Y = -2032;

    /** Throws {@link IllegalArgumentException} with a readable, translated-free message when a value is unusable. */
    public AltumSettings validate() {
        var w = world;
        check(w.minY % 16 == 0, "aligned", "world.min_y must be a multiple of 16 (got " + w.minY + ")");
        check(w.height % 16 == 0, "aligned", "world.height must be a multiple of 16 (got " + w.height + ")");
        check(w.heightLimit % 16 == 0, "aligned", "world.height_limit must be a multiple of 16 (got " + w.heightLimit + ")");
        check(w.minY >= MIN_MIN_Y, "world.min_y must be >= " + MIN_MIN_Y);
        check(w.heightLimit <= MAX_BUILD_TOP, "world.height_limit must be <= " + MAX_BUILD_TOP + " (Minecraft limit)");
        check((long) w.height - w.minY >= 128, "height", "world.height must be at least 128 blocks above world.min_y");
        check(w.heightLimit >= w.height, "limit", "world.height_limit must be >= world.height");
        check((long) w.heightLimit - w.minY <= 4064, "world.height_limit - world.min_y must be <= 4064");
        check(w.seaLevel >= w.minY + 32 && w.seaLevel <= w.height - 48,
                "sea", "world.sea_level must be between min_y + 32 and height - 48 (got " + w.seaLevel + ")");
        check(biomes.globalSizeMultiplier >= 0.1 && biomes.globalSizeMultiplier <= 100,
                "biomes.global_size_multiplier must be between 0.1 and 100");
        for (var entry : biomes.overrides.entrySet()) {
            entry.getValue().size().ifPresent(size -> check(size >= 0.1 && size <= 10,
                    "biomes.overrides." + entry.getKey() + ".size must be between 0.1 and 10"));
            entry.getValue().weight().ifPresent(weight -> check(weight >= 0 && weight <= 10000,
                    "biomes.overrides." + entry.getKey() + ".weight must be between 0 and 10000"));
        }
        check(rivers.minWidth >= 4 && rivers.maxWidth >= rivers.minWidth && rivers.maxWidth <= 1024,
                "rivers", "rivers: need 4 <= min_width <= max_width <= 1024");
        check(rivers.widthVariation >= 0 && rivers.widthVariation <= 1, "rivers.width_variation must be 0.0 - 1.0");
        check(lakes.minRadius >= 8 && lakes.maxRadius >= lakes.minRadius && lakes.maxRadius <= 4096,
                "lakes", "lakes: need 8 <= min_radius <= max_radius <= 4096");
        check(lakes.maxDepth >= 2, "lakes.max_depth must be >= 2");
        check(oceans.coverage >= 0 && oceans.coverage <= 0.95, "oceans.coverage must be 0.0 - 0.95");
        check(oceans.maxDepth >= 8, "oceans.max_depth must be >= 8");
        check(archipelagos.minIslandRadius >= 8 && archipelagos.maxIslandRadius >= archipelagos.minIslandRadius
                && archipelagos.maxIslandRadius <= 8192, "archipelagos", "archipelagos: need 8 <= min_island_radius <= max_island_radius <= 8192");
        check(compatibility.blendingDistance >= 0 && compatibility.blendingDistance <= 1024,
                "compatibility.blending_distance must be 0 - 1024");
        check(terrain.mountains >= 0 && terrain.mountains <= 2, "terrain.mountains must be 0.0 - 2.0");
        check(terrain.relief >= 0.2 && terrain.relief <= 2, "terrain.relief must be 0.2 - 2.0");
        check(terrain.snowLine >= w.seaLevel + 100 && terrain.snowLine <= w.heightLimit,
                "snow", "terrain.snow_line must be between sea_level + 100 and height_limit (got " + terrain.snowLine + ")");
        check(rivers.frequency >= 0.2 && rivers.frequency <= 3, "rivers.frequency must be 0.2 - 3.0");
        check(terrain.roughness >= 0 && terrain.roughness <= 2, "terrain.roughness must be 0.0 - 2.0");
        check(terrain.valleyWidth >= 0.5 && terrain.valleyWidth <= 3, "terrain.valley_width must be 0.5 - 3.0");
        check(terrain.plateaus >= 0 && terrain.plateaus <= 1, "terrain.plateaus must be 0.0 - 1.0");
        check(terrain.biomeShapes >= 0 && terrain.biomeShapes <= 1, "terrain.biome_shapes must be 0.0 - 1.0");
        check(climate.rainShadow >= 0 && climate.rainShadow <= 1, "climate.rain_shadow must be 0.0 - 1.0");
        check(climate.coastalMoisture >= 0 && climate.coastalMoisture <= 1, "climate.coastal_moisture must be 0.0 - 1.0");
        check(climate.latitude >= 0 && climate.latitude <= 1, "climate.latitude must be 0.0 - 1.0");
        check(climate.biomeEdge >= 0 && climate.biomeEdge <= 2, "climate.biome_edge must be 0.0 - 2.0");
        check(sable.basePressure >= 0.1 && sable.basePressure <= 4.0, "sable.base_pressure must be 0.1 - 4.0");
        check(sable.scaleHeight >= 50 && sable.scaleHeight <= 2000, "sable.scale_height must be 50 - 2000");
        return this;
    }

    /** Cross-field constraints keep their exact diagnostics for logs and a stable localization key for the GUI. */
    public static final class Constraint extends IllegalArgumentException {
        public final String key;

        private Constraint(String key, String message) {
            super("Invalid Altum setting: " + message);
            this.key = key;
        }
    }

    private static void check(boolean ok, String key, String message) {
        if (!ok) throw new Constraint(key, message);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new IllegalArgumentException("Invalid Altum setting: " + message);
    }

    /** Deepest usable water: never closer than 12 blocks to the bottom of the world. */
    public int usableDepth(int requested) {
        return Math.max(4, Math.min(requested, world.seaLevel - world.minY - 12));
    }
}
