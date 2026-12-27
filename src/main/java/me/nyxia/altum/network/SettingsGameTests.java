package me.nyxia.altum.network;

import com.mojang.serialization.JsonOps;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import me.nyxia.altum.config.AltumSettings;
import me.nyxia.altum.config.GenerationDraft;
import me.nyxia.altum.config.PerformanceOption;
import me.nyxia.altum.config.SettingsToml;
import me.nyxia.altum.worldgen.BiomeCatalog;
import me.nyxia.altum.worldgen.deferred.DeferState;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("altum")
@PrefixGameTestTemplate(false)
public final class SettingsGameTests {
    private SettingsGameTests() {}

    @GameTest(template = "altum_empty")
    public static void editorAndTomlRoundTrip(GameTestHelper helper) {
        var draft = new GenerationDraft(AltumSettings.DEFAULT);
        helper.assertTrue(draft.build().equals(AltumSettings.DEFAULT), "Opening the editor changed the defaults");
        var fields = new ArrayList<GenerationDraft.Field>();
        for (String group : GenerationDraft.GROUPS) fields.addAll(draft.fields(group));
        // Catch drift between the settings codec and the TOML/editor field list.
        var data = AltumSettings.CODEC.encodeStart(JsonOps.INSTANCE, AltumSettings.DEFAULT).getOrThrow().getAsJsonObject();
        int expected = 0;
        helper.assertTrue(data.keySet().equals(java.util.Set.copyOf(GenerationDraft.GROUPS)),
                "Editor groups do not match the settings codec");
        for (var entry : data.entrySet()) {
            var object = entry.getValue().getAsJsonObject();
            expected += object.size() - (object.has("overrides") ? 1 : 0);
        }
        helper.assertTrue(fields.size() == expected, "Missing generation editor fields");
        for (var biome : BiomeCatalog.ENTRIES) {
            var controls = draft.fields(biome.id());
            helper.assertTrue(controls != null && controls.size() == 3,
                    "Unexpected editor controls for " + biome.id());
            fields.addAll(controls);
        }
        for (var field : fields) {
            String value = field.flag() ? Boolean.toString(!Boolean.parseBoolean(field.initial()))
                    : field.adjust(field.initial(), Double.parseDouble(field.initial()) >= field.max() ? -1 : 1);
            draft.put(field, value);
        }
        var settings = draft.build();
        var copy = new GenerationDraft(settings);
        for (var field : fields) {
            boolean same = field.flag() ? draft.get(field).equals(copy.get(field))
                    : Double.parseDouble(draft.get(field)) == Double.parseDouble(copy.get(field));
            helper.assertTrue(same, "Lost edit to " + field.path());
        }
        for (boolean snapshot : new boolean[]{true, false}) {
            String toml = SettingsToml.write(settings, snapshot);
            var parsed = SettingsToml.parse(toml, warning -> helper.fail("Unexpected TOML warning " + warning));
            helper.assertTrue(settings.equals(parsed), "Lost edits in TOML");
        }
        for (var field : fields) copy.put(field, field.initial());
        helper.assertTrue(copy.build().equals(AltumSettings.DEFAULT), "Reset left stale biome overrides");
        helper.assertTrue(SettingsNetwork.decode(SettingsNetwork.encode(settings)).equals(settings), "World access round trip");
        var packet = new SettingsNetwork.Snapshot(33, SettingsNetwork.SYNC, PerformanceOption.serverValues(),
                new SettingsNetwork.WorldView(SettingsNetwork.encode(settings), Long.MIN_VALUE, 1920, true));
        var buffer = Unpooled.buffer();
        try {
            SettingsNetwork.Snapshot.CODEC.encode(buffer, packet);
            helper.assertTrue(packet.equals(SettingsNetwork.Snapshot.CODEC.decode(buffer)), "Lost snapshot data");
            var edit = new SettingsNetwork.Edit(33, Map.of(), packet.world().settings());
            SettingsNetwork.Edit.CODEC.encode(buffer, edit);
            helper.assertTrue(edit.equals(SettingsNetwork.Edit.CODEC.decode(buffer)), "Lost edit data");
        } finally {
            buffer.release();
        }
        helper.succeed();
    }

