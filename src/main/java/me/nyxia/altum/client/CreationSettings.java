package me.nyxia.altum.client;

import me.nyxia.altum.config.AltumSettings;

/** Implemented by the client-only CreateWorldScreen mixin. */
public interface CreationSettings {
    void altum$apply(AltumSettings settings, String seed);
}
