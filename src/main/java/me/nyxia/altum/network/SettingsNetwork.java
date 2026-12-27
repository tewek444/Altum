package me.nyxia.altum.network;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import io.netty.buffer.ByteBuf;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import me.nyxia.altum.Altum;
import me.nyxia.altum.config.AltumSettings;
import me.nyxia.altum.config.PerformanceOption;
import me.nyxia.altum.data.WorldSettingsStore;
import me.nyxia.altum.registry.ModRegistries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Optional play protocol. Permissions, revision checks and writes always run on the server thread. */
public final class SettingsNetwork {
    private SettingsNetwork() {}

    public static final int SYNC = 0, DENIED = 1, SAVED = 2, STALE = 3, INVALID = 4, FAILED = 5, RESTART = 6;
    private static final StreamCodec<ByteBuf, Map<String, String>> VALUES = ByteBufCodecs.map(
            HashMap::new, ByteBufCodecs.stringUtf8(48), ByteBufCodecs.stringUtf8(256), 16);
    private static final StreamCodec<ByteBuf, String> WORLD = ByteBufCodecs.stringUtf8(20000);

    /** The saved draft can have a higher ceiling than the live world. Only the live limit is irreversible. */
    public record WorldView(String settings, long seed, int activeLimit, boolean pending) {
        static final WorldView EMPTY = new WorldView("", 0, 0, false);
        static final StreamCodec<ByteBuf, WorldView> CODEC = StreamCodec.composite(
                WORLD, WorldView::settings, ByteBufCodecs.VAR_LONG, WorldView::seed,
                ByteBufCodecs.VAR_INT, WorldView::activeLimit, ByteBufCodecs.BOOL, WorldView::pending, WorldView::new);
    }

