package me.nyxia.altum.integration;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;
import me.nyxia.altum.Altum;
import me.nyxia.altum.config.AltumSettings;
import me.nyxia.altum.config.GenerationDraft;
import me.nyxia.altum.data.WorldSettingsStore;
import net.minecraft.SharedConstants;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.fml.ModList;

/**
 * Sable (Create: Aeronautics) compatibility for Altum saves.
 *
 * <p>Sable builds its default Overworld air pressure from {@code Level#getSeaLevel()}, which Minecraft 1.21.1
 * hardcodes to 63. Altum raises the sea level (304 by default), so Sable treated its lowlands as very high
 * altitude and propellers and balloons lost most of their thrust and lift. Sable's dimension physics are
 * data-driven ({@code data/<namespace>/dimension_physics/*.json}, higher {@code priority} wins), so this class
 * writes a small data pack into the save of an Altum world only. The pack overrides the Overworld pressure
 * curve with one anchored at that world's sea level and build limit; vanilla worlds, other presets and the
 * Nether and the End are never touched. The values themselves are the world settings' {@code [sable]} section.
 */
public final class SableCompat {
    private SableCompat() {}

    public static final String MOD_ID = "sable";
    /** World editor group and settings section name. */
    public static final String GROUP = "sable";
    /** Folder name of the per-world data pack inside {@code <world>/datapacks}. */
    public static final String PACK_ID = "altum_sable";
    static final String PHYSICS_FILE = "data/altum/dimension_physics/overworld.json";
    private static final String DIMENSION = "minecraft:overworld";
    /**
     * Sable's JSON codec defaults {@code priority} to 1000, so ours must be above that to override an Overworld
     * physics entry from another data pack as well as Sable's built-in default (priority 0).
     */
    private static final int PRIORITY = 1500;
    /** Pressure cap below the start of the curve, as in Sable's default dimension physics. */
    private static final double PEAK = 1.5;
    /** Sable steps its default pressure curve every this many blocks. */
    private static final double STEP = 200.0;
    /** Sable starts easing the default curve to zero this many blocks below the build ceiling. */
    private static final double TOP_MARGIN = 40.0;

    /** Draft settings of a world being created with the Altum preset, see {@link #duringCreation}. */
    private static final ThreadLocal<AltumSettings> CREATING = new ThreadLocal<>();

    public static boolean available() {
        return ModList.get().isLoaded(MOD_ID);
    }

    /** World editor groups: the Sable section exists only when Sable is installed. */
    public static List<String> menuGroups(boolean sable) {
        if (sable) return GenerationDraft.GROUPS;
        return GenerationDraft.GROUPS.stream().filter(group -> !GROUP.equals(group)).toList();
    }

    /**
     * Remembers the settings while {@code CreateWorldScreen} creates the directory of a fresh Altum save,
     * so the data pack is already there when the save's data packs are loaded for the first time.
     */
    public static <T> T duringCreation(AltumSettings settings, Supplier<T> action) {
        AltumSettings previous = CREATING.get();
        CREATING.set(settings);
        try {
            return action.get();
        } finally {
            if (previous == null) CREATING.remove();
            else CREATING.set(previous);
        }
    }

    /**
     * Called when a save directory is opened, before its data packs are read. Existing Altum saves carry
     * {@code altum/settings.toml}; a new save being created from the create-world screen is reported through
     * {@link #duringCreation}. Other saves are not touched.
     */
    public static void prepareWorld(Path worldDirectory) {
        try {
            AltumSettings creating = CREATING.get();
            if (creating != null) {
                writeWorldPack(worldDirectory, creating);
                return;
            }
            if (!Files.exists(worldDirectory.resolve(WorldSettingsStore.SNAPSHOT))) return;
            writeWorldPack(worldDirectory, WorldSettingsStore.readSaved(worldDirectory, null));
        } catch (Exception e) {
            Altum.LOGGER.warn("Altum: could not prepare the Sable physics pack in {}: {}", worldDirectory, e.toString());
        }
    }

