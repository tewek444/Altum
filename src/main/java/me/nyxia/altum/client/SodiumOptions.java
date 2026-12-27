package me.nyxia.altum.client;

import me.nyxia.altum.Altum;
import me.nyxia.altum.config.AltumPerformance;
import net.caffeinemc.mods.sodium.api.config.ConfigEntryPoint;
import net.caffeinemc.mods.sodium.api.config.structure.ConfigBuilder;

/**
 * Sodium creates this class (see {@code sodium:config_api_user} in neoforge.mods.toml) when it is installed. The page
 * itself is built by {@link SodiumPage}, only when {@code integration.sodium_menu} is on, and any error from a changed
 * Sodium API is caught so the game keeps running without the page.
 */
public final class SodiumOptions implements ConfigEntryPoint {
    @Override
    public void registerConfigLate(ConfigBuilder builder) {
        if (!AltumPerformance.get(AltumPerformance.SODIUM_MENU)) return;
        try {
            SodiumPage.register(builder);
        } catch (Throwable e) {
            Altum.LOGGER.warn("Altum: could not add the page to Sodium's settings (set integration.sodium_menu = false"
                    + " in config/altum-performance.toml to stop trying)", e);
        }
    }
}
