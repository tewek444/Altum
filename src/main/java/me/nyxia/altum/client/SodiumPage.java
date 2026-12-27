package me.nyxia.altum.client;

import java.util.function.IntFunction;
import me.nyxia.altum.Altum;
import me.nyxia.altum.config.AltumPerformance.Shape;
import me.nyxia.altum.config.PerformanceOption;
import net.caffeinemc.mods.sodium.api.config.ConfigState;
import net.caffeinemc.mods.sodium.api.config.StorageEventHandler;
import net.caffeinemc.mods.sodium.api.config.option.OptionImpact;
import net.caffeinemc.mods.sodium.api.config.structure.ConfigBuilder;
import net.caffeinemc.mods.sodium.api.config.structure.OptionBuilder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import static me.nyxia.altum.config.PerformanceOption.*;

/** Personal options are local. Only a host or an authorized operator can apply a server group. */
final class SodiumPage implements StorageEventHandler {
    private ClientSettings.Draft draft;
    private boolean writing;

    static void register(ConfigBuilder builder) {
        new SodiumPage().addTo(builder);
        ClientSettings.refreshAccess = SodiumPage::refreshAccess;
    }

    // Public option builders cache the result of the enabled provider. Refresh just the dependencies
    // when an operator is promoted or demoted with the screen open, without resetting other mods' edits.
    private static void refreshAccess() {
        try {
            var config = net.caffeinemc.mods.sodium.client.config.ConfigManager.CONFIG;
            if (config != null) config.invalidateGlobalRebuildDependents();
        } catch (RuntimeException | LinkageError incompatible) {
            ClientSettings.refreshAccess = () -> {};
            Altum.LOGGER.debug("Automatic Sodium permission refresh unavailable", incompatible);
        }
    }

    private void addTo(ConfigBuilder b) {
        String version = net.neoforged.fml.ModList.get().getModContainerById(Altum.MODID)
                .map(c -> c.getModInfo().getVersion().toString()).orElse("?");
        var personal = b.createOptionGroup().setName(label("group.voxy"))
                .addOption(option(b, VOXY_RECEIVE))
                .addOption(b.createExternalButtonOption(id("editor"))
                        .setName(label("editor")).setTooltip(label("editor.tooltip"))
                        .setScreenConsumer(parent -> net.minecraft.client.Minecraft.getInstance()
                                .setScreen(new AltumConfigScreen(parent))));
        var generation = b.createOptionGroup().setName(label("group.generation"))
                .addOption(option(b, FAST_GENERATION))
                .addOption(option(b, DEFERRED_CAVES))
                .addOption(option(b, DEFERRED_MARGIN));
        var horizon = b.createOptionGroup().setName(label("group.voxy_host"))
                .addOption(option(b, VOXY_ENABLED))
                .addOption(option(b, VOXY_GENERATE))
                .addOption(option(b, VOXY_RADIUS))
                .addOption(option(b, VOXY_SHAPE))
                .addOption(option(b, VOXY_THREADS))
                .addOption(option(b, VOXY_FEATURES));

        b.registerModOptions(Altum.MODID, "Altum", version)
                .addPage(b.createOptionPage().setName(label("page"))
                        .addOptionGroup(personal).addOptionGroup(generation).addOptionGroup(horizon));
    }

    private static ResourceLocation id(String key) { return ResourceLocation.fromNamespaceAndPath(Altum.MODID, key); }
    private static Component label(String key) { return Component.translatable("altum.options." + key); }

    private static Component help(PerformanceOption key) {
        var hint = label(key.id + ".tooltip");
        if (key.personal()) return hint;
        String scope = !ClientSettings.connected() ? "local" : ClientSettings.allowed() ? "server" : "denied";
        return hint.copy().append("\n\n").append(Component.translatable("altum.editor." + scope));
    }

