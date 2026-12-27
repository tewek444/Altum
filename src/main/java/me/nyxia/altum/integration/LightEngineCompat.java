package me.nyxia.altum.integration;

import java.util.Map;
import net.neoforged.fml.InterModComms;
import net.neoforged.fml.ModList;
import net.neoforged.fml.event.lifecycle.InterModEnqueueEvent;

/**
 * Light Engine (an optional mod, no compile dependency): tells it the radius and colour of Altum's light sources
 * through its IMC message {@code register_light}. Light Engine reads it on both sides, so client and server agree; the
 * player's own Light Engine config still wins. Radii follow Light Engine's preset (about 1.5 times the vanilla level).
 */
public final class LightEngineCompat {
    private LightEngineCompat() {}

    private static final String LIGHT_ENGINE = "lightengine";

    /** Block, radius (0-255), colour. */
    private static final Object[][] LIGHTS = {
            // Burning cattail fluff: a soft, warm flame.
            {"altum:cattail_torch", 22, "#FDB176"},
            // Glowworms of the glowing caves (and in a jar): the blue-green of New Zealand's glowworm caves. A jar of them
            // is a faint light, not a lamp.
            {"altum:glowworm_jar", 5, "#78E6FF"},
            {"altum:glowworms", 8, "#5AD2FF"},
            {"altum:glowing_threads", 5, "#8CF0FF"},
            // A lantern of glowworms: a dim blue lamp; a rope of glowing threads: a hanging strip of light.
            {"altum:glowworm_lantern", 12, "#78E6FF"},
            {"altum:glowing_rope", 9, "#8CF0FF"},
    };

    public static void enqueue(InterModEnqueueEvent event) {
        if (!ModList.get().isLoaded(LIGHT_ENGINE)) return;
        for (Object[] light : LIGHTS) {
            InterModComms.sendTo(LIGHT_ENGINE, "register_light", () -> Map.of(
                    "block", light[0], "radius", light[1], "color", light[2]));
        }
    }
}
