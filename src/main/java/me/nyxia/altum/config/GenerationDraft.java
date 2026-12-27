package me.nyxia.altum.config;

import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import me.nyxia.altum.worldgen.BiomeCatalog;

/** An edit buffer separate from the running world. Empty and unfinished numeric input is
 * allowed while typing, but never passed to the preview or to a save. */
public final class GenerationDraft {
    public static final List<String> GROUPS = List.of("world", "terrain", "climate", "biomes", "rivers", "lakes",
            "oceans", "archipelagos", "compatibility", "sable");
    public static final class InvalidNumber extends IllegalArgumentException {
        public final Field field;
        private InvalidNumber(Field field) {
            super(field.path());
            this.field = field;
        }
    }

    public record Field(String group, String key, String initial, double min, double max, double step) {
        public String path() { return group + "." + key; }
        public boolean flag() { return step == 0; }
        public boolean whole() { return step >= 1; }
        public String label() { return group.startsWith("altum:") ? "biomes." + key : path(); }

        public String adjust(String text, int direction) {
            double value;
            try { value = Double.parseDouble(text); }
            catch (NumberFormatException invalid) { value = Double.parseDouble(initial); }
            if (!Double.isFinite(value)) value = Double.parseDouble(initial);
            return BigDecimal.valueOf(value).add(BigDecimal.valueOf(step).multiply(BigDecimal.valueOf(direction)))
                    .max(BigDecimal.valueOf(min)).min(BigDecimal.valueOf(max)).stripTrailingZeros().toPlainString();
        }

        public Number number(String text) {
            try {
                double d = Double.parseDouble(text);
                if (!Double.isFinite(d) || d < min || d > max || (whole() && d != Math.rint(d))) throw new NumberFormatException();
                if (whole()) return (int) d;
                return d;
            } catch (NumberFormatException error) {
                throw new InvalidNumber(this);
            }
        }
    }

    private static JsonObject json(AltumSettings settings) {
        return AltumSettings.CODEC.encodeStart(JsonOps.INSTANCE, settings).getOrThrow().getAsJsonObject();
    }

    private static final JsonObject DEFAULTS = json(AltumSettings.DEFAULT);
    private final JsonObject original;
    private final Map<String, List<Field>> groups = new LinkedHashMap<>();
    private final Map<String, String> edits = new LinkedHashMap<>();

    public GenerationDraft(AltumSettings settings) {
        original = json(settings);
        for (String group : GROUPS) {
            var fields = new ArrayList<Field>();
            // Codec map iteration order can vary between launches. Keep the TOML order in the editor.
            for (String key : SettingsToml.KNOWN.get(group)) {
                if (key.equals("overrides")) continue;
                var entry = DEFAULTS.getAsJsonObject(group).getAsJsonPrimitive(key);
                String value = entry.getAsString();
                fields.add(entry.isBoolean() ? new Field(group, key, value, 0, 0, 0) : numeric(group, key, value));
            }
            groups.put(group, List.copyOf(fields));
        }
        for (var entry : BiomeCatalog.ENTRIES) {
            String id = entry.id();
            groups.put(id, List.of(new Field(id, "enabled", "true", 0, 0, 0),
                    new Field(id, "size", Double.toString(entry.size()), 0.1, 10, 0.1),
                    new Field(id, "weight", Integer.toString(entry.weight()), 0, 10000, 1)));
        }
    }

    private static Field numeric(String group, String key, String value) {
        return switch (group + "." + key) {
            case "world.min_y", "world.height", "world.height_limit" -> new Field(group, key, value, -2032, 2032, 16);
            case "world.sea_level", "terrain.snow_line" -> new Field(group, key, value, -2032, 2032, 1);
            case "biomes.global_size_multiplier" -> new Field(group, key, value, 0.1, 100, 0.1);
            case "terrain.mountains", "terrain.roughness", "climate.biome_edge" -> new Field(group, key, value, 0, 2, 0.05);
            case "terrain.relief" -> new Field(group, key, value, 0.2, 2, 0.05);
            case "terrain.valley_width" -> new Field(group, key, value, 0.5, 3, 0.05);
            case "terrain.plateaus", "terrain.biome_shapes", "climate.rain_shadow", "climate.coastal_moisture",
                    "climate.latitude", "rivers.width_variation" -> new Field(group, key, value, 0, 1, 0.05);
            case "rivers.min_width", "rivers.max_width" -> new Field(group, key, value, 4, 1024, 1);
            case "rivers.frequency" -> new Field(group, key, value, 0.2, 3, 0.05);
            case "lakes.min_radius", "lakes.max_radius" -> new Field(group, key, value, 8, 4096, 1);
            case "lakes.max_depth" -> new Field(group, key, value, 2, Integer.MAX_VALUE, 1);
            case "oceans.max_depth" -> new Field(group, key, value, 8, Integer.MAX_VALUE, 1);
            case "oceans.coverage" -> new Field(group, key, value, 0, 0.95, 0.05);
            case "archipelagos.min_island_radius", "archipelagos.max_island_radius" -> new Field(group, key, value, 8, 8192, 1);
            case "compatibility.blending_distance" -> new Field(group, key, value, 0, 1024, 1);
            case "sable.base_pressure" -> new Field(group, key, value, 0.1, 4.0, 0.05);
            case "sable.scale_height" -> new Field(group, key, value, 50, 2000, 10);
            default -> throw new IllegalArgumentException("Unregistered generation control " + group + "." + key);
        };
    }

    public List<Field> fields(String group) { return groups.get(group); }
    public boolean changed() { return !edits.isEmpty(); }

    private static JsonObject overrides(JsonObject root) {
        var biomes = root.getAsJsonObject("biomes");
        if (!biomes.has("overrides")) biomes.add("overrides", new JsonObject());
        return biomes.getAsJsonObject("overrides");
    }

    private String previous(Field field) {
        var section = field.group.startsWith("altum:") ? overrides(original).getAsJsonObject(field.group)
                : original.getAsJsonObject(field.group);
        return section != null && section.has(field.key) ? section.get(field.key).getAsString() : field.initial;
    }

    public String get(Field field) { return edits.getOrDefault(field.path(), previous(field)); }
    public void put(Field field, String value) {
        if (value.equals(previous(field))) edits.remove(field.path());
        else edits.put(field.path(), value);
    }

    public AltumSettings build() {
        var data = original.deepCopy();
        for (var group : groups.values()) {
            for (var field : group) {
                String text = edits.get(field.path());
                if (text == null) continue;
                JsonObject section;
                if (field.group.startsWith("altum:")) {
                    var all = overrides(data);
                    if (!all.has(field.group)) all.add(field.group, new JsonObject());
                    section = all.getAsJsonObject(field.group);
                    if (text.equals(field.initial)) {
                        section.remove(field.key);
                        if (section.size() == 0) all.remove(field.group);
                        continue;
                    }
                } else section = data.getAsJsonObject(field.group);
                if (field.flag()) {
                    if (!"true".equals(text) && !"false".equals(text)) throw new IllegalArgumentException(field.label());
                    section.addProperty(field.key, Boolean.parseBoolean(text));
                } else section.addProperty(field.key, field.number(text));
            }
        }
        return AltumSettings.CODEC.parse(JsonOps.INSTANCE, data).getOrThrow().validate();
    }
}
