package me.nyxia.altum.registry;

import com.mojang.serialization.MapCodec;
import java.util.function.Supplier;
import me.nyxia.altum.Altum;
import me.nyxia.altum.config.AltumSettings;
import me.nyxia.altum.worldgen.AltumBiomeSource;
import me.nyxia.altum.worldgen.AltumChunkGenerator;
import me.nyxia.altum.worldgen.AltumDensity;
import me.nyxia.altum.worldgen.GenerationStamp;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DataPackRegistryEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/** Worldgen codecs, the per-world settings registry and chunk attachments. */
public final class ModRegistries {
    private ModRegistries() {}

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(Altum.MODID, path);
    }

    /** Data-pack registry holding the settings a world was generated with (entry {@code altum:active}). */
    public static final ResourceKey<Registry<AltumSettings>> WORLD_SETTINGS = ResourceKey.createRegistryKey(id("world_settings"));
    public static final ResourceKey<AltumSettings> ACTIVE_SETTINGS = ResourceKey.create(WORLD_SETTINGS, id("active"));

    private static final DeferredRegister<MapCodec<? extends DensityFunction>> DENSITY_FUNCTIONS =
            DeferredRegister.create(Registries.DENSITY_FUNCTION_TYPE, Altum.MODID);
    private static final DeferredRegister<MapCodec<? extends BiomeSource>> BIOME_SOURCES =
            DeferredRegister.create(Registries.BIOME_SOURCE, Altum.MODID);
    private static final DeferredRegister<MapCodec<? extends ChunkGenerator>> CHUNK_GENERATORS =
            DeferredRegister.create(Registries.CHUNK_GENERATOR, Altum.MODID);
    private static final DeferredRegister<AttachmentType<?>> ATTACHMENTS =
            DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, Altum.MODID);

    static {
        DENSITY_FUNCTIONS.register("terrain", () -> AltumDensity.MAP_CODEC);
        BIOME_SOURCES.register("altum", () -> AltumBiomeSource.CODEC);
        CHUNK_GENERATORS.register("altum", () -> AltumChunkGenerator.CODEC);
    }

    public static final Supplier<AttachmentType<GenerationStamp>> GENERATION_STAMP = ATTACHMENTS.register("generation",
            () -> AttachmentType.builder(() -> GenerationStamp.NONE).serialize(GenerationStamp.CODEC, s -> s != GenerationStamp.NONE).build());
    public static final Supplier<AttachmentType<me.nyxia.altum.worldgen.deferred.DeferState>> DEFER_STATE = ATTACHMENTS.register("defer",
            () -> AttachmentType.builder(() -> me.nyxia.altum.worldgen.deferred.DeferState.NONE)
                    .serialize(me.nyxia.altum.worldgen.deferred.DeferState.CODEC, s -> s.deferred()).build());

    public static void register(IEventBus modBus) {
        DENSITY_FUNCTIONS.register(modBus);
        BIOME_SOURCES.register(modBus);
        CHUNK_GENERATORS.register(modBus);
        ATTACHMENTS.register(modBus);
        modBus.addListener(DataPackRegistryEvent.NewRegistry.class,
                event -> event.dataPackRegistry(WORLD_SETTINGS, AltumSettings.CODEC));
    }
}
