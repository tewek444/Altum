package me.nyxia.altum.worldgen;

import me.nyxia.altum.config.SettingsToml;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("altum")
@PrefixGameTestTemplate(false)
public final class BiomeOverrideGameTests {
    private BiomeOverrideGameTests() {}

    private static TerrainEngine engine(long seed, String config) {
        return TerrainEngine.preview(seed, SettingsToml.parse(config, warning -> {
            throw new IllegalArgumentException(warning);
        }));
    }

    /** Measure the temperate belt directly, without lakes or coastlines masking a boundary. */
    private static int forestSpan(TerrainEngine engine) {
        int count = 0;
        for (int h = -100; h <= 100; h++) {
            if (engine.baseBelt(0, h * 0.01, 0).equals("forest")) count++;
        }
        return count;
    }

    @GameTest(template = "altum_empty", timeoutTicks = 600)
    public static void biomeOverridesAffectSelection(GameTestHelper helper) {
        var normal = engine(42, "");
        var explicit = engine(42, """
                [biomes.overrides.forest]
                enabled = true
                weight = 100
                size = 1.0
                [biomes.overrides.lava_rivers]
                weight = 8
                size = 1.0
                """);
        helper.assertTrue(!explicit.biomes.tuned, "Explicit defaults changed the climate");
        int span = forestSpan(normal);
        helper.assertTrue(forestSpan(engine(42, "[biomes.overrides.forest]\nweight = 900")) > span,
                "Raising forest weight did not expand the temperate forest belt");
        helper.assertTrue(forestSpan(engine(42, "[biomes.overrides.forest]\nsize = 0.2")) < span,
                "Reducing forest size did not shrink the temperate forest belt");

        var limited = engine(42, """
                [biomes.overrides.lava_rivers]
                enabled = false
                [biomes.overrides.frozen_peaks]
                enabled = false
                [biomes.overrides.jagged_peaks]
                enabled = false
                [biomes.overrides.stony_peaks]
                weight = 0
                """);
        int summit = limited.biomes.pick(BiomeCatalog.Role.PEAK, 0, 0, 0.5);
        helper.assertTrue(limited.biomes.enabled[summit], "Disabled peak returned by fallback");
        boolean foundLava = false;
        for (int x = -3000; x <= 3000; x += 16) {
            var a = normal.column(x, 128);
            var b = explicit.column(x, 128);
            helper.assertTrue(a.height == b.height && a.biome == b.biome && a.caveBiome == b.caveBiome
                    && a.lavaCeiling == b.lavaCeiling, "Explicit defaults changed column " + x);
            if (a.lavaCeiling <= a.lavaFloor) continue;
            foundLava = true;
            var c = limited.column(x, 128);
            helper.assertTrue(c.lavaCeiling <= c.lavaFloor && !c.lavaChannel, "Disabled lava river still carved");
        }
        helper.assertTrue(foundLava, "Missing reference lava river");

        long seed = 4940237793317233649L;
        String terrain = "[terrain]\nrelief = 0.7\n";
        var vault = engine(seed, terrain);
        var plain = engine(seed, terrain + "[biomes.overrides.glowing_caves]\nenabled = false");
        int x = -12417, z = -1378;
        var a = vault.column(x, z);
        var b = plain.column(x, z);
        int glowing = BiomeCatalog.index("glowing_caves");
        helper.assertTrue(vault.biomeAt(x, 308, z) == glowing, "Missing reference glowing tunnel");
        helper.assertTrue(plain.biomeAt(x, 308, z) != glowing && b.tunnelKind == TerrainEngine.TUNNEL_PLAIN,
                "Disabled glowing cave survived in a river tunnel");
        helper.assertTrue(a.tunnelFloor == b.tunnelFloor && a.tunnelTop == b.tunnelTop,
                "Changing tunnel cover moved the river");
        helper.succeed();
    }
}
