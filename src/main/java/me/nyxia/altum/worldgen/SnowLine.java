package me.nyxia.altum.worldgen;

import me.nyxia.altum.config.AltumSettings;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Where vanilla's cooling with height begins ({@code Biome.getHeightAdjustedTemperature}, see BiomeTemperatureMixin).
 * Vanilla starts at Y 80, which in a world with its sea at 304 froze every cool biome near the water; Altum starts
 * it so that a temperate biome (0.8) freezes at the world's snow line. Set by the server's world settings and sent to
 * the players, so falling snow and rain look the same on both sides.
 */
public final class SnowLine {
    private SnowLine() {}

    public static final int VANILLA = 80;

    /** Y from which biomes cool with height. */
    public static volatile int start = VANILLA;

    /** The start for the settings of a world. */
    public static int startFor(AltumSettings.Terrain terrain) {
        // Vanilla cools by 0.05 per 40 blocks: a temperate 0.8 reaches the freezing 0.15 after 520 blocks.
        return terrain.snowLine() - 520;
    }

    /** Server to client: the start of cooling with height in this world. */
    public record Payload(int start) implements CustomPacketPayload {
        public static final Type<Payload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("altum", "snow_line"));
        public static final StreamCodec<net.minecraft.network.FriendlyByteBuf, Payload> CODEC =
                ByteBufCodecs.VAR_INT.map(Payload::new, Payload::start).cast();

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
}
