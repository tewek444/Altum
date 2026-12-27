package me.nyxia.altum.integration;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import me.nyxia.altum.config.AltumSettings;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("altum")
@PrefixGameTestTemplate(false)
public final class SableCompatGameTests {
    private SableCompatGameTests() {}

    private static void near(GameTestHelper helper, double actual, double expected, double tolerance, String what) {
        helper.assertTrue(Math.abs(actual - expected) <= tolerance, what + ": expected " + expected + " got " + actual);
    }

    @GameTest(template = "altum_empty")
    public static void sableCurveAndPack(GameTestHelper helper) throws IOException {
        var json = JsonParser.parseString(SableCompat.physicsJson(AltumSettings.DEFAULT)).getAsJsonObject();
        helper.assertTrue("minecraft:overworld".equals(json.get("dimension").getAsString()), "Physics must target the Overworld");
        helper.assertTrue(json.get("priority").getAsInt() > 1000, "Priority must beat Sable's data-pack default of 1000");
        near(helper, json.get("base_pressure").getAsDouble(), 1.0, 1e-9, "Default base pressure");
        JsonArray points = json.getAsJsonArray("pressure_function");
        helper.assertTrue(points.size() == 12, "Default curve should have 12 points, got " + points.size());
        var first = points.get(0).getAsJsonObject();
        near(helper, first.get("altitude").getAsDouble(), 304 + Math.log(1.5) / -0.004, 1e-6, "Curve start altitude");
        near(helper, first.get("value").getAsDouble(), 1.5, 1e-9, "Curve start is capped at 1.5");
        near(helper, first.get("slope").getAsDouble(), -0.006, 1e-9, "Curve start slope");
        var sea = points.get(1).getAsJsonObject();
        near(helper, sea.get("altitude").getAsDouble(), 304, 1e-9, "Sea-level point");
        near(helper, sea.get("value").getAsDouble(), 1.0, 1e-9, "Sea-level value");
        near(helper, sea.get("slope").getAsDouble(), -0.004, 1e-9, "Sea-level slope");
        var top = points.get(10).getAsJsonObject();
        near(helper, top.get("altitude").getAsDouble(), 1992, 1e-9, "Last exponential point");
        var end = points.get(11).getAsJsonObject();
        near(helper, end.get("altitude").getAsDouble(), 2032, 1e-9, "Curve ends at the build limit");
        near(helper, end.get("value").getAsDouble(), 0.0, 1e-9, "Zero pressure at the build limit");
        near(helper, end.get("slope").getAsDouble(), -2 * top.get("value").getAsDouble() / 40, 1e-12, "Closing slope");
        // At the default world's sea level +2 the pressure is ~1.0 instead of 0.378 (Sable's sea is 63).
        var afterSea = points.get(2).getAsJsonObject();
        near(helper, afterSea.get("altitude").getAsDouble(), 504, 1e-9, "Next step after sea level");
        near(helper, afterSea.get("value").getAsDouble(), Math.exp(-200.0 / 250), 1e-9, "Pressure 200 blocks above sea");

        var d = AltumSettings.DEFAULT;
        var custom = new AltumSettings(new AltumSettings.World(-64, 1600, 2032, 400), d.biomes(), d.rivers(), d.lakes(),
                d.oceans(), d.archipelagos(), d.compatibility(), d.terrain(), d.climate(),
                new AltumSettings.Sable(true, 1.5, 100)).validate();
        var customJson = JsonParser.parseString(SableCompat.physicsJson(custom)).getAsJsonObject();
        near(helper, customJson.get("base_pressure").getAsDouble(), 1.5, 1e-9, "Custom base pressure");
        var customSea = customJson.getAsJsonArray("pressure_function").get(1).getAsJsonObject();
        near(helper, customSea.get("altitude").getAsDouble(), 400, 1e-9, "Custom sea-level point");
        near(helper, customSea.get("slope").getAsDouble(), -1.0 / 100, 1e-9, "Custom scale height");

        Path dir = Files.createTempDirectory("altum-sable-test");
        try {
            helper.assertTrue(SableCompat.writeDesired(dir, d, true), "First write should create the pack");
            Path pack = dir.resolve("datapacks").resolve(SableCompat.PACK_ID);
            helper.assertTrue(Files.isRegularFile(pack.resolve("pack.mcmeta")), "pack.mcmeta missing");
            helper.assertTrue(Files.isRegularFile(pack.resolve(SableCompat.PHYSICS_FILE)), "physics file missing");
            helper.assertTrue(!SableCompat.writeDesired(dir, d, true), "Unchanged pack must not be rewritten");
            helper.assertTrue(SableCompat.writeDesired(dir, custom, true), "Changed settings must update the pack");
            helper.assertTrue(!SableCompat.writeDesired(dir, custom, true), "Second write of same settings must be a no-op");
            helper.assertTrue(SableCompat.writeDesired(dir, custom, false), "Disabling must remove the physics file");
            helper.assertTrue(!Files.exists(pack.resolve(SableCompat.PHYSICS_FILE)), "Physics file still present");
            helper.assertTrue(Files.isRegularFile(pack.resolve("pack.mcmeta")), "pack.mcmeta must stay");
            helper.assertTrue(!SableCompat.writeDesired(dir, custom, false), "Second disable must be a no-op");
        } finally {
            try (var walk = Files.walk(dir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try { Files.deleteIfExists(path); } catch (IOException ignored) {}
                });
            }
        }
        helper.succeed();
    }
}
