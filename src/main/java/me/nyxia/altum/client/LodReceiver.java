package me.nyxia.altum.client;

import java.util.concurrent.atomic.AtomicLong;
import me.nyxia.altum.config.AltumPerformance;
import me.nyxia.altum.voxy.LodPayloads;
import me.nyxia.altum.voxy.VoxyBridge;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Client side of the LOD service: says hello to an Altum server when Voxy is installed, and hands the sections it
 * sends to Voxy for the current dimension.
 */
public final class LodReceiver {
    private LodReceiver() {}

    private static final AtomicLong RECEIVED = new AtomicLong();
    private static final java.util.concurrent.ExecutorService WORKER = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Altum LOD light");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private static final long[] HISTORY = new long[6];
    private static long lastSample;
    private static boolean subscribed;
    private static int check;

    public static void onLogin(ClientPlayerNetworkEvent.LoggingIn event) {
        RECEIVED.set(0);
        java.util.Arrays.fill(HISTORY, 0);
        subscribed = false;
        check = 0;
    }

    public static void onTick(net.neoforged.neoforge.client.event.ClientTickEvent.Post event) {
        if (check++ % 20 != 0) return;
        var mc = Minecraft.getInstance();
        var connection = mc.getConnection();
        if (subscribed) {
            if (!AltumPerformance.get(AltumPerformance.VOXY_RECEIVE)) {
                if (connection != null && connection.hasChannel(LodPayloads.Hello.TYPE))
                    PacketDistributor.sendToServer(new LodPayloads.Hello(0));
                subscribed = false;
            }
            return;
        }
        if (mc.level == null || connection == null || !connection.hasChannel(LodPayloads.Receipt.TYPE)
                || !connection.hasChannel(LodPayloads.Hello.TYPE) || !AltumPerformance.get(AltumPerformance.VOXY_RECEIVE)
                || !VoxyBridge.ready(mc.level)) return;
        PacketDistributor.sendToServer(new LodPayloads.Hello(LodPayloads.Hello.PROTOCOL));
        subscribed = true;
    }

    public static void receive(LodPayloads.Chunk payload) {
        var mc = Minecraft.getInstance();
        var connection = mc.getConnection();
        if (connection == null) return;
        var level = mc.level;
        Object world = level != null && level.dimension().location().equals(payload.dimension())
                && AltumPerformance.get(AltumPerformance.VOXY_RECEIVE) ? VoxyBridge.world(level) : null;
        WORKER.execute(() -> {
            boolean ok = false;
            try {
                if (world == null) return;
                var light = me.nyxia.altum.voxy.SkyLight.compute(payload.sections());
                for (LodPayloads.Section s : payload.sections()) {
                    if (!VoxyBridge.ingest(world, s.section(), payload.x(), s.y(), payload.z(), null, light.get(s.y()))) return;
                }
                ok = true;
            } finally {
                boolean accepted = ok;
                mc.execute(() -> {
                    if (connection != mc.getConnection()) return;
                    if (accepted) RECEIVED.incrementAndGet();
                    PacketDistributor.sendToServer(new LodPayloads.Receipt(
                            net.minecraft.world.level.ChunkPos.asLong(payload.x(), payload.z()), accepted));
                });
            }
        });
    }

    /** Chunks received this session, and per second over the last seconds (for F3). */
    static long received() {
        return RECEIVED.get();
    }

    static double perSecond() {
        long now = System.currentTimeMillis();
        if (now - lastSample >= 1000) {
            lastSample = now;
            System.arraycopy(HISTORY, 0, HISTORY, 1, HISTORY.length - 1);
            HISTORY[0] = RECEIVED.get();
        }
        return (HISTORY[0] - HISTORY[HISTORY.length - 1]) / (double) (HISTORY.length - 1);
    }
}