    private static void rejects(GameTestHelper helper, Runnable attempt) {
        try {
            attempt.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        helper.fail("Unexpectedly accepted an invalid settings edit");
    }

    @GameTest(template = "altum_empty")
    public static void settingsPermissionsAndValidation(GameTestHelper helper) {
        for (int i = 0; i < 8; i++) {
            boolean actual = SettingsNetwork.authorized((i & 4) != 0, (i & 2) != 0, (i & 1) != 0);
            helper.assertTrue(actual == (i >= 3), "Owner / op / level combination " + i);
        }
        var subset = PerformanceOption.serverValues();
        var parsed = PerformanceOption.decode(subset, true);
        for (var option : PerformanceOption.values()) {
            helper.assertTrue(option.personal() != parsed.containsKey(option), "Wrong scope for " + option);
            if (option.personal()) rejects(helper, () -> PerformanceOption.decode(Map.of(option.id, option.initial()), true));
            if (option.integer()) {
                option.parse(Integer.toString(option.min));
                option.parse(Integer.toString(option.max));
                rejects(helper, () -> option.parse(Integer.toString(option.min - 1)));
                rejects(helper, () -> option.parse(Integer.toString(option.max + 1)));
            } else if (option.flag()) rejects(helper, () -> option.parse("yes"));
        }
        var invalid = new LinkedHashMap<String, String>();
        invalid.put("voxy_radius", "113");
        invalid.put("voxy_receive", "false");
        rejects(helper, () -> PerformanceOption.save(invalid, true));
        helper.assertTrue(subset.equals(PerformanceOption.serverValues()), "Partially applied a rejected edit");
        for (String name : new String[]{"minecraft:air", "minecraft:stone", "minecraft:chest", "minecraft:water", "none:missing"})
            rejects(helper, () -> PerformanceOption.DEFERRED_CAVES_BLOCK.parse(name));
        rejects(helper, () -> PerformanceOption.decode(Map.of("not_an_option", "false"), true));
        rejects(helper, () -> PerformanceOption.VOXY_SHAPE.parse("triangle"));
        String packet = SettingsNetwork.encode(AltumSettings.DEFAULT);
        rejects(helper, () -> SettingsNetwork.decode(packet.replace("\"sea_level\":304", "\"sea_level\":304.5")));
        rejects(helper, () -> SettingsNetwork.decode("{\"unknown\":1," + packet.substring(1)));
        for (String text : new String[]{"[world]\nheight_limit = 4294969328", "[world]\nheight = -2147483648",
                "[world]\nsea_level = 1.5", "[biomes.overrides.plains]\nweight = 0.8"})
            rejects(helper, () -> SettingsToml.parse(text, warning -> {}));
        var draft = new GenerationDraft(AltumSettings.DEFAULT);
        for (String wrong : new String[]{"NaN", "Infinity", "", "2.001"}) {
            draft.put(draft.fields("terrain").getFirst(), wrong);
            rejects(helper, draft::build);
        }
        // Old chunks lack the filler ID. New chunks retain it until their underground has been generated.
        var legacy = DeferState.CODEC.parse(JsonOps.INSTANCE,
                com.google.gson.JsonParser.parseString("{\"top\":256,\"stage\":0}")).getOrThrow();
        helper.assertTrue(legacy.filler().isEmpty() && legacy.stage() == DeferState.Stage.PLACEHOLDER, "Old deferred save");
        var fresh = new DeferState(240, DeferState.Stage.PLACEHOLDER, "minecraft:granite");
        var tag = DeferState.CODEC.encodeStart(JsonOps.INSTANCE, fresh).getOrThrow();
        helper.assertTrue(fresh.equals(DeferState.CODEC.parse(JsonOps.INSTANCE, tag).getOrThrow()), "Lost filler ID");
        helper.succeed();
    }
}
