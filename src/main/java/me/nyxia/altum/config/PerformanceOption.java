package me.nyxia.altum.config;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import me.nyxia.altum.worldgen.deferred.DeferredDepth;
import net.neoforged.neoforge.common.ModConfigSpec;

/** The complete allowlist for the editor and Sodium. Only the server subset may cross the wire. */
public enum PerformanceOption {
    VOXY_RECEIVE(Group.CLIENT, AltumPerformance.VOXY_RECEIVE),
    SODIUM_MENU(Group.CLIENT, AltumPerformance.SODIUM_MENU),
    FAST_GENERATION(Group.GENERATION, AltumPerformance.FAST_GENERATION),
    DEFERRED_CAVES(Group.GENERATION, AltumPerformance.DEFERRED_CAVES),
    DEFERRED_MARGIN(Group.GENERATION, AltumPerformance.DEFERRED_MARGIN, 32, 256),
    DEFERRED_CAVES_BLOCK(Group.GENERATION, AltumPerformance.DEFERRED_CAVES_BLOCK),
    VOXY_ENABLED(Group.HORIZON, AltumPerformance.VOXY_ENABLED),
    VOXY_GENERATE(Group.HORIZON, AltumPerformance.VOXY_GENERATE),
    VOXY_RADIUS(Group.HORIZON, AltumPerformance.VOXY_RADIUS, 16, 2048),
    VOXY_SHAPE(Group.HORIZON, AltumPerformance.VOXY_SHAPE),
    VOXY_THREADS(Group.HORIZON, AltumPerformance.VOXY_THREADS, 0, 64),
    VOXY_FEATURES(Group.HORIZON, AltumPerformance.VOXY_FEATURES);

    public enum Group { CLIENT, GENERATION, HORIZON }
    public final Group group;
    public final String id;
    public final int min;
    public final int max;
    private final ModConfigSpec.ConfigValue<?> value;

    PerformanceOption(Group group, ModConfigSpec.ConfigValue<?> value) {
        this(group, value, 0, 0);
    }

    PerformanceOption(Group group, ModConfigSpec.ConfigValue<?> value, int min, int max) {
        this.group = group;
        this.id = name().toLowerCase(Locale.ROOT);
        this.value = value;
        this.min = min;
        this.max = max;
    }

    public boolean personal() { return group == Group.CLIENT; }
    public String local() {
        String text = AltumPerformance.get(value).toString();
        if (this != DEFERRED_CAVES_BLOCK) return text;
        // Never send an oversized, hand-edited TOML value in an operator snapshot.
        text = text.trim();
        return DeferredDepth.validPlaceholder(text) ? text : initial();
    }
    public String initial() { return value.getDefault().toString(); }
    public boolean flag() { return value instanceof ModConfigSpec.BooleanValue; }
    public boolean integer() { return value instanceof ModConfigSpec.IntValue; }

    /** Reject invalid values, including malformed booleans. Never clamp a remote request into a different edit. */
    public Object parse(String text) {
        if (integer()) {
            int number = Integer.parseInt(text);
            if (number >= min && number <= max) return number;
        } else if (flag()) {
            if ("true".equals(text)) return true;
            if ("false".equals(text)) return false;
        } else if (this == VOXY_SHAPE) {
            return AltumPerformance.Shape.valueOf(text);
        } else if (this == DEFERRED_CAVES_BLOCK && text.length() <= 256 && DeferredDepth.validPlaceholder(text)) {
            return text;
        }
        throw new IllegalArgumentException(id);
    }

    public static Map<String, String> serverValues() {
        Map<String, String> result = new LinkedHashMap<>();
        for (var option : values()) if (!option.personal()) result.put(option.id, option.local());
        return Map.copyOf(result);
    }

    /** Decode every entry before changing a single config value. */
    public static Map<PerformanceOption, Object> decode(Map<String, String> patch, boolean fromNetwork) {
        var parsed = new LinkedHashMap<PerformanceOption, Object>();
        patch.forEach((key, text) -> {
            var option = valueOf(key.toUpperCase(Locale.ROOT));
            if (!key.equals(option.id) || (fromNetwork && option.personal())) throw new IllegalArgumentException(key);
            parsed.put(option, option.parse(text));
        });
        return parsed;
    }

    @SuppressWarnings("unchecked")
    private void setParsed(Object parsed) {
        ((ModConfigSpec.ConfigValue<Object>) value).set(parsed);
    }

    public static void save(Map<String, String> patch, boolean fromNetwork) {
        var parsed = decode(patch, fromNetwork);
        if (parsed.isEmpty()) return;
        var before = new LinkedHashMap<PerformanceOption, Object>();
        parsed.keySet().forEach(key -> before.put(key, AltumPerformance.get(key.value)));
        try {
            parsed.forEach(PerformanceOption::setParsed);
            AltumPerformance.SPEC.save();
        } catch (RuntimeException error) {
            before.forEach(PerformanceOption::setParsed);
            throw error;
        }
    }
}