    private static boolean enabled(PerformanceOption key, ConfigState state) {
        if (key.personal()) return true;
        if (!ClientSettings.canEditHost()) return false;
        return switch (key) {
            case DEFERRED_MARGIN -> state.readBooleanOption(id(DEFERRED_CAVES.id));
            case VOXY_GENERATE, VOXY_RADIUS, VOXY_SHAPE -> state.readBooleanOption(id(VOXY_ENABLED.id));
            case VOXY_THREADS, VOXY_FEATURES -> state.readBooleanOption(id(VOXY_ENABLED.id))
                    && state.readBooleanOption(id(VOXY_GENERATE.id));
            default -> true;
        };
    }

    private static ResourceLocation[] dependencies(PerformanceOption key) {
        var result = new java.util.ArrayList<ResourceLocation>();
        result.add(ConfigState.UPDATE_ON_REBUILD);
        result.add(ConfigState.UPDATE_ON_APPLY);
        if (key == DEFERRED_MARGIN) result.add(id(DEFERRED_CAVES.id));
        if (key.group == Group.HORIZON && key != VOXY_ENABLED) result.add(id(VOXY_ENABLED.id));
        if (key == VOXY_THREADS || key == VOXY_FEATURES) result.add(id(VOXY_GENERATE.id));
        return result.toArray(ResourceLocation[]::new);
    }

    private OptionBuilder option(ConfigBuilder b, PerformanceOption key) {
        if (key.flag()) {
            return b.createBooleanOption(id(key.id)).setName(label(key.id)).setTooltip(v -> help(key))
                    .setImpact(key == FAST_GENERATION || key == DEFERRED_CAVES ? OptionImpact.HIGH : OptionImpact.MEDIUM)
                    .setDefaultValue(Boolean.parseBoolean(key.initial())).setStorageHandler(this)
                    .setBinding(v -> stage(key, v), () -> Boolean.parseBoolean(read(key)))
                    .setEnabledProvider(s -> enabled(key, s), dependencies(key));
        }
        if (key == VOXY_SHAPE) {
            return b.createEnumOption(id(key.id), Shape.class).setName(label(key.id)).setTooltip(v -> help(key))
                    .setImpact(OptionImpact.LOW).setElementNameProvider(s -> Component.translatable(
                            s == Shape.CIRCLE ? "altum.shape.circle" : "altum.shape.square"))
                    .setDefaultValue(Shape.valueOf(key.initial())).setStorageHandler(this)
                    .setBinding(v -> stage(key, v), () -> Shape.valueOf(read(key)))
                    .setEnabledProvider(s -> enabled(key, s), dependencies(key));
        }
        IntFunction<Component> format = switch (key) {
            case VOXY_RADIUS -> v -> Component.translatable("altum.unit.chunks", v);
            case DEFERRED_MARGIN -> v -> Component.translatable("altum.unit.blocks", v);
            default -> v -> v == 0 ? Component.translatable("altum.unit.auto") : Component.literal(Integer.toString(v));
        };
        // Preserve the host's exact values, including non-multiple radii and more CPU cores than this client.
        return b.createIntegerOption(id(key.id)).setName(label(key.id)).setTooltip(v -> help(key))
                .setImpact(OptionImpact.MEDIUM).setRange(key.min, key.max, 1).setValueFormatter(format::apply)
                .setDefaultValue(Integer.parseInt(key.initial())).setStorageHandler(this)
                .setBinding(v -> stage(key, v), () -> Integer.parseInt(read(key)))
                .setEnabledProvider(s -> enabled(key, s), dependencies(key));
    }

    private String read(PerformanceOption key) {
        if (!writing) draft = new ClientSettings.Draft();
        return ClientSettings.value(key);
    }

    private void stage(PerformanceOption key, Object value) {
        if (draft == null) draft = new ClientSettings.Draft();
        writing = true;
        draft.set(key, value);
    }

    @Override public void afterSave() {
        try {
            if (writing) draft.apply();
        } catch (RuntimeException error) {
            Altum.LOGGER.warn("Could not apply Altum options", error);
            ClientSettings.notice(draft != null && !draft.valid() ? "stale" : "failed");
        } finally {
            writing = false;
            draft = null;
        }
    }
}