    /**
     * Called once an Altum server has started. Needed for fresh saves that did not go through the client
     * screen (a dedicated server): writes or updates the pack and, if it changed and so was not part of the
     * startup resource reload, reloads data packs the way {@code /reload} does so Sable picks it up.
     */
    public static void ensurePack(MinecraftServer server, AltumSettings settings) {
        Path dir = server.getWorldPath(LevelResource.ROOT);
        boolean active = available() && settings.sable().enabled();
        boolean changed;
        try {
            changed = writeDesired(dir, settings, active);
        } catch (IOException e) {
            Altum.LOGGER.warn("Altum: could not write the Sable physics pack in {}: {}", dir, e.toString());
            return;
        }
        // A removed stale pack needs no reload: Sable simply falls back when the override is off or absent.
        if (!changed || !active) return;
        Altum.LOGGER.info("Altum: reloading data packs to apply the Sable physics override in {}", dir);
        // Same discovery as vanilla's /reload: pick up newly written packs unless the world disabled them.
        PackRepository repository = server.getPackRepository();
        var previous = new ArrayList<>(repository.getSelectedIds());
        repository.reload();
        var selected = new ArrayList<>(previous);
        var disabled = server.getWorldData().getDataConfiguration().dataPacks().getDisabled();
        for (String id : repository.getAvailableIds()) {
            if (!disabled.contains(id) && !selected.contains(id)) selected.add(id);
        }
        net.neoforged.neoforge.resource.ResourcePackLoader.reorderNewlyDiscoveredPacks(selected, previous, repository);
        server.reloadResources(selected);
    }

    /**
     * Writes this world's copy of the pack when Sable is installed and the override is enabled; returns whether
     * any file changed.
     */
    public static boolean writeWorldPack(Path worldDirectory, AltumSettings settings) throws IOException {
        return writeDesired(worldDirectory, settings, available() && settings.sable().enabled());
    }

    /**
     * Applies the desired state of the pack folder. When inactive only the physics file is removed; an existing
     * {@code pack.mcmeta} stays, so a save that once referenced the pack never points at a missing pack.
     */
    static boolean writeDesired(Path worldDirectory, AltumSettings settings, boolean active) throws IOException {
        Path pack = worldDirectory.resolve("datapacks").resolve(PACK_ID);
        Path physics = pack.resolve(PHYSICS_FILE);
        if (!active) return Files.deleteIfExists(physics);
        boolean changed = writeIfChanged(pack.resolve("pack.mcmeta"), packMeta());
        changed |= writeIfChanged(physics, physicsJson(settings));
        return changed;
    }

    private static boolean writeIfChanged(Path file, String content) throws IOException {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        if (Files.isRegularFile(file) && Arrays.equals(Files.readAllBytes(file), bytes)) return false;
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temp, content, StandardCharsets.UTF_8);
        try {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }
        return true;
    }

    private static String packMeta() {
        return "{\"pack\":{\"description\":\"Altum - Sable air pressure for this world\",\"pack_format\":"
                + SharedConstants.getCurrentVersion().getPackVersion(PackType.SERVER_DATA) + "}}";
    }

    /**
     * Sable's {@code DimensionPhysics} JSON for the Overworld, built like Sable's own default curve but anchored
     * at this world's sea level and ending at its build limit. Sable multiplies {@code base_pressure} by the
     * curve: {@code exp(-(Y - sea) / scaleHeight)} from 1.5 at the low end, 1.0 at sea level, easing to zero
     * over the last 40 blocks below the build ceiling. Gravity, drag and magnetic north are omitted so Sable
     * falls back to its own defaults for them.
     */
    public static String physicsJson(AltumSettings settings) {
        var w = settings.world();
        var sable = settings.sable();
        double sea = w.seaLevel();
        double k = -1.0 / sable.scaleHeight();
        double floor = Math.max(w.minY(), sea + Math.log(PEAK) / k);
        double top = w.heightLimit() - TOP_MARGIN;

        JsonArray points = new JsonArray();
        double y = floor;
        double value;
        while (true) {
            value = Math.exp(k * (y - sea));
            points.add(point(y, value, k * value));
            if (y < sea && y + STEP >= sea) y = sea;
            else if (y < top && y + STEP >= top) y = top;
            else if (y >= top) break;
            else y += STEP;
        }
        points.add(point(w.heightLimit(), 0.0, -2.0 * value / (w.heightLimit() - y)));

        JsonObject json = new JsonObject();
        json.addProperty("dimension", DIMENSION);
        json.addProperty("priority", PRIORITY);
        json.addProperty("base_pressure", sable.basePressure());
        json.add("pressure_function", points);
        return json.toString();
    }

    private static JsonObject point(double altitude, double value, double slope) {
        var point = new JsonObject();
        point.addProperty("altitude", altitude);
        point.addProperty("value", value);
        point.addProperty("slope", slope);
        return point;
    }
}
