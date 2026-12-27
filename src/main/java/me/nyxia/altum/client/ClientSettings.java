package me.nyxia.altum.client;

import java.util.LinkedHashMap;
import java.util.Map;
import me.nyxia.altum.config.AltumSettings;
import me.nyxia.altum.config.PerformanceOption;
import me.nyxia.altum.network.SettingsNetwork;
import me.nyxia.altum.network.SettingsNetwork.Snapshot;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

/** A read-only view of the current host. Remote values never enter the client's ModConfigSpec. */
public final class ClientSettings {
    private ClientSettings() {}

    private static Snapshot snapshot;
    // The Sodium page registers this only when installed. Keep all references to optional classes on that page.
    static Runnable refreshAccess = () -> {};

    public static void clear() {
        snapshot = null;
    }

    public static void receive(Snapshot message, Connection source) {
        var mc = Minecraft.getInstance();
        if (mc.getConnection() == null || mc.getConnection().getConnection() != source) return;
        boolean previous = allowed();
        boolean revoked = previous && message.status() == SettingsNetwork.DENIED;
        snapshot = message;
        if (allowed() != previous) refreshAccess.run();
        String feedback = switch (message.status()) {
            case SettingsNetwork.DENIED -> revoked ? "denied" : null;
            case SettingsNetwork.INVALID -> "invalid";
            case SettingsNetwork.FAILED -> "failed";
            case SettingsNetwork.STALE -> "stale";
            case SettingsNetwork.SAVED -> "saved";
            case SettingsNetwork.RESTART -> "restart";
            default -> null;
        };
        if (feedback != null) notice(feedback);
    }

    public static void notice(String key) {
        var mc = Minecraft.getInstance();
        var text = Component.translatable("altum.editor." + key);
        if (mc.player != null) mc.player.displayClientMessage(text, false);
        mc.gui.setOverlayMessage(text, false);
    }

    public static boolean connected() {
        var mc = Minecraft.getInstance();
        return mc.getConnection() != null || mc.level != null;
    }

    public static boolean allowed() {
        return snapshot != null && snapshot.revision() > 0;
    }

    public static boolean canEditHost() { return !connected() || allowed(); }
    public static boolean hasWorld() { return allowed() && !snapshot.world().settings().isEmpty(); }
    public static boolean pending() { return hasWorld() && snapshot.world().pending(); }
    public static long seed() { return hasWorld() ? snapshot.world().seed() : 0; }
    public static int activeLimit() { return hasWorld() ? snapshot.world().activeLimit() : 0; }
    public static long version() { return !connected() ? -1 : allowed() ? snapshot.revision() : 0; }

    public static AltumSettings world() {
        if (!hasWorld()) throw new IllegalStateException("No active Altum snapshot");
        return SettingsNetwork.decode(snapshot.world().settings());
    }

    public static String value(PerformanceOption option) {
        if (option.personal() || !connected()) return option.local();
        return allowed() ? snapshot.values().getOrDefault(option.id, option.initial()) : option.initial();
    }

    /** A draft is scoped to the screen that opened it, including its connection and server revision. */
    public static final class Draft {
        private final long version = version();
        private final Connection owner = connection();
        private final Map<String, String> local = new LinkedHashMap<>();
        private final Map<String, String> remote = new LinkedHashMap<>();

        private static Connection connection() {
            var listener = Minecraft.getInstance().getConnection();
            return listener == null ? null : listener.getConnection();
        }

        public void set(PerformanceOption option, Object value) {
            var patch = option.personal() || version < 0 ? local : remote;
            patch.put(option.id, value.toString());
        }

        public boolean valid() {
            return connection() == owner && version == ClientSettings.version();
        }

        public void apply() {
            if (!valid() && (!remote.isEmpty() || version < 0)) throw new IllegalStateException("Stale settings");
            if (!remote.isEmpty()) PerformanceOption.decode(remote, true);
            if (!local.isEmpty()) PerformanceOption.save(local, false);
            if (!remote.isEmpty()) submit(new SettingsNetwork.Edit(version, remote, ""));
        }

        public void saveWorld(AltumSettings settings) {
            if (!valid() || !hasWorld()) throw new IllegalStateException("Stale world");
            submit(new SettingsNetwork.Edit(version, Map.of(), SettingsNetwork.encode(settings)));
        }

        private void submit(SettingsNetwork.Edit edit) {
            var listener = Minecraft.getInstance().getConnection();
            if (listener == null || !allowed() || !listener.hasChannel(SettingsNetwork.Edit.TYPE))
                throw new IllegalStateException("Server does not accept settings");
            PacketDistributor.sendToServer(edit);
        }
    }
}
