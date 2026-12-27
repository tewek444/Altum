package me.nyxia.altum.worldgen;

import java.util.function.Function;
import net.minecraft.data.worldgen.BootstrapContext;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Noises;
import net.minecraft.world.level.levelgen.SurfaceRules;
import net.minecraft.world.level.levelgen.placement.CaveSurface;

/** The Altum biomes that have no vanilla counterpart. */
final class NewBiomes {
    private NewBiomes() {}

    static void register(BootstrapContext<Biome> context,
                         Function<ResourceKey<Biome>, Biome> vanilla, float offset) {
        context.register(RuntimeWorldgen.biomeKey("lake"), RuntimeWorldgen.copy(vanilla.apply(Biomes.RIVER), offset + 0.3f,
                e -> e.waterColor(0x3D8FD1).waterFogColor(0x0A3A66)));
        context.register(RuntimeWorldgen.biomeKey("willow_swamp"), AltumFeatures.willowSwamp(context, vanilla.apply(Biomes.SWAMP), offset));
        context.register(RuntimeWorldgen.biomeKey("glowing_caves"), AltumFeatures.glowingCaves(context, vanilla.apply(Biomes.LUSH_CAVES), offset));
        context.register(RuntimeWorldgen.biomeKey("dry_riverbed"), AltumFeatures.dryRiverbed(context, vanilla.apply(Biomes.DESERT), offset));
        context.register(RuntimeWorldgen.biomeKey("lava_rivers"), AltumFeatures.lavaRivers(context, vanilla.apply(Biomes.DRIPSTONE_CAVES), offset));
    }

    private static SurfaceRules.ConditionSource biome(String path) {
        return SurfaceRules.isBiome(RuntimeWorldgen.biomeKey(path));
    }

    /** Rules evaluated before the (remapped) vanilla overworld rules. */
    static SurfaceRules.RuleSource surfaceRules() {
        var sand = SurfaceRules.state(Blocks.SAND.defaultBlockState());
        var gravel = SurfaceRules.state(Blocks.GRAVEL.defaultBlockState());
        var clay = SurfaceRules.state(Blocks.CLAY.defaultBlockState());
        var grass = SurfaceRules.state(Blocks.GRASS_BLOCK.defaultBlockState());
        var dirt = SurfaceRules.state(Blocks.DIRT.defaultBlockState());
        var coarse = SurfaceRules.state(Blocks.COARSE_DIRT.defaultBlockState());
        var underwater = SurfaceRules.not(SurfaceRules.waterBlockCheck(-1, 0));
        var deep = SurfaceRules.stoneDepthCheck(0, true, 2, CaveSurface.FLOOR);

        var lake = SurfaceRules.ifTrue(biome("lake"), SurfaceRules.ifTrue(underwater, SurfaceRules.sequence(
                SurfaceRules.ifTrue(SurfaceRules.ON_FLOOR, SurfaceRules.sequence(
                        SurfaceRules.ifTrue(SurfaceRules.noiseCondition(Noises.SURFACE, 0.25), gravel),
                        SurfaceRules.ifTrue(SurfaceRules.noiseCondition(Noises.SURFACE, -0.05, 0.08), clay),
                        sand)),
                SurfaceRules.ifTrue(SurfaceRules.UNDER_FLOOR, sand))));

        var willow = SurfaceRules.ifTrue(biome("willow_swamp"), SurfaceRules.sequence(
                SurfaceRules.ifTrue(SurfaceRules.ON_FLOOR, SurfaceRules.sequence(
                        SurfaceRules.ifTrue(underwater, SurfaceRules.sequence(
                                SurfaceRules.ifTrue(SurfaceRules.noiseCondition(Noises.SURFACE, 0.0), AltumFeatures.siltRule()),
                                SurfaceRules.state(Blocks.MUD.defaultBlockState()))),
                        SurfaceRules.ifTrue(SurfaceRules.noiseCondition(Noises.SURFACE, 0.45), AltumFeatures.siltRule()),
                        SurfaceRules.ifTrue(SurfaceRules.noiseCondition(Noises.SURFACE, -0.3, -0.1), coarse),
                        grass)),
                SurfaceRules.ifTrue(SurfaceRules.UNDER_FLOOR, dirt)));

        var siltstone = SurfaceRules.state(me.nyxia.altum.block.ModBlocks.SILTSTONE.get().defaultBlockState());
        var dryRiver = SurfaceRules.ifTrue(biome("dry_riverbed"), SurfaceRules.sequence(
                SurfaceRules.ifTrue(SurfaceRules.ON_FLOOR, SurfaceRules.sequence(
                        SurfaceRules.ifTrue(SurfaceRules.noiseCondition(Noises.SURFACE, 0.4), sand),
                        SurfaceRules.ifTrue(SurfaceRules.noiseCondition(Noises.SURFACE, -0.5, -0.3), coarse),
                        SurfaceRules.state(me.nyxia.altum.block.ModBlocks.CRACKED_MUD.get().defaultBlockState()))),
                SurfaceRules.ifTrue(SurfaceRules.UNDER_FLOOR, siltstone),
                SurfaceRules.ifTrue(deep, siltstone)));

        return SurfaceRules.ifTrue(SurfaceRules.abovePreliminarySurface(), SurfaceRules.sequence(lake, willow, dryRiver));
    }
}
