package me.nyxia.altum.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.datafixers.util.Pair;
import java.nio.file.Path;
import java.util.Optional;
import java.util.function.Consumer;
import javax.annotation.Nullable;
import me.nyxia.altum.client.CreationSettings;
import me.nyxia.altum.config.AltumSettings;
import me.nyxia.altum.data.RuntimePack;
import me.nyxia.altum.data.WorldSettingsStore;
import me.nyxia.altum.registry.ModRegistries;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.world.level.WorldDataConfiguration;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(CreateWorldScreen.class)
public abstract class CreateWorldScreenMixin implements CreationSettings {
    @Shadow public abstract WorldCreationUiState getUiState();
    @Shadow @Nullable private Pair<Path, PackRepository> getDataPackSelectionSettings(WorldDataConfiguration config) { throw new AssertionError(); }
    @Shadow private void applyNewPackConfig(PackRepository packs, WorldDataConfiguration config,
                                                       Consumer<WorldDataConfiguration> onFailure) { throw new AssertionError(); }
    @Unique private AltumSettings altum$draft;

    /** Reload the selected packs with this screen's overrides. The existing screen owns its
     * temporary directory, feature flags, game rules and world options throughout the reload. */
    @Override public void altum$apply(AltumSettings settings, String seed) {
        var ui = getUiState();
        var config = ui.getSettings().dataConfiguration();
        var selected = getDataPackSelectionSettings(config);
        if (selected == null) return;
        ui.setSeed(seed);
        // Vanilla's seed box lives across screen changes and has no model-to-widget listener.
        for (var widget : ((CreateWorldScreen) (Object) this).children()) {
            if (widget instanceof net.minecraft.client.gui.components.EditBox box
                    && box.getMessage().equals(net.minecraft.network.chat.Component.translatable("selectWorld.enterSeed")))
                box.setValue(seed);
        }
        altum$draft = settings;
        try {
            applyNewPackConfig(selected.getSecond(), config,
                    ignored -> Minecraft.getInstance().setScreen((CreateWorldScreen) (Object) this));
        } finally {
            altum$draft = null;
        }
    }

    /**
     * Writes the Sable physics data pack into the fresh save before its data packs are loaded for the first
     * time. Only saves whose selected Overworld is Altum get the pack; all other presets pass through.
     */
    @WrapMethod(method = "createNewWorldDirectory")
    private Optional<net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess> altum$sablePack(
            Operation<Optional<net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess>> original) {
        var context = getUiState().getSettings();
        if (!(context.selectedDimensions().overworld() instanceof me.nyxia.altum.worldgen.AltumChunkGenerator))
            return original.call();
        AltumSettings settings = context.worldgenLoadContext().registryOrThrow(ModRegistries.WORLD_SETTINGS)
                .get(ModRegistries.ACTIVE_SETTINGS);
        if (settings == null) settings = WorldSettingsStore.global();
        AltumSettings draft = settings;
        return me.nyxia.altum.integration.SableCompat.duringCreation(draft, original::call);
    }

    // Applying other packs after customizing must keep this world's settings, too.
    @WrapMethod(method = "applyNewPackConfig")
    private void altum$reload(PackRepository packs, WorldDataConfiguration config,
                                  Consumer<WorldDataConfiguration> onFailure, Operation<Void> original) {
        var settings = altum$draft;
        if (settings == null) {
            var registry = getUiState().getSettings().worldgenLoadContext().registry(ModRegistries.WORLD_SETTINGS);
            settings = registry.map(r -> r.get(ModRegistries.ACTIVE_SETTINGS)).orElse(null);
        }
        if (settings == null) original.call(packs, config, onFailure);
        else RuntimePack.duringCreation(settings, () -> original.call(packs, config, onFailure));
    }
}