    /** A player without access receives neither the seed nor the server config. */
    public record Snapshot(long revision, int status, Map<String, String> values, WorldView world) implements CustomPacketPayload {
        public static final Type<Snapshot> TYPE = new Type<>(ModRegistries.id("settings_snapshot"));
        public static final StreamCodec<ByteBuf, Snapshot> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_LONG, Snapshot::revision, ByteBufCodecs.VAR_INT, Snapshot::status,
                VALUES, Snapshot::values, WorldView.CODEC, Snapshot::world, Snapshot::new);
        public Snapshot { values = Map.copyOf(values); }
        @Override public Type<Snapshot> type() { return TYPE; }
    }

    /** One transaction changes either the performance file or the world snapshot. */
    public record Edit(long revision, Map<String, String> values, String world) implements CustomPacketPayload {
        public static final Type<Edit> TYPE = new Type<>(ModRegistries.id("settings_edit"));
        public static final StreamCodec<ByteBuf, Edit> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_LONG, Edit::revision, VALUES, Edit::values, WORLD, Edit::world, Edit::new);
        public Edit { values = Map.copyOf(values); }
        @Override public Type<Edit> type() { return TYPE; }
    }

    public static String encode(AltumSettings settings) {
        String text = AltumSettings.CODEC.encodeStart(JsonOps.INSTANCE, validate(settings)).getOrThrow().toString();
        if (text.length() > 20000) throw new IllegalArgumentException("Settings too large");
        return text;
    }

    public static AltumSettings decode(String text) {
        var json = JsonParser.parseString(text);
        var settings = AltumSettings.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow(IllegalArgumentException::new);
        // Reject lossy coercions (e.g. overflowing integers) and unknown keys in a remote edit.
        if (!AltumSettings.CODEC.encodeStart(JsonOps.INSTANCE, settings).getOrThrow().equals(json))
            throw new IllegalArgumentException("Invalid world settings payload");
        return validate(settings);
    }

    private static AltumSettings validate(AltumSettings settings) {
        settings.validate();
        for (String id : settings.biomes().overrides().keySet()) {
            if (id.length() > 256 || !id.contains(":") || ResourceLocation.tryParse(id) == null)
                throw new IllegalArgumentException("Invalid biome id");
        }
        return settings;
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1").optional();
        registrar.playToClient(Snapshot.TYPE, Snapshot.CODEC, (snapshot, ctx) -> ctx.enqueueWork(() ->
                me.nyxia.altum.client.ClientSettings.receive(snapshot, ctx.connection())));
        registrar.playToServer(Edit.TYPE, Edit.CODEC, (edit, ctx) -> ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer player && !player.hasDisconnected()) handle(player, edit);
        }));
    }

    // One active Minecraft server per JVM. Do not retain a world, connection or registry after shutdown.
    private static final Map<UUID, Long> sent = new HashMap<>();
    private static Map<String, String> values = Map.of();
    private static AltumSettings active;
    private static AltumSettings saved;
    private static String world = "";
    private static long revision;

    public static void clear() {
        sent.clear();
        values = Map.of();
        active = saved = null;
        world = "";
        revision++;
    }

    public static void forget(UUID id) { sent.remove(id); }

    static boolean authorized(boolean owner, boolean op, boolean hasLevel) {
        return owner || (op && hasLevel);
    }

    private static boolean admin(ServerPlayer player) {
        var server = player.serverLevel().getServer();
        var profile = player.getGameProfile();
        return authorized(server.isSingleplayerOwner(profile), server.getPlayerList().getOps().get(profile) != null,
                player.hasPermissions(2));
    }

    private static void refresh(MinecraftServer server, boolean checkDisk) {
        var current = PerformanceOption.serverValues();
        if (!values.equals(current)) {
            values = current;
            revision++;
        }
        if (!checkDisk || !Altum.isAltum(server.overworld())) return;
        active = server.registryAccess().registryOrThrow(ModRegistries.WORLD_SETTINGS).getOrThrow(ModRegistries.ACTIVE_SETTINGS);
        AltumSettings candidate = null;
        String encoded = "";
        try {
            var disk = WorldSettingsStore.readSaved(server.getWorldPath(LevelResource.ROOT), active);
            encoded = encode(disk);
            candidate = disk;
        } catch (RuntimeException error) {
            Altum.LOGGER.error("Cannot open the Altum settings snapshot for editing", error);
        }
        if (!world.equals(encoded)) {
            saved = candidate;
            world = encoded;
            revision++;
        }
    }

    public static void sync(ServerPlayer player) {
        if (!player.connection.hasChannel(Snapshot.TYPE) || !player.connection.hasChannel(Edit.TYPE)) return;
        if (admin(player)) refresh(player.serverLevel().getServer(), true);
        send(player, SYNC);
    }

    public static void tick(ServerTickEvent.Post event) {
        var server = event.getServer();
        if (server.getTickCount() % 20 != 0 || server.getPlayerCount() == 0) return;
        refresh(server, false);
        for (var player : server.getPlayerList().getPlayers()) {
            if (!player.connection.hasChannel(Snapshot.TYPE) || !player.connection.hasChannel(Edit.TYPE)) continue;
            boolean allowed = admin(player);
            long last = sent.getOrDefault(player.getUUID(), -1L);
            if (last == (allowed ? revision : 0)) continue;
            if (allowed && last <= 0) refresh(server, true);
            send(player, SYNC);
        }
    }

    private static void send(ServerPlayer player, int status) {
        if (!player.connection.hasChannel(Snapshot.TYPE)) return;
        boolean allowed = admin(player);
        long version = allowed ? revision : 0;
        sent.put(player.getUUID(), version);
        var view = !allowed || saved == null ? WorldView.EMPTY
                : new WorldView(world, player.serverLevel().getServer().overworld().getSeed(),
                        active.world().heightLimit(), !saved.equals(active));
        var snapshot = allowed ? new Snapshot(version, status, values, view)
                : new Snapshot(0, DENIED, Map.of(), WorldView.EMPTY);
        PacketDistributor.sendToPlayer(player, snapshot);
    }

    private static void handle(ServerPlayer player, Edit edit) {
        if (!admin(player)) {
            send(player, DENIED);
            return;
        }
        var server = player.serverLevel().getServer();
        refresh(server, !edit.world.isEmpty());
        if (edit.revision != revision || sent.getOrDefault(player.getUUID(), -1L) != revision) {
            send(player, STALE);
            return;
        }
        int status;
        try {
            if (edit.world.isEmpty()) {
                if (edit.values.isEmpty()) throw new IllegalArgumentException();
                PerformanceOption.save(edit.values, true);
                status = SAVED;
            } else {
                if (!edit.values.isEmpty() || saved == null || !Altum.isAltum(server.overworld()))
                    throw new IllegalArgumentException();
                var settings = decode(edit.world);
                WorldSettingsStore.saveEdits(server.getWorldPath(LevelResource.ROOT), settings, active);
                status = settings.equals(active) ? SAVED : RESTART;
            }
        } catch (IllegalArgumentException invalid) {
            send(player, INVALID);
            return;
        } catch (IOException | RuntimeException error) {
            Altum.LOGGER.error("Could not save Altum settings", error);
            send(player, FAILED);
            return;
        }
        refresh(server, !edit.world.isEmpty());
        send(player, status);
        for (var other : server.getPlayerList().getPlayers()) {
            if (other != player && admin(other)) send(other, SYNC);
        }
    }
}
