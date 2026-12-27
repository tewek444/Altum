package me.nyxia.altum;

import com.mojang.logging.LogUtils;
import me.nyxia.altum.block.ModBlocks;
import me.nyxia.altum.data.RuntimePack;
import me.nyxia.altum.data.WorldSettingsStore;
import me.nyxia.altum.datagen.AltumDataGen;
import me.nyxia.altum.registry.ModRegistries;
import me.nyxia.altum.worldgen.AltumChunkGenerator;
import me.nyxia.altum.worldgen.AltumCommands;
import me.nyxia.altum.worldgen.LegacyIndex;
import me.nyxia.altum.worldgen.feature.AltumFeatureTypes;
import me.nyxia.altum.mixin.VillagerTypeAccessor;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import me.nyxia.altum.network.SettingsNetwork;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import org.slf4j.Logger;

@Mod(Altum.MODID)
public final class Altum {
    public static final String MODID = "altum";
    public static final Logger LOGGER = LogUtils.getLogger();

    public Altum(IEventBus modBus, net.neoforged.fml.ModContainer container) {
        container.registerConfig(net.neoforged.fml.config.ModConfig.Type.COMMON, me.nyxia.altum.config.AltumPerformance.SPEC,
                "altum-performance.toml");
        ModRegistries.register(modBus);
        ModBlocks.register(modBus);
        AltumFeatureTypes.register(modBus);
        modBus.addListener(RuntimePack::register);
        modBus.addListener(AltumDataGen::gather);
        modBus.addListener(Altum::commonSetup);
        modBus.addListener(Altum::spawnPlacements);
        modBus.addListener(Altum::signBlockEntities);
        NeoForge.EVENT_BUS.addListener(Altum::toolActions);
        if (net.neoforged.fml.loading.FMLEnvironment.dist.isClient()) me.nyxia.altum.client.AltumClient.register(modBus, container);
        NeoForge.EVENT_BUS.addListener(Altum::levelLoad);
        NeoForge.EVENT_BUS.addListener(Altum::serverStarted);
        // The snow line of this world to each player (falling snow and rain as on the server).
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent event) -> {
            if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player) {
                SettingsNetwork.sync(player);
                net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                        new me.nyxia.altum.worldgen.SnowLine.Payload(me.nyxia.altum.worldgen.SnowLine.start));
            }
        });
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> LegacyIndex.clear());
        NeoForge.EVENT_BUS.addListener(me.nyxia.altum.dev.GenerationBenchmark::tick);
        NeoForge.EVENT_BUS.addListener(me.nyxia.altum.dev.GenerationBenchmark::onChunkLoad);
        NeoForge.EVENT_BUS.addListener(me.nyxia.altum.dev.SiteBenchmark::tick);
        NeoForge.EVENT_BUS.addListener(me.nyxia.altum.voxy.LodGenerator::onServerStarted);
        NeoForge.EVENT_BUS.addListener(me.nyxia.altum.voxy.LodGenerator::onServerStopping);
        NeoForge.EVENT_BUS.addListener(me.nyxia.altum.voxy.LodGenerator::onTick);
        NeoForge.EVENT_BUS.addListener(me.nyxia.altum.voxy.LodGenerator::onLogout);
        NeoForge.EVENT_BUS.addListener(me.nyxia.altum.pregen.Pregenerator::onServerStarted);
        NeoForge.EVENT_BUS.addListener(me.nyxia.altum.pregen.Pregenerator::onServerStopping);
        NeoForge.EVENT_BUS.addListener(me.nyxia.altum.pregen.Pregenerator::onTick);
        modBus.addListener(me.nyxia.altum.network.AltumNetwork::register);
        modBus.addListener(SettingsNetwork::register);
        NeoForge.EVENT_BUS.addListener(SettingsNetwork::tick);
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> SettingsNetwork.clear());
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent event) ->
                SettingsNetwork.forget(event.getEntity().getUUID()));
        modBus.addListener(me.nyxia.altum.integration.LightEngineCompat::enqueue);
        NeoForge.EVENT_BUS.addListener(me.nyxia.altum.worldgen.deferred.DeepFiller::onLoad);
        NeoForge.EVENT_BUS.addListener(me.nyxia.altum.worldgen.deferred.DeepFiller::onTick);
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> me.nyxia.altum.worldgen.deferred.DeepFiller.clear());
        NeoForge.EVENT_BUS.addListener((RegisterCommandsEvent event) -> AltumCommands.register(event.getDispatcher()));
        WorldSettingsStore.ensureGlobalConfig();
    }

    /** Willow signs use the vanilla sign block entities (and so the vanilla sign renderers). */
    private static void signBlockEntities(net.neoforged.neoforge.event.BlockEntityTypeAddBlocksEvent event) {
        event.modify(net.minecraft.world.level.block.entity.BlockEntityType.SIGN, ModBlocks.WILLOW_SIGN.get(), ModBlocks.WILLOW_WALL_SIGN.get());
        event.modify(net.minecraft.world.level.block.entity.BlockEntityType.HANGING_SIGN, ModBlocks.WILLOW_HANGING_SIGN.get(),
                ModBlocks.WILLOW_WALL_HANGING_SIGN.get());
    }

    /** Axe stripping of willow logs and wood. */
    private static void toolActions(net.neoforged.neoforge.event.level.BlockEvent.BlockToolModificationEvent event) {
        if (event.getItemAbility() != net.neoforged.neoforge.common.ItemAbilities.AXE_STRIP) return;
        var state = event.getState();
        net.minecraft.world.level.block.Block stripped = state.is(ModBlocks.WILLOW_LOG.get()) ? ModBlocks.STRIPPED_WILLOW_LOG.get()
                : state.is(ModBlocks.WILLOW_WOOD.get()) ? ModBlocks.STRIPPED_WILLOW_WOOD.get() : null;
        if (stripped != null) {
            event.setFinalState(stripped.defaultBlockState().setValue(net.minecraft.world.level.block.RotatedPillarBlock.AXIS,
                    state.getValue(net.minecraft.world.level.block.RotatedPillarBlock.AXIS)));
            // The bark comes off as an item (for tea and baskets).
            if (!event.isSimulated() && event.getLevel() instanceof net.minecraft.world.level.Level level && !level.isClientSide) {
                net.minecraft.world.level.block.Block.popResourceFromFace(level, event.getPos(), event.getContext().getClickedFace(),
                        new net.minecraft.world.item.ItemStack(me.nyxia.altum.block.Masonry.WILLOW_BARK.get()));
            }
        }
    }

    private static void commonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            // 1.21.1 OctahedralGroup.rotate publishes a lazy EnumMap before filling it.
            // Warm it on the setup thread before parallel jigsaw rotations can read a missing direction.
            for (var rotation : com.mojang.math.OctahedralGroup.values()) {
                rotation.rotate(net.minecraft.core.Direction.UP);
            }
            // Villagers born in Altum biomes wear the same outfits as in their vanilla counterparts.
            var map = VillagerTypeAccessor.altum$byBiome();
            for (var entry : java.util.List.copyOf(map.entrySet())) {
                if (!entry.getKey().location().getNamespace().equals("minecraft")) continue;
                map.put(ResourceKey.create(Registries.BIOME, ModRegistries.id(entry.getKey().location().getPath())), entry.getValue());
            }
            map.put(ResourceKey.create(Registries.BIOME, ModRegistries.id("willow_swamp")), net.minecraft.world.entity.npc.VillagerType.SWAMP);
        });
    }

    public static boolean isAltum(ServerLevel level) {
        return level.getChunkSource().getGenerator() instanceof AltumChunkGenerator;
    }

    private static void levelLoad(LevelEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel level && level.dimension() == Level.OVERWORLD && isAltum(level)) {
            var settings = level.registryAccess().registryOrThrow(ModRegistries.WORLD_SETTINGS).get(ModRegistries.ACTIVE_SETTINGS);
            if (settings != null) LegacyIndex.load(level, settings);
        }
    }

    private static void serverStarted(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        if (!isAltum(server.overworld())) return;
        var settings = server.registryAccess().registryOrThrow(ModRegistries.WORLD_SETTINGS).get(ModRegistries.ACTIVE_SETTINGS);
        if (settings != null) {
            WorldSettingsStore.persist(server.getWorldPath(LevelResource.ROOT), settings);
            me.nyxia.altum.integration.SableCompat.ensurePack(server, settings);
        }
    }

    /**
     * Glow squid normally spawn only 33 blocks or more below the sea, which river tunnels never reach. In the glowing
     * and glowworm tunnels (lush caves and glowing caves away from the sky) they may also spawn in the river water.
     */
    private static void spawnPlacements(net.neoforged.neoforge.event.entity.RegisterSpawnPlacementsEvent event) {
        var lush = me.nyxia.altum.worldgen.RuntimeWorldgen.biomeKey("lush_caves");
        var glowing = me.nyxia.altum.worldgen.RuntimeWorldgen.biomeKey("glowing_caves");
        event.register(net.minecraft.world.entity.EntityType.GLOW_SQUID,
                (type, level, reason, pos, random) -> level.getFluidState(pos).is(net.minecraft.tags.FluidTags.WATER)
                        && !level.canSeeSky(pos) && (level.getBiome(pos).is(lush) || level.getBiome(pos).is(glowing)),
                net.neoforged.neoforge.event.entity.RegisterSpawnPlacementsEvent.Operation.OR);
    }


}
