package me.nyxia.altum.datagen;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import me.nyxia.altum.Altum;
import me.nyxia.altum.block.CattailBlock;
import me.nyxia.altum.block.HangingStrandBlock;
import me.nyxia.altum.block.LimestoneSpikeBlock;
import me.nyxia.altum.block.Masonry;
import me.nyxia.altum.block.ModBlocks;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.data.PackOutput;
import net.minecraft.data.loot.BlockLootSubProvider;
import net.minecraft.data.loot.LootTableProvider;
import net.minecraft.data.recipes.RecipeCategory;
import net.minecraft.data.recipes.RecipeOutput;
import net.minecraft.data.recipes.RecipeProvider;
import net.minecraft.data.recipes.ShapedRecipeBuilder;
import net.minecraft.data.recipes.SimpleCookingRecipeBuilder;
import net.minecraft.data.recipes.ShapelessRecipeBuilder;
import net.minecraft.data.tags.ItemTagsProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.DripstoneThickness;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.neoforged.neoforge.client.model.generators.BlockStateProvider;
import net.neoforged.neoforge.client.model.generators.ConfiguredModel;
import net.neoforged.neoforge.client.model.generators.ModelFile;
import net.neoforged.neoforge.common.data.BlockTagsProvider;
import net.neoforged.neoforge.common.data.ExistingFileHelper;
import net.neoforged.neoforge.common.data.LanguageProvider;
import net.neoforged.neoforge.data.event.GatherDataEvent;

/** Assets and data that do not depend on world settings. Worldgen JSON is produced at runtime instead. */
public final class AltumDataGen {
    private AltumDataGen() {}

    public static void gather(GatherDataEvent event) {
        var generator = event.getGenerator();
        PackOutput output = generator.getPackOutput();
        var lookup = event.getLookupProvider();
        var files = event.getExistingFileHelper();
        generator.addProvider(event.includeClient(), new Models(output, files));
        generator.addProvider(event.includeClient(), new Lang(output, "en_us"));
        generator.addProvider(event.includeClient(), new Lang(output, "ru_ru"));
        var blockTags = generator.addProvider(event.includeServer(), new Tags(output, lookup, files));
        generator.addProvider(event.includeServer(), new ItemTags_(output, lookup, blockTags.contentsGetter(), files));
        generator.addProvider(event.includeServer(), new LootTableProvider(output, Set.of(),
                List.of(new LootTableProvider.SubProviderEntry(Loot::new, LootContextParamSets.BLOCK)), lookup));
        generator.addProvider(event.includeServer(), new Recipes(output, lookup));
        generator.addProvider(event.includeServer(), new DataMaps(output, lookup));
        generator.addProvider(event.includeServer(), new BiomeCompatibilityData(output));
        generator.addProvider(event.includeServer(), new VanillaCompatData(output));
        generator.addProvider(event.includeServer(), new TerrainReport());
        generator.addProvider(event.includeClient(), new SectionsReport(output));
    }

    /**
     * The items of each creative-tab section in order ({@code null}: an empty slot), for {@code tools/blocks_list.py}:
     * written to {@code build/reports/creative_sections.json}, not into the mod.
     */
    static final class SectionsReport implements net.minecraft.data.DataProvider {
        private final PackOutput output;

        SectionsReport(PackOutput output) {
            this.output = output;
        }

        @Override
        public CompletableFuture<?> run(net.minecraft.data.CachedOutput cache) {
            var json = new com.google.gson.JsonObject();
            for (var section : me.nyxia.altum.block.CreativeSections.values()) {
                var items = new com.google.gson.JsonArray();
                for (var item : section.blocks()) {
                    if (item == null) items.add(com.google.gson.JsonNull.INSTANCE);
                    else items.add(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item.asItem()).toString());
                }
                json.add(section.name().toLowerCase(java.util.Locale.ROOT), items);
            }
            try {
                var file = output.getOutputFolder().resolve("../../../build/reports/creative_sections.json").normalize();
                java.nio.file.Files.createDirectories(file.getParent());
                java.nio.file.Files.writeString(file, new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(json));
            } catch (java.io.IOException e) {
                return CompletableFuture.failedFuture(e);
            }
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public String getName() {
            return "Altum creative sections report";
        }
    }

    private static ResourceLocation tex(String name) {
        return ResourceLocation.fromNamespaceAndPath(Altum.MODID, "block/" + name);
    }

    private static String name(Block block) {
        return net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(block).getPath();
    }

    static final class Models extends BlockStateProvider {
        Models(PackOutput output, ExistingFileHelper files) {
            super(output, Altum.MODID, files);
        }

        private void cube(Block block) {
            simpleBlockWithItem(block, cubeAll(block));
        }

        private void flatItem(Block block, String texture) {
            itemModels().getBuilder(name(block)).parent(new ModelFile.UncheckedModelFile("item/generated")).texture("layer0", tex(texture));
        }

        private ModelFile cross(String name) {
            return models().cross(name, tex(name)).renderType("cutout");
        }

        @Override
        protected void registerStatesAndModels() {
            logBlock(ModBlocks.WILLOW_LOG.get());
            simpleBlockItem(ModBlocks.WILLOW_LOG.get(), models().getExistingFile(modLoc("block/willow_log")));
            cube(ModBlocks.WILLOW_PLANKS.get());
            axisBlock(ModBlocks.WILLOW_WOOD.get(), tex("willow_log"), tex("willow_log"));
            simpleBlockItem(ModBlocks.WILLOW_WOOD.get(), models().getExistingFile(modLoc("block/willow_wood")));
            logBlock(ModBlocks.STRIPPED_WILLOW_LOG.get());
            simpleBlockItem(ModBlocks.STRIPPED_WILLOW_LOG.get(), models().getExistingFile(modLoc("block/stripped_willow_log")));
            axisBlock(ModBlocks.STRIPPED_WILLOW_WOOD.get(), tex("stripped_willow_log"), tex("stripped_willow_log"));
            simpleBlockItem(ModBlocks.STRIPPED_WILLOW_WOOD.get(), models().getExistingFile(modLoc("block/stripped_willow_wood")));
            var planks = tex("willow_planks");
            stairsBlock(ModBlocks.WILLOW_STAIRS.get(), planks);
            simpleBlockItem(ModBlocks.WILLOW_STAIRS.get(), models().getExistingFile(modLoc("block/willow_stairs")));
            slabBlock(ModBlocks.WILLOW_SLAB.get(), planks, planks);
            simpleBlockItem(ModBlocks.WILLOW_SLAB.get(), models().getExistingFile(modLoc("block/willow_slab")));
            fenceBlock(ModBlocks.WILLOW_FENCE.get(), planks);
            itemModels().fenceInventory("willow_fence", planks);
            fenceGateBlock(ModBlocks.WILLOW_FENCE_GATE.get(), planks);
            simpleBlockItem(ModBlocks.WILLOW_FENCE_GATE.get(), models().getExistingFile(modLoc("block/willow_fence_gate")));
            doorBlockWithRenderType(ModBlocks.WILLOW_DOOR.get(), tex("willow_door_bottom"), tex("willow_door_top"), "cutout");
            itemModels().basicItem(ModBlocks.WILLOW_DOOR.get().asItem());
            trapdoorBlockWithRenderType(ModBlocks.WILLOW_TRAPDOOR.get(), tex("willow_trapdoor"), true, "cutout");
            simpleBlockItem(ModBlocks.WILLOW_TRAPDOOR.get(), models().getExistingFile(modLoc("block/willow_trapdoor_bottom")));
            pressurePlateBlock(ModBlocks.WILLOW_PRESSURE_PLATE.get(), planks);
            simpleBlockItem(ModBlocks.WILLOW_PRESSURE_PLATE.get(), models().getExistingFile(modLoc("block/willow_pressure_plate")));
            buttonBlock(ModBlocks.WILLOW_BUTTON.get(), planks);
            itemModels().buttonInventory("willow_button", planks);
            signBlock(ModBlocks.WILLOW_SIGN.get(), ModBlocks.WILLOW_WALL_SIGN.get(), planks);
            hangingSignBlock(ModBlocks.WILLOW_HANGING_SIGN.get(), ModBlocks.WILLOW_WALL_HANGING_SIGN.get(), tex("stripped_willow_log"));
            for (var item : List.of(ModBlocks.WILLOW_SIGN_ITEM, ModBlocks.WILLOW_HANGING_SIGN_ITEM, ModBlocks.WILLOW_BOAT, ModBlocks.WILLOW_CHEST_BOAT)) {
                itemModels().basicItem(item.get());
            }
            simpleBlockWithItem(ModBlocks.WILLOW_LEAVES.get(), models().leaves("willow_leaves", tex("willow_leaves")).renderType("cutout_mipped"));
            simpleBlock(ModBlocks.WILLOW_SAPLING.get(), cross("willow_sapling"));
            flatItem(ModBlocks.WILLOW_SAPLING.get(), "willow_sapling");
            simpleBlockWithItem(ModBlocks.CYPRESS_KNEE.get(), models().getExistingFile(modLoc("block/cypress_knee")));
            strands(ModBlocks.SPANISH_MOSS.get(), "spanish_moss");
            strands(ModBlocks.GLOWING_THREADS.get(), "glowing_threads");
            for (var plant : List.of(ModBlocks.CATTAIL, ModBlocks.REED)) {
                String name = name(plant.get());
                ModelFile top = cross(name + "_top");
                ModelFile bottom = cross(name + "_bottom");
                getVariantBuilder(plant.get()).forAllStatesExcept(state -> ConfiguredModel.builder()
                        .modelFile(state.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.UPPER ? top : bottom).build(),
                        CattailBlock.WATERLOGGED);
                flatItem(plant.get(), name + "_top");
            }
            simpleBlock(ModBlocks.WATER_GRASS.get(), cross("water_grass"));
            flatItem(ModBlocks.WATER_GRASS.get(), "water_grass");
            cube(ModBlocks.SILT.get());
            for (var block : List.of(ModBlocks.MARBLE,
                    ModBlocks.POLISHED_MARBLE, ModBlocks.LIMESTONE, ModBlocks.WET_LIMESTONE, ModBlocks.MOSSY_LIMESTONE)) {
                cube(block.get());
            }
            family(ModBlocks.MARBLE_STAIRS.get(), ModBlocks.MARBLE_SLAB.get(), ModBlocks.MARBLE_WALL.get(), "marble");
            family(ModBlocks.POLISHED_MARBLE_STAIRS.get(), ModBlocks.POLISHED_MARBLE_SLAB.get(), ModBlocks.POLISHED_MARBLE_WALL.get(), "polished_marble");
            getVariantBuilder(ModBlocks.LIMESTONE_SPIKE.get()).forAllStatesExcept(state -> {
                String dir = state.getValue(LimestoneSpikeBlock.TIP_DIRECTION) == Direction.UP ? "up" : "down";
                String thickness = state.getValue(LimestoneSpikeBlock.THICKNESS).getSerializedName();
                String model = "limestone_spike_" + dir + "_" + thickness;
                return ConfiguredModel.builder().modelFile(models().withExistingParent(model, mcLoc("block/pointed_dripstone"))
                        .texture("cross", tex(model)).renderType("cutout")).build();
            }, LimestoneSpikeBlock.WATERLOGGED);
            flatItem(ModBlocks.LIMESTONE_SPIKE.get(), "limestone_spike_up_" + DripstoneThickness.TIP.getSerializedName());
            simpleBlock(ModBlocks.GLOWWORMS.get(), models().getExistingFile(modLoc("block/glowworms")));
            flatItem(ModBlocks.GLOWWORMS.get(), "glowworms");
            simpleBlockWithItem(ModBlocks.GLOWWORM_JAR.get(), models().getExistingFile(modLoc("block/glowworm_jar")));
            simpleBlock(ModBlocks.CATTAIL_TORCH.get(), models().getExistingFile(modLoc("block/cattail_torch")));
            flatItem(ModBlocks.CATTAIL_TORCH.get(), "cattail_torch");
            axisBlock(ModBlocks.MARBLE_PILLAR.get(), tex("marble_pillar"), tex("marble_pillar_top"));
            simpleBlockItem(ModBlocks.MARBLE_PILLAR.get(), models().getExistingFile(modLoc("block/marble_pillar")));
            cube(ModBlocks.CHISELED_MARBLE.get());
            cube(ModBlocks.MARBLE_BRICKS.get());
            itemModels().basicItem(ModBlocks.ROASTED_CATTAIL_ROOT.get());
            itemModels().basicItem(ModBlocks.SLAKED_LIME.get());
            // Rocks of the underground layers.
            for (var block : List.of(ModBlocks.BEDDED_SANDSTONE, ModBlocks.MUDSTONE, ModBlocks.SHALE, ModBlocks.SCHIST, ModBlocks.QUARTZITE, ModBlocks.PHYLLITE, ModBlocks.GNEISS, ModBlocks.DARK_GRANITE, ModBlocks.GABBRO, ModBlocks.AMPHIBOLITE, ModBlocks.MIGMATITE, ModBlocks.PERIDOTITE, ModBlocks.ECLOGITE, ModBlocks.KIMBERLITE, ModBlocks.HORNFELS)) cube(block.get());
            ModBlocks.ROCK_ORES.values().forEach(ores -> ores.values().forEach(ore -> cube(ore.get())));
            cube(ModBlocks.UNEXPLORED_ROCK.get());
            masonry();
            for (var block : List.of(ModBlocks.CRACKED_MUD, ModBlocks.SILTSTONE, ModBlocks.POLISHED_SILTSTONE, ModBlocks.SILTSTONE_BRICKS)) {
                cube(block.get());
            }
            family(ModBlocks.SILTSTONE_STAIRS.get(), ModBlocks.SILTSTONE_SLAB.get(), ModBlocks.SILTSTONE_WALL.get(), "siltstone");
            family(ModBlocks.POLISHED_SILTSTONE_STAIRS.get(), ModBlocks.POLISHED_SILTSTONE_SLAB.get(), ModBlocks.POLISHED_SILTSTONE_WALL.get(), "polished_siltstone");
            family(ModBlocks.SILTSTONE_BRICK_STAIRS.get(), ModBlocks.SILTSTONE_BRICK_SLAB.get(), ModBlocks.SILTSTONE_BRICK_WALL.get(), "siltstone_bricks");
            for (var plant : List.of(ModBlocks.DRY_REEDS, ModBlocks.DRY_CATTAIL)) {
                String name = name(plant.get());
                ModelFile top = cross(name + "_top");
                ModelFile bottom = cross(name + "_bottom");
                getVariantBuilder(plant.get()).forAllStates(state -> ConfiguredModel.builder()
                        .modelFile(state.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.UPPER ? top : bottom).build());
                flatItem(plant.get(), name + "_top");
            }
        }

        /** Building stone, roofs, thatch, plaster, gems and the rest of {@link Masonry}. */
        private void masonry() {
            for (var f : Masonry.FAMILIES.values()) {
                shapes(f.rawShapes, f.rock);
                if (f.polished != null) {
                    cube(f.polished.base().get());
                    shapes(f.polished, "polished_" + f.rock);
                }
                if (f.bricks != null) {
                    cube(f.bricks.base().get());
                    shapes(f.bricks, f.rock + "_bricks");
                }
                if (f.crackedBricks != null) cube(f.crackedBricks.get());
                if (f.chiseled != null) cube(f.chiseled.get());
            }
            for (var block : List.of(Masonry.QUARTZITE_TILES, Masonry.SCHIST_TILES, Masonry.AMPHIBOLITE_TILES, Masonry.GNEISS_COBBLE,
                    Masonry.FLAMED_DARK_GRANITE, Masonry.SMOOTH_BEDDED_SANDSTONE, Masonry.KIMBERLITE_CLAY, Masonry.BAKED_SHALE,
                    Masonry.SHALE_ROOF_TILES, Masonry.PHYLLITE_TILES,

                    Masonry.MOSSY_LIMESTONE_BRICKS, Masonry.CRACKED_MUD_TILES, Masonry.SPANISH_MOSS_BLOCK)) {
                cube(block.get());
            }
            Masonry.LIME_PLASTER.values().forEach(block -> cube(block.get()));
            shapes(Masonry.SHALE_ROOF, "shale_roof_tiles");
            shapes(Masonry.PHYLLITE_ROOF, "phyllite_tiles");
            shapes(Masonry.MARBLE_BRICKS, "marble_bricks");
            shapes(Masonry.MOSSY_LIMESTONE, "mossy_limestone");
            shapes(Masonry.QUARTZITE_TILE_SHAPES, "quartzite_tiles");
            shapes(Masonry.SCHIST_TILE_SHAPES, "schist_tiles");
            shapes(Masonry.AMPHIBOLITE_TILE_SHAPES, "amphibolite_tiles");
            shapes(Masonry.GNEISS_COBBLE_SHAPES, "gneiss_cobble");
            shapes(Masonry.FLAMED_DARK_GRANITE_SHAPES, "flamed_dark_granite");
            shapes(Masonry.SMOOTH_BEDDED_SANDSTONE_SHAPES, "smooth_bedded_sandstone");
            shapes(Masonry.BAKED_SHALE_SHAPES, "baked_shale");
            shapes(Masonry.MOSSY_LIMESTONE_BRICK_SHAPES, "mossy_limestone_bricks");
            shapes(Masonry.WET_LIMESTONE, "wet_limestone");
            shapes(Masonry.CRACKED_MUD_TILE_SHAPES, "cracked_mud_tiles");
            thatch(Masonry.REED_THATCH.get(), Masonry.REED_THATCH_SHAPES, "reed_thatch");
            thatch(Masonry.DRY_REED_THATCH.get(), Masonry.DRY_REED_THATCH_SHAPES, "dry_reed_thatch");
            paneBlockWithRenderType(Masonry.MICA_WINDOW.get(), tex("mica_window"), tex("mica_window_top"), "translucent");
            flatItem(Masonry.MICA_WINDOW.get(), "mica_window");
            strands(Masonry.GLOWING_ROPE.get(), "glowing_rope");
            var lantern = Masonry.GLOWWORM_LANTERN.get();
            ModelFile standing = models().withExistingParent("glowworm_lantern", mcLoc("block/template_lantern"))
                    .texture("lantern", tex("glowworm_lantern")).renderType("cutout");
            ModelFile hanging = models().withExistingParent("glowworm_lantern_hanging", mcLoc("block/template_hanging_lantern"))
                    .texture("lantern", tex("glowworm_lantern")).renderType("cutout");
            getVariantBuilder(lantern).forAllStatesExcept(state -> ConfiguredModel.builder()
                    .modelFile(state.getValue(net.minecraft.world.level.block.LanternBlock.HANGING) ? hanging : standing).build(),
                    net.minecraft.world.level.block.LanternBlock.WATERLOGGED);
            itemModels().basicItem(lantern.asItem());
            simpleBlockWithItem(Masonry.WICKER_BASKET.get(), models().getExistingFile(modLoc("block/wicker_basket")));
            for (var item : List.of(Masonry.SHALE_SHINGLES, Masonry.WILLOW_BARK)) {
                itemModels().basicItem(item.get());
            }
            itemModels().basicItem(Masonry.WILLOW_BARK_TEA.get());
        }

        /** Stairs, slab and wall of a stone whose block model (and texture) is {@code texture}. */
        private void shapes(Masonry.Shapes shapes, String texture) {
            if (shapes.stairs() != null) {
                stairsBlock(shapes.stairs().get(), tex(texture));
                simpleBlockItem(shapes.stairs().get(), models().getExistingFile(modLoc("block/" + name(shapes.stairs().get()))));
            }
            if (shapes.slab() != null) {
                slabBlock(shapes.slab().get(), tex(texture), tex(texture));
                simpleBlockItem(shapes.slab().get(), models().getExistingFile(modLoc("block/" + name(shapes.slab().get()))));
            }
            if (shapes.wall() != null) {
                wallBlock(shapes.wall().get(), tex(texture));
                itemModels().wallInventory(name(shapes.wall().get()), tex(texture));
            }
        }

        /** Thatch: straw on the sides, cut ends on top, as a hay bale; its stairs and slab. */
        private void thatch(Block block, Masonry.Shapes shapes, String name) {
            var side = tex(name + "_side");
            var top = tex(name + "_top");
            simpleBlockWithItem(block, models().cubeColumn(name, side, top));
            stairsBlock(shapes.stairs().get(), side, top, top);
            simpleBlockItem(shapes.stairs().get(), models().getExistingFile(modLoc("block/" + name(shapes.stairs().get()))));
            slabBlock(shapes.slab().get(), modLoc("block/" + name), side, top, top);
            simpleBlockItem(shapes.slab().get(), models().getExistingFile(modLoc("block/" + name(shapes.slab().get()))));
        }

        private void strands(Block block, String name) {
            ModelFile middle = cross(name);
            ModelFile tip = cross(name + "_tip");
            getVariantBuilder(block).forAllStates(state -> ConfiguredModel.builder()
                    .modelFile(state.getValue(HangingStrandBlock.TIP) ? tip : middle).build());
            flatItem(block, name + "_tip");
        }

        private void family(StairBlock stairs, SlabBlock slab, WallBlock wall, String texture) {
            stairsBlock(stairs, tex(texture));
            simpleBlockItem(stairs, models().getExistingFile(modLoc("block/" + name(stairs))));
            slabBlock(slab, tex(texture), tex(texture));
            simpleBlockItem(slab, models().getExistingFile(modLoc("block/" + name(slab))));
            wallBlock(wall, tex(texture));
            itemModels().wallInventory(name(wall), tex(texture));
        }
    }

    static final class Lang extends LanguageProvider {
        private final boolean ru;

        Lang(PackOutput output, String locale) {
            super(output, Altum.MODID, locale);
            this.ru = locale.equals("ru_ru");
        }

        private void block(net.neoforged.neoforge.registries.DeferredBlock<?> block, String en, String ruName) {
            add(block.get(), ru ? ruName : en);
        }

        private void named(net.neoforged.neoforge.registries.DeferredHolder<?, ?> holder, String en, String ruName) {
            Object value = holder.get();
            if (value instanceof Block b) add(b, ru ? ruName : en);
            else add((net.minecraft.world.item.Item) value, ru ? ruName : en);
        }

        private void shapes(Masonry.Shapes shapes, String en, String ruGenitive) {
            if (shapes.stairs() != null) named(shapes.stairs(), en + " Stairs", "Ступени из " + ruGenitive);
            if (shapes.slab() != null) named(shapes.slab(), en + " Slab", "Плита из " + ruGenitive);
            if (shapes.wall() != null) named(shapes.wall(), en + " Wall", "Стена из " + ruGenitive);
        }

        private void masonry() {
            for (var f : Masonry.FAMILIES.values()) {
                String[] r = STONE_RU.get(f.rock);
                boolean neuter = r[2].equals("n");
                String en = english(f.rock);
                if (f.rawShapes.stairs() != null) shapes(f.rawShapes, en, r[1]);
                if (f.polished != null) {
                    named(f.polished.base(), "Polished " + en, (neuter ? "Полированное " : "Полированный ") + r[0]);
                    shapes(f.polished, "Polished " + en, "полированного " + r[1]);
                }
                if (f.bricks != null) {
                    named(f.bricks.base(), en + " Bricks", "Кирпичи из " + r[1]);
                    named(f.bricks.stairs(), en + " Brick Stairs", "Кирпичные ступени из " + r[1]);
                    named(f.bricks.slab(), en + " Brick Slab", "Кирпичная плита из " + r[1]);
                    named(f.bricks.wall(), en + " Brick Wall", "Кирпичная стена из " + r[1]);
                }
                if (f.crackedBricks != null) named(f.crackedBricks, "Cracked " + en + " Bricks", "Потрескавшиеся кирпичи из " + r[1]);
                if (f.chiseled != null) named(f.chiseled, "Chiseled " + en, (neuter ? "Резное " : "Резной ") + r[0]);
            }
            named(Masonry.QUARTZITE_TILES, "Quartzite Tiles", "Кварцитовая плитка");
            named(Masonry.SCHIST_TILES, "Schist Tiles", "Плитка из кристаллического сланца");
            named(Masonry.AMPHIBOLITE_TILES, "Amphibolite Tiles", "Амфиболитовая плитка");
            named(Masonry.GNEISS_COBBLE, "Gneiss Cobble", "Гнейсовый бут");
            named(Masonry.FLAMED_DARK_GRANITE, "Flamed Dark Granite", "Термообработанный тёмный гранит");
            named(Masonry.SMOOTH_BEDDED_SANDSTONE, "Smooth Bedded Sandstone", "Гладкий слоистый песчаник");
            named(Masonry.MICA_WINDOW, "Mica Window", "Слюдяное окно");
            named(Masonry.KIMBERLITE_CLAY, "Kimberlite Clay", "Кимберлитовая глина");
            named(Masonry.SHALE_SHINGLES, "Shale Shingles", "Сланцевые пластины");
            named(Masonry.BAKED_SHALE, "Baked Shale", "Обожжённый сланец");
            named(Masonry.SHALE_ROOF_TILES, "Shale Roof Tiles", "Сланцевая кровля");
            shapes(Masonry.SHALE_ROOF, "Shale Roof Tile", "сланцевой кровли");
            named(Masonry.PHYLLITE_TILES, "Phyllite Roof Tiles", "Филлитовая кровля");
            shapes(Masonry.PHYLLITE_ROOF, "Phyllite Roof Tile", "филлитовой кровли");
            named(Masonry.REED_THATCH, "Reed Thatch", "Камышовая солома");
            shapes(Masonry.REED_THATCH_SHAPES, "Reed Thatch", "камышовой соломы");
            named(Masonry.DRY_REED_THATCH, "Dry Reed Thatch", "Сухая камышовая солома");
            shapes(Masonry.DRY_REED_THATCH_SHAPES, "Dry Reed Thatch", "сухой камышовой соломы");
            shapes(Masonry.MARBLE_BRICKS, "Marble Brick", "мраморных кирпичей");
            shapes(Masonry.MOSSY_LIMESTONE, "Mossy Limestone", "мшистого известняка");
            shapes(Masonry.QUARTZITE_TILE_SHAPES, "Quartzite Tile", "кварцитовой плитки");
            shapes(Masonry.SCHIST_TILE_SHAPES, "Schist Tile", "плитки из кристаллического сланца");
            shapes(Masonry.AMPHIBOLITE_TILE_SHAPES, "Amphibolite Tile", "амфиболитовой плитки");
            shapes(Masonry.GNEISS_COBBLE_SHAPES, "Gneiss Cobble", "гнейсового бута");
            shapes(Masonry.FLAMED_DARK_GRANITE_SHAPES, "Flamed Dark Granite", "термообработанного тёмного гранита");
            shapes(Masonry.SMOOTH_BEDDED_SANDSTONE_SHAPES, "Smooth Bedded Sandstone", "гладкого слоистого песчаника");
            shapes(Masonry.BAKED_SHALE_SHAPES, "Baked Shale", "обожжённого сланца");
            named(Masonry.MOSSY_LIMESTONE_BRICK_SHAPES.stairs(), "Mossy Limestone Brick Stairs", "Кирпичные ступени из мшистого известняка");
            named(Masonry.MOSSY_LIMESTONE_BRICK_SHAPES.slab(), "Mossy Limestone Brick Slab", "Кирпичная плита из мшистого известняка");
            named(Masonry.MOSSY_LIMESTONE_BRICK_SHAPES.wall(), "Mossy Limestone Brick Wall", "Кирпичная стена из мшистого известняка");
            shapes(Masonry.WET_LIMESTONE, "Wet Limestone", "влажного известняка");
            shapes(Masonry.CRACKED_MUD_TILE_SHAPES, "Cracked Mud Tile", "плитки из потрескавшегося ила");
            named(Masonry.MOSSY_LIMESTONE_BRICKS, "Mossy Limestone Bricks", "Мшистые кирпичи из известняка");
            named(Masonry.CRACKED_MUD_TILES, "Cracked Mud Tiles", "Плитка из потрескавшегося ила");
            named(Masonry.WILLOW_BARK, "Willow Bark", "Ивовая кора");
            named(Masonry.WILLOW_BARK_TEA, "Willow Bark Tea", "Чай из ивовой коры");
            named(Masonry.WICKER_BASKET, "Wicker Basket", "Плетёная корзина");
            add("container.altum.wicker_basket", ru ? "Плетёная корзина" : "Wicker Basket");
            add("emi.category.altum.drying", ru ? "Сушка в корзине" : "Basket Drying");
            add("jei.altum.drying", ru ? "Сушка в корзине" : "Basket Drying");
            add("jei.altum.drying.time", ru ? "%s с" : "%s s");
            named(Masonry.SPANISH_MOSS_BLOCK, "Spanish Moss Bale", "Тюк испанского мха");
            named(Masonry.GLOWING_ROPE, "Glowing Rope", "Светящаяся верёвка");
            named(Masonry.GLOWWORM_LANTERN, "Glowworm Lantern", "Фонарь со светлячками");
            for (var entry : Masonry.LIME_PLASTER.entrySet()) {
                String color = entry.getKey().getSerializedName();
                if (entry.getKey() == net.minecraft.world.item.DyeColor.WHITE) named(entry.getValue(), "Lime Plaster", "Известковая штукатурка");
                else named(entry.getValue(), english(color) + " Lime Plaster", COLOR_RU.get(color) + " известковая штукатурка");
            }
        }

        @Override
        protected void addTranslations() {
            add("generator.altum.world", "Altum");
            for (String[] text : me.nyxia.altum.UiStrings.ALL) add(text[0], ru ? text[2] : text[1]);
            add("itemGroup.altum", "Altum");
            add("itemGroup.altum.section.willow_swamp", ru ? "Болота Атчафалайя" : "Atchafalaya Swamps");
            add("itemGroup.altum.section.glowing_caves", ru ? "Светящиеся пещеры" : "Glowing Caves");
            add("itemGroup.altum.section.dry_rivers", ru ? "Пересохшие реки" : "Dry Rivers");
            add("itemGroup.altum.section.sedimentary", ru ? "Осадочные породы" : "Sedimentary Rocks");
            add("itemGroup.altum.section.metamorphic", ru ? "Метаморфические породы" : "Metamorphic Rocks");
            add("itemGroup.altum.section.basement", ru ? "Кристаллический фундамент" : "Crystalline Basement");
            add("itemGroup.altum.section.mantle", ru ? "Мантия" : "Mantle");
            add("itemGroup.altum.section.limestone_masonry", ru ? "Известняк" : "Limestone");
            add("itemGroup.altum.section.masonry", ru ? "Строительный камень" : "Building Stone");
            add("itemGroup.altum.section.finishing", ru ? "Кровля и отделка" : "Roofs and Finishes");
            block(ModBlocks.CYPRESS_KNEE, "Cypress Knee", "Кипарисовый корень");
            block(ModBlocks.WILLOW_LOG, "Willow Log", "Ивовое бревно");
            block(ModBlocks.WILLOW_PLANKS, "Willow Planks", "Ивовые доски");
            block(ModBlocks.WILLOW_WOOD, "Willow Wood", "Ивовая древесина");
            block(ModBlocks.STRIPPED_WILLOW_LOG, "Stripped Willow Log", "Обтёсанное ивовое бревно");
            block(ModBlocks.STRIPPED_WILLOW_WOOD, "Stripped Willow Wood", "Обтёсанная ивовая древесина");
            block(ModBlocks.WILLOW_STAIRS, "Willow Stairs", "Ивовые ступеньки");
            block(ModBlocks.WILLOW_SLAB, "Willow Slab", "Ивовая плита");
            block(ModBlocks.WILLOW_FENCE, "Willow Fence", "Ивовый забор");
            block(ModBlocks.WILLOW_FENCE_GATE, "Willow Fence Gate", "Ивовая калитка");
            block(ModBlocks.WILLOW_DOOR, "Willow Door", "Ивовая дверь");
            block(ModBlocks.WILLOW_TRAPDOOR, "Willow Trapdoor", "Ивовый люк");
            block(ModBlocks.WILLOW_PRESSURE_PLATE, "Willow Pressure Plate", "Ивовая нажимная плита");
            block(ModBlocks.WILLOW_BUTTON, "Willow Button", "Ивовая кнопка");
            block(ModBlocks.WILLOW_SIGN, "Willow Sign", "Ивовая табличка");
            block(ModBlocks.WILLOW_HANGING_SIGN, "Willow Hanging Sign", "Ивовая подвесная табличка");
            add(ModBlocks.WILLOW_BOAT.get(), ru ? "Ивовая лодка" : "Willow Boat");
            add(ModBlocks.WILLOW_CHEST_BOAT.get(), ru ? "Ивовая лодка с сундуком" : "Willow Boat with Chest");
            block(ModBlocks.WILLOW_LEAVES, "Willow Leaves", "Ивовая листва");
            block(ModBlocks.WILLOW_SAPLING, "Willow Sapling", "Саженец ивы");
            block(ModBlocks.SPANISH_MOSS, "Spanish Moss", "Испанский мох");
            block(ModBlocks.CATTAIL, "Cattail", "Рогоз");
            block(ModBlocks.REED, "Reed", "Камыш");
            block(ModBlocks.DRY_CATTAIL, "Dry Cattail", "Сухой рогоз");
            block(ModBlocks.WATER_GRASS, "Water Grass", "Водная трава");
            block(ModBlocks.SILT, "Silt", "Илистая почва");
            block(ModBlocks.MARBLE, "White Marble", "Белый мрамор");
            block(ModBlocks.POLISHED_MARBLE, "Polished Marble", "Полированный мрамор");
            block(ModBlocks.MARBLE_STAIRS, "White Marble Stairs", "Ступени из белого мрамора");
            block(ModBlocks.MARBLE_SLAB, "White Marble Slab", "Плита из белого мрамора");
            block(ModBlocks.MARBLE_WALL, "White Marble Wall", "Стена из белого мрамора");
            block(ModBlocks.POLISHED_MARBLE_STAIRS, "Polished Marble Stairs", "Ступени из полированного мрамора");
            block(ModBlocks.POLISHED_MARBLE_SLAB, "Polished Marble Slab", "Плита из полированного мрамора");
            block(ModBlocks.POLISHED_MARBLE_WALL, "Polished Marble Wall", "Стена из полированного мрамора");
            block(ModBlocks.LIMESTONE, "Limestone", "Известняк");
            block(ModBlocks.WET_LIMESTONE, "Wet Limestone", "Влажный известняк");
            block(ModBlocks.MOSSY_LIMESTONE, "Mossy Limestone", "Мшистый известняк");
            block(ModBlocks.LIMESTONE_SPIKE, "Limestone Spike", "Известняковый сталактит");
            block(ModBlocks.GLOWWORMS, "Glowworms", "Светящиеся личинки");
            block(ModBlocks.GLOWING_THREADS, "Glowing Threads", "Светящиеся нити");
            block(ModBlocks.CRACKED_MUD, "Cracked Mud", "Потрескавшийся ил");
            block(ModBlocks.GLOWWORM_JAR, "Jar of Glowworms", "Банка со светлячками");
            block(ModBlocks.CATTAIL_TORCH, "Cattail Torch", "Камышовый факел");
            block(ModBlocks.MARBLE_PILLAR, "Marble Pillar", "Мраморная колонна");
            block(ModBlocks.CHISELED_MARBLE, "Chiseled Marble", "Резной мрамор");
            block(ModBlocks.MARBLE_BRICKS, "Marble Bricks", "Мраморные кирпичи");
            add(ModBlocks.ROASTED_CATTAIL_ROOT.get(), ru ? "Печёный корень рогоза" : "Roasted Cattail Root");
            add(ModBlocks.SLAKED_LIME.get(), ru ? "Гашёная известь" : "Slaked Lime");
            block(ModBlocks.DRY_REEDS, "Dry Reeds", "Сухой камыш");
            block(ModBlocks.SILTSTONE, "Siltstone", "Алевролит");
            block(ModBlocks.BEDDED_SANDSTONE, "Bedded Sandstone", "Слоистый песчаник");
            block(ModBlocks.MUDSTONE, "Mudstone", "Аргиллит");
            block(ModBlocks.SHALE, "Shale", "Глинистый сланец");
            block(ModBlocks.SCHIST, "Schist", "Кристаллический сланец");
            block(ModBlocks.QUARTZITE, "Quartzite", "Кварцит");
            block(ModBlocks.PHYLLITE, "Phyllite", "Филлит");
            block(ModBlocks.GNEISS, "Gneiss", "Гнейс");
            block(ModBlocks.DARK_GRANITE, "Dark Granite", "Тёмный гранит");
            block(ModBlocks.GABBRO, "Gabbro", "Габбро");
            block(ModBlocks.AMPHIBOLITE, "Amphibolite", "Амфиболит");
            block(ModBlocks.MIGMATITE, "Migmatite", "Мигматит");
            block(ModBlocks.PERIDOTITE, "Peridotite", "Перидотит");
            block(ModBlocks.ECLOGITE, "Eclogite", "Эклогит");
            block(ModBlocks.KIMBERLITE, "Kimberlite", "Кимберлит");
            block(ModBlocks.HORNFELS, "Hornfels", "Роговик");
            for (var rock : me.nyxia.altum.block.RockOres.ROCKS) {
                for (var kind : me.nyxia.altum.block.RockOres.Kind.values()) {
                    add(ModBlocks.ROCK_ORES.get(rock.name()).get(kind).get(),
                            ru ? ORE_RU.get(kind) + " в " + ROCK_IN.get(rock.name()) : english(rock.name()) + " " + ORE_EN.get(kind));
                }
            }
            block(ModBlocks.UNEXPLORED_ROCK, "Unexplored Rock", "Неразведанная порода");
            masonry();
            block(ModBlocks.POLISHED_SILTSTONE, "Polished Siltstone", "Полированный алевролит");
            block(ModBlocks.SILTSTONE_BRICKS, "Siltstone Bricks", "Алевролитовые кирпичи");
            block(ModBlocks.SILTSTONE_STAIRS, "Siltstone Stairs", "Ступени из алевролита");
            block(ModBlocks.SILTSTONE_SLAB, "Siltstone Slab", "Плита из алевролита");
            block(ModBlocks.SILTSTONE_WALL, "Siltstone Wall", "Стена из алевролита");
            block(ModBlocks.POLISHED_SILTSTONE_STAIRS, "Polished Siltstone Stairs", "Ступени из полированного алевролита");
            block(ModBlocks.POLISHED_SILTSTONE_SLAB, "Polished Siltstone Slab", "Плита из полированного алевролита");
            block(ModBlocks.POLISHED_SILTSTONE_WALL, "Polished Siltstone Wall", "Стена из полированного алевролита");
            block(ModBlocks.SILTSTONE_BRICK_STAIRS, "Siltstone Brick Stairs", "Ступени из алевролитовых кирпичей");
            block(ModBlocks.SILTSTONE_BRICK_SLAB, "Siltstone Brick Slab", "Плита из алевролитовых кирпичей");
            block(ModBlocks.SILTSTONE_BRICK_WALL, "Siltstone Brick Wall", "Стена из алевролитовых кирпичей");
            for (var entry : BiomeNames.NAMES.entrySet()) {
                add("biome.altum." + entry.getKey(), ru ? entry.getValue()[1] : entry.getValue()[0]);
            }
        }
    }

    /** Russian names of the rocks that stones are cut from: nominative, genitive, and whether the noun is neuter. */
    private static final java.util.Map<String, String[]> STONE_RU = java.util.Map.ofEntries(
            java.util.Map.entry("gneiss", new String[]{"гнейс", "гнейса", ""}),
            java.util.Map.entry("dark_granite", new String[]{"тёмный гранит", "тёмного гранита", ""}),
            java.util.Map.entry("gabbro", new String[]{"габбро", "габбро", "n"}),
            java.util.Map.entry("migmatite", new String[]{"мигматит", "мигматита", ""}),
            java.util.Map.entry("quartzite", new String[]{"кварцит", "кварцита", ""}),
            java.util.Map.entry("schist", new String[]{"кристаллический сланец", "кристаллического сланца", ""}),
            java.util.Map.entry("amphibolite", new String[]{"амфиболит", "амфиболита", ""}),
            java.util.Map.entry("peridotite", new String[]{"перидотит", "перидотита", ""}),
            java.util.Map.entry("eclogite", new String[]{"эклогит", "эклогита", ""}),
            java.util.Map.entry("bedded_sandstone", new String[]{"слоистый песчаник", "слоистого песчаника", ""}),
            java.util.Map.entry("mudstone", new String[]{"аргиллит", "аргиллита", ""}),
            java.util.Map.entry("kimberlite", new String[]{"кимберлит", "кимберлита", ""}),
            java.util.Map.entry("hornfels", new String[]{"роговик", "роговика", ""}),
            java.util.Map.entry("limestone", new String[]{"известняк", "известняка", ""}),
            java.util.Map.entry("shale", new String[]{"глинистый сланец", "глинистого сланца", ""}),
            java.util.Map.entry("phyllite", new String[]{"филлит", "филлита", ""}));

    /** Russian feminine adjectives of the dye colours, for the plaster. */
    private static final java.util.Map<String, String> COLOR_RU = java.util.Map.ofEntries(
            java.util.Map.entry("orange", "Оранжевая"), java.util.Map.entry("magenta", "Сиреневая"), java.util.Map.entry("light_blue", "Голубая"),
            java.util.Map.entry("yellow", "Жёлтая"), java.util.Map.entry("lime", "Лаймовая"), java.util.Map.entry("pink", "Розовая"),
            java.util.Map.entry("gray", "Серая"), java.util.Map.entry("light_gray", "Светло-серая"), java.util.Map.entry("cyan", "Бирюзовая"),
            java.util.Map.entry("purple", "Фиолетовая"), java.util.Map.entry("blue", "Синяя"), java.util.Map.entry("brown", "Коричневая"),
            java.util.Map.entry("green", "Зелёная"), java.util.Map.entry("red", "Красная"), java.util.Map.entry("black", "Чёрная"));

    /** Russian names of the ores ("Железная руда") and of the rocks in the prepositional case ("в гнейсе"). */
    private static final java.util.Map<me.nyxia.altum.block.RockOres.Kind, String> ORE_RU = java.util.Map.of(
            me.nyxia.altum.block.RockOres.Kind.COAL, "Угольная руда", me.nyxia.altum.block.RockOres.Kind.IRON, "Железная руда", me.nyxia.altum.block.RockOres.Kind.COPPER, "Медная руда", me.nyxia.altum.block.RockOres.Kind.GOLD, "Золотая руда",
            me.nyxia.altum.block.RockOres.Kind.REDSTONE, "Редстоуновая руда", me.nyxia.altum.block.RockOres.Kind.LAPIS, "Лазуритовая руда", me.nyxia.altum.block.RockOres.Kind.DIAMOND, "Алмазная руда",
            me.nyxia.altum.block.RockOres.Kind.EMERALD, "Изумрудная руда");
    private static final java.util.Map<me.nyxia.altum.block.RockOres.Kind, String> ORE_EN = java.util.Map.of(
            me.nyxia.altum.block.RockOres.Kind.COAL, "Coal Ore", me.nyxia.altum.block.RockOres.Kind.IRON, "Iron Ore", me.nyxia.altum.block.RockOres.Kind.COPPER, "Copper Ore", me.nyxia.altum.block.RockOres.Kind.GOLD, "Gold Ore",
            me.nyxia.altum.block.RockOres.Kind.REDSTONE, "Redstone Ore", me.nyxia.altum.block.RockOres.Kind.LAPIS, "Lapis Lazuli Ore", me.nyxia.altum.block.RockOres.Kind.DIAMOND, "Diamond Ore", me.nyxia.altum.block.RockOres.Kind.EMERALD, "Emerald Ore");
    private static final java.util.Map<String, String> ROCK_IN = java.util.Map.ofEntries(
            java.util.Map.entry("bedded_sandstone", "слоистом песчанике"), java.util.Map.entry("mudstone", "аргиллите"),
            java.util.Map.entry("shale", "глинистом сланце"), java.util.Map.entry("schist", "кристаллическом сланце"),
            java.util.Map.entry("quartzite", "кварците"), java.util.Map.entry("phyllite", "филлите"), java.util.Map.entry("gneiss", "гнейсе"),
            java.util.Map.entry("dark_granite", "тёмном граните"), java.util.Map.entry("gabbro", "габбро"),
            java.util.Map.entry("amphibolite", "амфиболите"), java.util.Map.entry("migmatite", "мигматите"),
            java.util.Map.entry("peridotite", "перидотите"), java.util.Map.entry("eclogite", "эклогите"),
            java.util.Map.entry("kimberlite", "кимберлите"), java.util.Map.entry("hornfels", "роговике"));

    /** "dark_granite" -> "Dark Granite". */
    private static String english(String id) {
        var words = new StringBuilder();
        for (String word : id.split("_")) {
            if (!words.isEmpty()) words.append(' ');
            words.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return words.toString();
    }

    /** The vanilla tag of each kind of ore (block side; item tags are copied from them). */
    static final java.util.Map<me.nyxia.altum.block.RockOres.Kind, net.minecraft.tags.TagKey<Block>> ORE_TAGS = java.util.Map.of(
            me.nyxia.altum.block.RockOres.Kind.COAL, BlockTags.COAL_ORES, me.nyxia.altum.block.RockOres.Kind.IRON, BlockTags.IRON_ORES, me.nyxia.altum.block.RockOres.Kind.COPPER, BlockTags.COPPER_ORES,
            me.nyxia.altum.block.RockOres.Kind.GOLD, BlockTags.GOLD_ORES, me.nyxia.altum.block.RockOres.Kind.REDSTONE, BlockTags.REDSTONE_ORES, me.nyxia.altum.block.RockOres.Kind.LAPIS, BlockTags.LAPIS_ORES,
            me.nyxia.altum.block.RockOres.Kind.DIAMOND, BlockTags.DIAMOND_ORES, me.nyxia.altum.block.RockOres.Kind.EMERALD, BlockTags.EMERALD_ORES);

    static final class Tags extends BlockTagsProvider {
        private void masonryTags() {
            var pickaxe = tag(BlockTags.MINEABLE_WITH_PICKAXE);
            for (var f : Masonry.FAMILIES.values()) {
                int tier = 0;
                for (var rock : me.nyxia.altum.block.RockOres.ROCKS) {
                    if (rock.name().equals(f.rock)) tier = rock.hardness() >= 6 ? 2 : rock.hardness() >= 4 ? 1 : 0;
                }
                for (var holder : f.blocks) {
                    Block block = (Block) holder.get();
                    pickaxe.add(block);
                    if (tier == 1) tag(BlockTags.NEEDS_STONE_TOOL).add(block);
                    if (tier == 2) tag(BlockTags.NEEDS_IRON_TOOL).add(block);
                }
                shapeTags(f.rawShapes);
                if (f.polished != null) shapeTags(f.polished);
                if (f.bricks != null) shapeTags(f.bricks);
            }
            for (var holder : List.of(Masonry.QUARTZITE_TILES, Masonry.SCHIST_TILES, Masonry.AMPHIBOLITE_TILES, Masonry.GNEISS_COBBLE,
                    Masonry.FLAMED_DARK_GRANITE, Masonry.SMOOTH_BEDDED_SANDSTONE, Masonry.BAKED_SHALE, Masonry.SHALE_ROOF_TILES,
                    Masonry.PHYLLITE_TILES,
 Masonry.MOSSY_LIMESTONE_BRICKS,
                    Masonry.CRACKED_MUD_TILES)) {
                pickaxe.add(holder.get());
            }
            pickaxe.add(Masonry.GLOWWORM_LANTERN.get());
            Masonry.LIME_PLASTER.values().forEach(b -> pickaxe.add(b.get()));
            tag(BlockTags.NEEDS_STONE_TOOL).add(Masonry.QUARTZITE_TILES.get(), Masonry.AMPHIBOLITE_TILES.get(), Masonry.FLAMED_DARK_GRANITE.get());
            for (var shapes : List.of(Masonry.QUARTZITE_TILE_SHAPES, Masonry.AMPHIBOLITE_TILE_SHAPES, Masonry.FLAMED_DARK_GRANITE_SHAPES)) {
                shapes.shapes().forEach(h -> tag(BlockTags.NEEDS_STONE_TOOL).add((Block) h.get()));
            }
            for (var shapes : List.of(Masonry.SHALE_ROOF, Masonry.PHYLLITE_ROOF, Masonry.MARBLE_BRICKS, Masonry.MOSSY_LIMESTONE,
                    Masonry.QUARTZITE_TILE_SHAPES, Masonry.SCHIST_TILE_SHAPES, Masonry.AMPHIBOLITE_TILE_SHAPES, Masonry.GNEISS_COBBLE_SHAPES, Masonry.FLAMED_DARK_GRANITE_SHAPES, Masonry.SMOOTH_BEDDED_SANDSTONE_SHAPES, Masonry.BAKED_SHALE_SHAPES, Masonry.MOSSY_LIMESTONE_BRICK_SHAPES, Masonry.WET_LIMESTONE, Masonry.CRACKED_MUD_TILE_SHAPES)) {
                shapes.shapes().forEach(h -> pickaxe.add((Block) h.get()));
                shapeTags(shapes);
            }
            for (var shapes : List.of(Masonry.REED_THATCH_SHAPES, Masonry.DRY_REED_THATCH_SHAPES)) {
                tag(BlockTags.MINEABLE_WITH_HOE).add((Block) shapes.base().get());
                shapes.shapes().forEach(h -> tag(BlockTags.MINEABLE_WITH_HOE).add((Block) h.get()));
                shapeTags(shapes);
            }
            tag(BlockTags.MINEABLE_WITH_HOE).add(Masonry.SPANISH_MOSS_BLOCK.get());
            tag(BlockTags.CLIMBABLE).add(Masonry.GLOWING_ROPE.get());
            tag(BlockTags.MINEABLE_WITH_SHOVEL).add(Masonry.KIMBERLITE_CLAY.get());
            tag(BlockTags.MINEABLE_WITH_AXE).add(Masonry.WICKER_BASKET.get());
            for (Block stone : rawStones()) tag(net.neoforged.neoforge.common.Tags.Blocks.STONES).add(stone);
        }

        private void shapeTags(Masonry.Shapes shapes) {
            if (shapes.stairs() != null) tag(BlockTags.STAIRS).add(shapes.stairs().get());
            if (shapes.slab() != null) tag(BlockTags.SLABS).add(shapes.slab().get());
            if (shapes.wall() != null) tag(BlockTags.WALLS).add(shapes.wall().get());
        }

        Tags(PackOutput output, CompletableFuture<HolderLookup.Provider> lookup, ExistingFileHelper files) {
            super(output, lookup, Altum.MODID, files);
        }

        @Override
        protected void addTags(HolderLookup.Provider provider) {
            var stones = List.of(ModBlocks.MARBLE.get(),
 ModBlocks.POLISHED_MARBLE.get(), ModBlocks.LIMESTONE.get(),
                    ModBlocks.WET_LIMESTONE.get(), ModBlocks.MOSSY_LIMESTONE.get(), ModBlocks.SILTSTONE.get(),
                    ModBlocks.MARBLE_PILLAR.get(), ModBlocks.CHISELED_MARBLE.get(), ModBlocks.MARBLE_BRICKS.get(),
                    ModBlocks.POLISHED_SILTSTONE.get(), ModBlocks.SILTSTONE_BRICKS.get());
            var stairs = List.of(ModBlocks.MARBLE_STAIRS.get(), ModBlocks.POLISHED_MARBLE_STAIRS.get(),
                    ModBlocks.SILTSTONE_STAIRS.get(), ModBlocks.POLISHED_SILTSTONE_STAIRS.get(), ModBlocks.SILTSTONE_BRICK_STAIRS.get());
            var slabs = List.of(ModBlocks.MARBLE_SLAB.get(), ModBlocks.POLISHED_MARBLE_SLAB.get(),
                    ModBlocks.SILTSTONE_SLAB.get(), ModBlocks.POLISHED_SILTSTONE_SLAB.get(), ModBlocks.SILTSTONE_BRICK_SLAB.get());
            var walls = List.of(ModBlocks.MARBLE_WALL.get(), ModBlocks.POLISHED_MARBLE_WALL.get(),
                    ModBlocks.SILTSTONE_WALL.get(), ModBlocks.POLISHED_SILTSTONE_WALL.get(), ModBlocks.SILTSTONE_BRICK_WALL.get());
            // Rocks of the underground layers: in the tags that ores, carvers and cave features work on (the upper
            // layers take stone ores, the deep ones deepslate ores).
            var upperRocks = List.of(ModBlocks.BEDDED_SANDSTONE.get(), ModBlocks.MUDSTONE.get(), ModBlocks.SHALE.get(), ModBlocks.SCHIST.get(), ModBlocks.QUARTZITE.get(), ModBlocks.PHYLLITE.get(), ModBlocks.GNEISS.get());
            var deepRocks = List.of(ModBlocks.DARK_GRANITE.get(), ModBlocks.GABBRO.get(), ModBlocks.AMPHIBOLITE.get(), ModBlocks.MIGMATITE.get(), ModBlocks.PERIDOTITE.get(), ModBlocks.ECLOGITE.get(), ModBlocks.KIMBERLITE.get(), ModBlocks.HORNFELS.get());
            for (var list : List.of(upperRocks, deepRocks)) {
                list.forEach(tag(BlockTags.MINEABLE_WITH_PICKAXE)::add);
                list.forEach(tag(BlockTags.BASE_STONE_OVERWORLD)::add);
                list.forEach(tag(BlockTags.OVERWORLD_CARVER_REPLACEABLES)::add);
                list.forEach(tag(BlockTags.DRIPSTONE_REPLACEABLE)::add);
            }
            upperRocks.forEach(tag(BlockTags.STONE_ORE_REPLACEABLES)::add);
            deepRocks.forEach(tag(BlockTags.DEEPSLATE_ORE_REPLACEABLES)::add);
            tag(BlockTags.STONE_ORE_REPLACEABLES).add(ModBlocks.LIMESTONE.get(), ModBlocks.MARBLE.get());
            tag(BlockTags.OVERWORLD_CARVER_REPLACEABLES).add(ModBlocks.LIMESTONE.get(), ModBlocks.MARBLE.get());
            tag(BlockTags.BASE_STONE_OVERWORLD).add(ModBlocks.LIMESTONE.get(), ModBlocks.MARBLE.get());
            tag(BlockTags.NEEDS_STONE_TOOL).add(ModBlocks.DARK_GRANITE.get(), ModBlocks.GABBRO.get(), ModBlocks.AMPHIBOLITE.get(),
                    ModBlocks.MIGMATITE.get(), ModBlocks.HORNFELS.get());
            tag(BlockTags.NEEDS_IRON_TOOL).add(ModBlocks.PERIDOTITE.get(), ModBlocks.ECLOGITE.get(), ModBlocks.KIMBERLITE.get());
            // Ores in the rocks: in the vanilla and common ore tags, needing the better of the ore's and the rock's tool.
            for (var rock : me.nyxia.altum.block.RockOres.ROCKS) {
                int rockTier = rock.hardness() >= 6 ? 2 : rock.hardness() >= 4 ? 1 : 0;
                for (var entry : ModBlocks.ROCK_ORES.get(rock.name()).entrySet()) {
                    Block ore = entry.getValue().get();
                    var kind = entry.getKey();
                    tag(BlockTags.MINEABLE_WITH_PICKAXE).add(ore);
                    tag(ORE_TAGS.get(kind)).add(ore);
                    tag(net.neoforged.neoforge.common.Tags.Blocks.ORES).add(ore);
                    tag(net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.BLOCK,
                            ResourceLocation.fromNamespaceAndPath("c", "ores/" + kind.id()))).add(ore);
                    int tier = Math.max(rockTier, kind.tier);
                    if (tier == 1) tag(BlockTags.NEEDS_STONE_TOOL).add(ore);
                    if (tier == 2) tag(BlockTags.NEEDS_IRON_TOOL).add(ore);
                }
            }
            masonryTags();
            // Unexplored rock (the deferred depth) survives everything that could break or replace it.
            var unexplored = ModBlocks.UNEXPLORED_ROCK.get();
            tag(BlockTags.WITHER_IMMUNE).add(unexplored);
            tag(BlockTags.DRAGON_IMMUNE).add(unexplored);
            tag(BlockTags.FEATURES_CANNOT_REPLACE).add(unexplored);
            tag(BlockTags.GEODE_INVALID_BLOCKS).add(unexplored);
            var pickaxe = tag(BlockTags.MINEABLE_WITH_PICKAXE);
            stones.forEach(pickaxe::add);
            stairs.forEach(pickaxe::add);
            slabs.forEach(pickaxe::add);
            walls.forEach(pickaxe::add);
            pickaxe.add(ModBlocks.LIMESTONE_SPIKE.get());
            stairs.forEach(tag(BlockTags.STAIRS)::add);
            slabs.forEach(tag(BlockTags.SLABS)::add);
            walls.forEach(tag(BlockTags.WALLS)::add);
            var willowLogs = net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.BLOCK,
                    ResourceLocation.fromNamespaceAndPath(Altum.MODID, "willow_logs"));
            tag(willowLogs).add(ModBlocks.WILLOW_LOG.get(), ModBlocks.WILLOW_WOOD.get(), ModBlocks.STRIPPED_WILLOW_LOG.get(),
                    ModBlocks.STRIPPED_WILLOW_WOOD.get());
            tag(BlockTags.LOGS_THAT_BURN).addTag(willowLogs);
            tag(BlockTags.MINEABLE_WITH_AXE).add(ModBlocks.CYPRESS_KNEE.get(), ModBlocks.WILLOW_LOG.get(), ModBlocks.WILLOW_PLANKS.get(), ModBlocks.WILLOW_WOOD.get(),
                    ModBlocks.STRIPPED_WILLOW_LOG.get(), ModBlocks.STRIPPED_WILLOW_WOOD.get(), ModBlocks.WILLOW_STAIRS.get(),
                    ModBlocks.WILLOW_SLAB.get(), ModBlocks.WILLOW_FENCE.get(), ModBlocks.WILLOW_FENCE_GATE.get(), ModBlocks.WILLOW_DOOR.get(),
                    ModBlocks.WILLOW_TRAPDOOR.get(), ModBlocks.WILLOW_PRESSURE_PLATE.get(), ModBlocks.WILLOW_BUTTON.get(),
                    ModBlocks.WILLOW_SIGN.get(), ModBlocks.WILLOW_WALL_SIGN.get(), ModBlocks.WILLOW_HANGING_SIGN.get(),
                    ModBlocks.WILLOW_WALL_HANGING_SIGN.get());
            tag(BlockTags.WOODEN_STAIRS).add(ModBlocks.WILLOW_STAIRS.get());
            tag(BlockTags.WOODEN_SLABS).add(ModBlocks.WILLOW_SLAB.get());
            tag(BlockTags.WOODEN_FENCES).add(ModBlocks.WILLOW_FENCE.get());
            tag(BlockTags.FENCE_GATES).add(ModBlocks.WILLOW_FENCE_GATE.get());
            tag(BlockTags.WOODEN_DOORS).add(ModBlocks.WILLOW_DOOR.get());
            tag(BlockTags.WOODEN_TRAPDOORS).add(ModBlocks.WILLOW_TRAPDOOR.get());
            tag(BlockTags.WOODEN_PRESSURE_PLATES).add(ModBlocks.WILLOW_PRESSURE_PLATE.get());
            tag(BlockTags.WOODEN_BUTTONS).add(ModBlocks.WILLOW_BUTTON.get());
            tag(BlockTags.STANDING_SIGNS).add(ModBlocks.WILLOW_SIGN.get());
            tag(BlockTags.WALL_SIGNS).add(ModBlocks.WILLOW_WALL_SIGN.get());
            tag(BlockTags.CEILING_HANGING_SIGNS).add(ModBlocks.WILLOW_HANGING_SIGN.get());
            tag(BlockTags.WALL_HANGING_SIGNS).add(ModBlocks.WILLOW_WALL_HANGING_SIGN.get());
            tag(BlockTags.MINEABLE_WITH_HOE).add(ModBlocks.WILLOW_LEAVES.get(), ModBlocks.SPANISH_MOSS.get(), ModBlocks.GLOWING_THREADS.get());
            tag(BlockTags.MINEABLE_WITH_SHOVEL).add(ModBlocks.SILT.get(), ModBlocks.CRACKED_MUD.get());

            tag(BlockTags.OVERWORLD_NATURAL_LOGS).add(ModBlocks.WILLOW_LOG.get());
            tag(BlockTags.PLANKS).add(ModBlocks.WILLOW_PLANKS.get());
            tag(BlockTags.LEAVES).add(ModBlocks.WILLOW_LEAVES.get());
            tag(BlockTags.SAPLINGS).add(ModBlocks.WILLOW_SAPLING.get());
            tag(BlockTags.DIRT).add(ModBlocks.SILT.get(), ModBlocks.CRACKED_MUD.get());
            // A water bottle soaks cracked mud back into mud, as it does with dirt.
            tag(BlockTags.CONVERTABLE_TO_MUD).add(ModBlocks.CRACKED_MUD.get());
            tag(BlockTags.REPLACEABLE_BY_TREES).add(ModBlocks.SPANISH_MOSS.get(), ModBlocks.WATER_GRASS.get(), ModBlocks.CATTAIL.get(),
                    ModBlocks.GLOWING_THREADS.get(), ModBlocks.DRY_REEDS.get(), ModBlocks.REED.get(), ModBlocks.DRY_CATTAIL.get());
            tag(BlockTags.OVERWORLD_CARVER_REPLACEABLES).add(ModBlocks.SILT.get(), ModBlocks.CRACKED_MUD.get()).add(stones.toArray(Block[]::new));
            tag(BlockTags.SWORD_EFFICIENT).add(ModBlocks.CATTAIL.get(), ModBlocks.SPANISH_MOSS.get(), ModBlocks.DRY_REEDS.get(),
                    ModBlocks.REED.get(), ModBlocks.DRY_CATTAIL.get());
        }
    }

    /** The raw rocks that count as stone for vanilla recipes (furnaces, stone tools) and for other mods. */
    static List<Block> rawStones() {
        var list = new java.util.ArrayList<Block>();
        for (var rock : me.nyxia.altum.block.RockOres.ROCKS) list.add(rock.block().get());
        list.addAll(List.of(ModBlocks.LIMESTONE.get(), ModBlocks.MARBLE.get(),
 ModBlocks.SILTSTONE.get()));
        return list;
    }

    static final class ItemTags_ extends ItemTagsProvider {
        private void masonryTags() {
            for (Block stone : rawStones()) {
                tag(ItemTags.STONE_CRAFTING_MATERIALS).add(stone.asItem());
                tag(ItemTags.STONE_TOOL_MATERIALS).add(stone.asItem());
            }
            copy(net.neoforged.neoforge.common.Tags.Blocks.STONES, net.neoforged.neoforge.common.Tags.Items.STONES);
            // Slaked lime is a white dye for every recipe that takes the tag.
            tag(net.neoforged.neoforge.common.Tags.Items.DYES_WHITE).add(ModBlocks.SLAKED_LIME.get());
            tag(net.neoforged.neoforge.common.Tags.Items.DYES).add(ModBlocks.SLAKED_LIME.get());
        }

        ItemTags_(PackOutput output, CompletableFuture<HolderLookup.Provider> lookup,
                  CompletableFuture<TagLookup<Block>> blockTags, ExistingFileHelper files) {
            super(output, lookup, blockTags, Altum.MODID, files);
        }

        @Override
        protected void addTags(HolderLookup.Provider provider) {
            copy(net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.BLOCK,
                            ResourceLocation.fromNamespaceAndPath(Altum.MODID, "willow_logs")),
                    net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.ITEM,
                            ResourceLocation.fromNamespaceAndPath(Altum.MODID, "willow_logs")));
            copy(BlockTags.LOGS_THAT_BURN, ItemTags.LOGS_THAT_BURN);
            copy(BlockTags.WOODEN_STAIRS, ItemTags.WOODEN_STAIRS);
            copy(BlockTags.WOODEN_SLABS, ItemTags.WOODEN_SLABS);
            copy(BlockTags.WOODEN_FENCES, ItemTags.WOODEN_FENCES);
            copy(BlockTags.FENCE_GATES, ItemTags.FENCE_GATES);
            copy(BlockTags.WOODEN_DOORS, ItemTags.WOODEN_DOORS);
            copy(BlockTags.WOODEN_TRAPDOORS, ItemTags.WOODEN_TRAPDOORS);
            copy(BlockTags.WOODEN_PRESSURE_PLATES, ItemTags.WOODEN_PRESSURE_PLATES);
            copy(BlockTags.WOODEN_BUTTONS, ItemTags.WOODEN_BUTTONS);
            tag(ItemTags.SIGNS).add(ModBlocks.WILLOW_SIGN_ITEM.get());
            tag(ItemTags.HANGING_SIGNS).add(ModBlocks.WILLOW_HANGING_SIGN_ITEM.get());
            tag(ItemTags.BOATS).add(ModBlocks.WILLOW_BOAT.get());
            tag(ItemTags.CHEST_BOATS).add(ModBlocks.WILLOW_CHEST_BOAT.get());
            copy(BlockTags.PLANKS, ItemTags.PLANKS);
            copy(BlockTags.LEAVES, ItemTags.LEAVES);
            copy(BlockTags.SAPLINGS, ItemTags.SAPLINGS);
            copy(BlockTags.STAIRS, ItemTags.STAIRS);
            copy(BlockTags.SLABS, ItemTags.SLABS);
            copy(BlockTags.WALLS, ItemTags.WALLS);
            copy(BlockTags.DIRT, ItemTags.DIRT);
            masonryTags();
            copy(BlockTags.COAL_ORES, ItemTags.COAL_ORES);
            copy(BlockTags.IRON_ORES, ItemTags.IRON_ORES);
            copy(BlockTags.COPPER_ORES, ItemTags.COPPER_ORES);
            copy(BlockTags.GOLD_ORES, ItemTags.GOLD_ORES);
            copy(BlockTags.REDSTONE_ORES, ItemTags.REDSTONE_ORES);
            copy(BlockTags.LAPIS_ORES, ItemTags.LAPIS_ORES);
            copy(BlockTags.DIAMOND_ORES, ItemTags.DIAMOND_ORES);
            copy(BlockTags.EMERALD_ORES, ItemTags.EMERALD_ORES);
            copy(net.neoforged.neoforge.common.Tags.Blocks.ORES, net.neoforged.neoforge.common.Tags.Items.ORES);
            for (var kind : me.nyxia.altum.block.RockOres.Kind.values()) {
                copy(net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.BLOCK, ResourceLocation.fromNamespaceAndPath("c", "ores/" + kind.id())),
                        net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.ITEM, ResourceLocation.fromNamespaceAndPath("c", "ores/" + kind.id())));
            }
        }
    }

    static final class Loot extends BlockLootSubProvider {
        Loot(HolderLookup.Provider registries) {
            super(Set.of(), FeatureFlags.REGISTRY.allFlags(), registries);
        }

        @Override
        protected void generate() {
            dropSelf(ModBlocks.WILLOW_SIGN.get());
            dropSelf(ModBlocks.WILLOW_HANGING_SIGN.get());
            var oreKinds = new java.util.IdentityHashMap<Block, me.nyxia.altum.block.RockOres.Kind>();
            ModBlocks.ROCK_ORES.values().forEach(ores -> ores.forEach((kind, ore) -> oreKinds.put(ore.get(), kind)));
            for (var holder : ModBlocks.ALL) {
                Block block = holder.get();
                var kind = oreKinds.get(block);
                if (block == ModBlocks.UNEXPLORED_ROCK.get()) {
                    continue;
                } else if (kind != null) {
                    // What the vanilla ore of that kind drops (fortune, silk touch).
                    add(block, switch (kind) {
                        case COAL -> createOreDrop(block, net.minecraft.world.item.Items.COAL);
                        case IRON -> createOreDrop(block, net.minecraft.world.item.Items.RAW_IRON);
                        case COPPER -> createCopperOreDrops(block);
                        case GOLD -> createOreDrop(block, net.minecraft.world.item.Items.RAW_GOLD);
                        case REDSTONE -> createRedstoneOreDrops(block);
                        case LAPIS -> createLapisOreDrops(block);
                        case DIAMOND -> createOreDrop(block, net.minecraft.world.item.Items.DIAMOND);
                        case EMERALD -> createOreDrop(block, net.minecraft.world.item.Items.EMERALD);
                    });
                } else if (block == ModBlocks.WILLOW_LEAVES.get()) {
                    add(block, createLeavesDrops(block, ModBlocks.WILLOW_SAPLING.get(), NORMAL_LEAVES_SAPLING_CHANCES));
                } else if (block instanceof net.minecraft.world.level.block.DoorBlock) {
                    add(block, createDoorTable(block));
                } else if (block instanceof SlabBlock) {
                    add(block, createSlabItemTable(block));
                } else if (block instanceof DoublePlantBlock) {
                    add(block, createSinglePropConditionTable(block, DoublePlantBlock.HALF, DoubleBlockHalf.LOWER));
                } else if (block == ModBlocks.SPANISH_MOSS.get() || block == ModBlocks.WATER_GRASS.get() || block == ModBlocks.GLOWING_THREADS.get()) {
                    add(block, createShearsOnlyDrop(block));
                } else if (block == ModBlocks.GLOWWORMS.get()) {
                    add(block, createSilkTouchOnlyTable(block));
                } else {
                    dropSelf(block);
                }
            }
        }

        @Override
        protected Iterable<Block> getKnownBlocks() {
            var known = new java.util.ArrayList<Block>(ModBlocks.ALL.stream().map(h -> (Block) h.get()).toList());
            known.add(ModBlocks.WILLOW_SIGN.get());
            known.add(ModBlocks.WILLOW_HANGING_SIGN.get());
            return known;
        }
    }

    /** Furnace fuels and compostables. */
    static final class DataMaps extends net.neoforged.neoforge.common.data.DataMapProvider {
        DataMaps(PackOutput output, CompletableFuture<HolderLookup.Provider> lookup) {
            super(output, lookup);
        }

        @Override
        protected void gather() {
            // Dry reeds and cattails burn, but quickly (half an item each).
            var fuels = builder(net.neoforged.neoforge.registries.datamaps.builtin.NeoForgeDataMaps.FURNACE_FUELS);
            for (var plant : List.of(ModBlocks.DRY_REEDS, ModBlocks.DRY_CATTAIL)) {
                fuels.add(plant.get().asItem().builtInRegistryHolder(), new net.neoforged.neoforge.registries.datamaps.builtin.FurnaceFuel(100), false);
            }
            var compost = builder(net.neoforged.neoforge.registries.datamaps.builtin.NeoForgeDataMaps.COMPOSTABLES);
            for (var plant : List.of(ModBlocks.SPANISH_MOSS, ModBlocks.WATER_GRASS, ModBlocks.CATTAIL, ModBlocks.REED,
                    ModBlocks.DRY_REEDS, ModBlocks.DRY_CATTAIL, ModBlocks.WILLOW_LEAVES, ModBlocks.WILLOW_SAPLING)) {
                compost.add(plant.get().asItem().builtInRegistryHolder(), new net.neoforged.neoforge.registries.datamaps.builtin.Compostable(0.3f), false);
            }
        }
    }

    static final class Recipes extends RecipeProvider {
        Recipes(PackOutput output, CompletableFuture<HolderLookup.Provider> lookup) {
            super(output, lookup);
        }

        @Override
        protected void buildRecipes(RecipeOutput out) {
            var willowLogs = net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.ITEM,
                    ResourceLocation.fromNamespaceAndPath(Altum.MODID, "willow_logs"));
            planksFromLogs(out, ModBlocks.WILLOW_PLANKS.get(), willowLogs, 4);
            woodFromLogs(out, ModBlocks.WILLOW_WOOD.get(), ModBlocks.WILLOW_LOG.get());
            woodFromLogs(out, ModBlocks.STRIPPED_WILLOW_WOOD.get(), ModBlocks.STRIPPED_WILLOW_LOG.get());
            var planks = ModBlocks.WILLOW_PLANKS.get();
            var hasPlanks = has(planks);
            stairBuilder(ModBlocks.WILLOW_STAIRS.get(), Ingredient.of(planks)).group("wooden_stairs").unlockedBy("has_planks", hasPlanks).save(out);
            slab(out, RecipeCategory.BUILDING_BLOCKS, ModBlocks.WILLOW_SLAB.get(), planks);
            fenceBuilder(ModBlocks.WILLOW_FENCE.get(), Ingredient.of(planks)).group("wooden_fence").unlockedBy("has_planks", hasPlanks).save(out);
            fenceGateBuilder(ModBlocks.WILLOW_FENCE_GATE.get(), Ingredient.of(planks)).group("wooden_fence_gate").unlockedBy("has_planks", hasPlanks).save(out);
            doorBuilder(ModBlocks.WILLOW_DOOR.get(), Ingredient.of(planks)).group("wooden_door").unlockedBy("has_planks", hasPlanks).save(out);
            trapdoorBuilder(ModBlocks.WILLOW_TRAPDOOR.get(), Ingredient.of(planks)).group("wooden_trapdoor").unlockedBy("has_planks", hasPlanks).save(out);
            pressurePlate(out, ModBlocks.WILLOW_PRESSURE_PLATE.get(), planks);
            buttonBuilder(ModBlocks.WILLOW_BUTTON.get(), Ingredient.of(planks)).group("wooden_button").unlockedBy("has_planks", hasPlanks).save(out);
            signBuilder(ModBlocks.WILLOW_SIGN_ITEM.get(), Ingredient.of(planks)).group("wooden_sign").unlockedBy("has_planks", hasPlanks).save(out);
            hangingSign(out, ModBlocks.WILLOW_HANGING_SIGN_ITEM.get(), ModBlocks.STRIPPED_WILLOW_LOG.get());
            woodenBoat(out, ModBlocks.WILLOW_BOAT.get(), planks);
            chestBoat(out, ModBlocks.WILLOW_CHEST_BOAT.get(), ModBlocks.WILLOW_BOAT.get());
            moreRecipes(out);
            masonryRecipes(out);
            for (var kind : me.nyxia.altum.block.RockOres.Kind.values()) {
                var ores = ModBlocks.ROCK_ORES.values().stream().map(m -> (net.minecraft.world.level.ItemLike) m.get(kind).get()).toList();
                String result = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(kind.smelted).getPath();
                var ingredient = Ingredient.of(ores.toArray(net.minecraft.world.level.ItemLike[]::new));
                SimpleCookingRecipeBuilder.smelting(ingredient, RecipeCategory.MISC, kind.smelted, kind.experience, 200).group(result)
                        .unlockedBy("has_ore", has(ores.get(0))).save(out, id(result + "_from_smelting_rock_ores"));
                SimpleCookingRecipeBuilder.blasting(ingredient, RecipeCategory.MISC, kind.smelted, kind.experience, 100).group(result)
                        .unlockedBy("has_ore", has(ores.get(0))).save(out, id(result + "_from_blasting_rock_ores"));
            }
            ShapedRecipeBuilder.shaped(RecipeCategory.BUILDING_BLOCKS, ModBlocks.POLISHED_MARBLE.get(), 4)
                    .define('#', ModBlocks.MARBLE.get()).pattern("##").pattern("##")
                    .unlockedBy("has_marble", has(ModBlocks.MARBLE.get())).save(out);
            cutting(out, RecipeCategory.BUILDING_BLOCKS, ModBlocks.POLISHED_MARBLE.get(), ModBlocks.MARBLE.get(), 1);
            family(out, ModBlocks.MARBLE.get(), ModBlocks.MARBLE_STAIRS.get(), ModBlocks.MARBLE_SLAB.get(), ModBlocks.MARBLE_WALL.get());
            family(out, ModBlocks.POLISHED_MARBLE.get(), ModBlocks.POLISHED_MARBLE_STAIRS.get(), ModBlocks.POLISHED_MARBLE_SLAB.get(), ModBlocks.POLISHED_MARBLE_WALL.get());
            ShapedRecipeBuilder.shaped(RecipeCategory.BUILDING_BLOCKS, ModBlocks.POLISHED_SILTSTONE.get(), 4)
                    .define('#', ModBlocks.SILTSTONE.get()).pattern("##").pattern("##")
                    .unlockedBy("has_siltstone", has(ModBlocks.SILTSTONE.get())).save(out);
            ShapedRecipeBuilder.shaped(RecipeCategory.BUILDING_BLOCKS, ModBlocks.SILTSTONE_BRICKS.get(), 4)
                    .define('#', ModBlocks.POLISHED_SILTSTONE.get()).pattern("##").pattern("##")
                    .unlockedBy("has_polished_siltstone", has(ModBlocks.POLISHED_SILTSTONE.get())).save(out);
            cutting(out, RecipeCategory.BUILDING_BLOCKS, ModBlocks.POLISHED_SILTSTONE.get(), ModBlocks.SILTSTONE.get(), 1);
            cutting(out, RecipeCategory.BUILDING_BLOCKS, ModBlocks.SILTSTONE_BRICKS.get(), ModBlocks.SILTSTONE.get(), 1);
            cutting(out, RecipeCategory.BUILDING_BLOCKS, ModBlocks.SILTSTONE_BRICKS.get(), ModBlocks.POLISHED_SILTSTONE.get(), 1);
            family(out, ModBlocks.SILTSTONE.get(), ModBlocks.SILTSTONE_STAIRS.get(), ModBlocks.SILTSTONE_SLAB.get(), ModBlocks.SILTSTONE_WALL.get());
            family(out, ModBlocks.POLISHED_SILTSTONE.get(), ModBlocks.POLISHED_SILTSTONE_STAIRS.get(), ModBlocks.POLISHED_SILTSTONE_SLAB.get(), ModBlocks.POLISHED_SILTSTONE_WALL.get());
            family(out, ModBlocks.SILTSTONE_BRICKS.get(), ModBlocks.SILTSTONE_BRICK_STAIRS.get(), ModBlocks.SILTSTONE_BRICK_SLAB.get(), ModBlocks.SILTSTONE_BRICK_WALL.get());
        }

        private void moreRecipes(RecipeOutput out) {
            var silt = ModBlocks.SILT.get();
            ShapedRecipeBuilder.shaped(RecipeCategory.BUILDING_BLOCKS, ModBlocks.SILTSTONE.get())
                    .define('#', silt).pattern("##").pattern("##").unlockedBy("has_silt", has(silt)).save(out);
            SimpleCookingRecipeBuilder.smelting(Ingredient.of(silt), RecipeCategory.MISC, net.minecraft.world.item.Items.BRICK, 0.3f, 200)
                    .unlockedBy("has_silt", has(silt)).save(out, id("brick_from_silt"));
            ShapelessRecipeBuilder.shapeless(RecipeCategory.BUILDING_BLOCKS, net.minecraft.world.level.block.Blocks.PACKED_MUD)
                    .requires(ModBlocks.CRACKED_MUD.get()).requires(net.minecraft.world.item.Items.WHEAT)
                    .unlockedBy("has_cracked_mud", has(ModBlocks.CRACKED_MUD.get())).save(out, id("packed_mud_from_cracked_mud"));
            var cattail = ModBlocks.CATTAIL.get();
            ShapelessRecipeBuilder.shapeless(RecipeCategory.MISC, net.minecraft.world.item.Items.BROWN_DYE).requires(cattail)
                    .group("brown_dye").unlockedBy("has_cattail", has(cattail)).save(out, id("brown_dye_from_cattail"));
            for (var cooking : List.<String>of("smelting", "smoking", "campfire_cooking")) {
                var builder = switch (cooking) {
                    case "smelting" -> SimpleCookingRecipeBuilder.smelting(Ingredient.of(cattail), RecipeCategory.FOOD,
                            ModBlocks.ROASTED_CATTAIL_ROOT.get(), 0.35f, 200);
                    case "smoking" -> SimpleCookingRecipeBuilder.smoking(Ingredient.of(cattail), RecipeCategory.FOOD,
                            ModBlocks.ROASTED_CATTAIL_ROOT.get(), 0.35f, 100);
                    default -> SimpleCookingRecipeBuilder.campfireCooking(Ingredient.of(cattail), RecipeCategory.FOOD,
                            ModBlocks.ROASTED_CATTAIL_ROOT.get(), 0.35f, 600);
                };
                builder.unlockedBy("has_cattail", has(cattail)).save(out, id("roasted_cattail_root_from_" + cooking));
            }
            ShapedRecipeBuilder.shaped(RecipeCategory.DECORATIONS, ModBlocks.CATTAIL_TORCH.get(), 2)
                    .define('C', net.minecraft.tags.ItemTags.COALS).define('#', cattail).pattern("C").pattern("#")
                    .unlockedBy("has_cattail", has(cattail)).save(out);
            var moss = ModBlocks.SPANISH_MOSS.get();
            ShapelessRecipeBuilder.shapeless(RecipeCategory.MISC, net.minecraft.world.item.Items.STRING).requires(moss, 4)
                    .unlockedBy("has_spanish_moss", has(moss)).save(out, id("string_from_spanish_moss"));
            ShapelessRecipeBuilder.shapeless(RecipeCategory.MISC, net.minecraft.world.item.Items.LIGHT_GRAY_DYE).requires(moss)
                    .group("light_gray_dye").unlockedBy("has_spanish_moss", has(moss)).save(out, id("light_gray_dye_from_spanish_moss"));
            var limestone = ModBlocks.LIMESTONE.get();
            SimpleCookingRecipeBuilder.smelting(Ingredient.of(limestone), RecipeCategory.MISC, ModBlocks.SLAKED_LIME.get(), 0.1f, 200)
                    .unlockedBy("has_limestone", has(limestone)).save(out, id("slaked_lime_from_limestone"));
            ShapelessRecipeBuilder.shapeless(RecipeCategory.MISC, net.minecraft.world.item.Items.WHITE_DYE).requires(ModBlocks.SLAKED_LIME.get())
                    .group("white_dye").unlockedBy("has_slaked_lime", has(ModBlocks.SLAKED_LIME.get())).save(out, id("white_dye_from_slaked_lime"));
            SimpleCookingRecipeBuilder.smelting(Ingredient.of(ModBlocks.WET_LIMESTONE.get()), RecipeCategory.BUILDING_BLOCKS, limestone, 0.1f, 200)
                    .unlockedBy("has_wet_limestone", has(ModBlocks.WET_LIMESTONE.get())).save(out, id("limestone_from_wet_limestone"));
            ShapelessRecipeBuilder.shapeless(RecipeCategory.BUILDING_BLOCKS, ModBlocks.MOSSY_LIMESTONE.get()).requires(limestone)
                    .requires(net.minecraft.world.item.Items.VINE).group("mossy_limestone").unlockedBy("has_limestone", has(limestone))
                    .save(out, id("mossy_limestone_from_vine"));
            ShapelessRecipeBuilder.shapeless(RecipeCategory.BUILDING_BLOCKS, ModBlocks.MOSSY_LIMESTONE.get()).requires(limestone)
                    .requires(net.minecraft.world.item.Items.MOSS_BLOCK).group("mossy_limestone").unlockedBy("has_limestone", has(limestone))
                    .save(out, id("mossy_limestone_from_moss_block"));
            ShapedRecipeBuilder.shaped(RecipeCategory.BUILDING_BLOCKS, limestone).define('#', ModBlocks.LIMESTONE_SPIKE.get())
                    .pattern("##").pattern("##").unlockedBy("has_spike", has(ModBlocks.LIMESTONE_SPIKE.get())).save(out, id("limestone_from_spikes"));
            var marble = ModBlocks.MARBLE.get();
            ShapedRecipeBuilder.shaped(RecipeCategory.BUILDING_BLOCKS, ModBlocks.MARBLE_PILLAR.get(), 2).define('#', marble)
                    .pattern("#").pattern("#").unlockedBy("has_marble", has(marble)).save(out);
            ShapedRecipeBuilder.shaped(RecipeCategory.BUILDING_BLOCKS, ModBlocks.CHISELED_MARBLE.get()).define('#', ModBlocks.MARBLE_SLAB.get())
                    .pattern("#").pattern("#").unlockedBy("has_marble", has(marble)).save(out);
            ShapedRecipeBuilder.shaped(RecipeCategory.BUILDING_BLOCKS, ModBlocks.MARBLE_BRICKS.get(), 4).define('#', ModBlocks.POLISHED_MARBLE.get())
                    .pattern("##").pattern("##").unlockedBy("has_marble", has(marble)).save(out);
            cutting(out, RecipeCategory.BUILDING_BLOCKS, ModBlocks.MARBLE_PILLAR.get(), marble, 1);
            cutting(out, RecipeCategory.BUILDING_BLOCKS, ModBlocks.CHISELED_MARBLE.get(), marble, 1);
            cutting(out, RecipeCategory.BUILDING_BLOCKS, ModBlocks.MARBLE_BRICKS.get(), marble, 1);
            ShapelessRecipeBuilder.shapeless(RecipeCategory.DECORATIONS, ModBlocks.GLOWWORM_JAR.get()).requires(ModBlocks.GLOWWORMS.get())
                    .requires(net.minecraft.world.item.Items.GLASS_BOTTLE).unlockedBy("has_glowworms", has(ModBlocks.GLOWWORMS.get())).save(out);
            ShapelessRecipeBuilder.shapeless(RecipeCategory.DECORATIONS, net.minecraft.world.item.Items.GLOW_ITEM_FRAME)
                    .requires(net.minecraft.world.item.Items.ITEM_FRAME).requires(ModBlocks.GLOWING_THREADS.get())
                    .unlockedBy("has_glowing_threads", has(ModBlocks.GLOWING_THREADS.get())).save(out, id("glow_item_frame_from_glowing_threads"));
        }

        /** Stairs, slab and wall of {@code shapes} from {@code base} at the workbench, and from each of {@code cutFrom} at the stonecutter. */
        private void shapes(RecipeOutput out, Masonry.Shapes shapes, Block... cutFrom) {
            Block base = shapes.base().get();
            if (shapes.stairs() != null) stairBuilder(shapes.stairs().get(), Ingredient.of(base)).unlockedBy("has_base", has(base)).save(out);
            if (shapes.slab() != null) slab(out, RecipeCategory.BUILDING_BLOCKS, shapes.slab().get(), base);
            if (shapes.wall() != null) wall(out, RecipeCategory.DECORATIONS, shapes.wall().get(), base);
            for (Block from : cutFrom) {
                if (shapes.stairs() != null) cutting(out, RecipeCategory.BUILDING_BLOCKS, shapes.stairs().get(), from, 1);
                if (shapes.slab() != null) cutting(out, RecipeCategory.BUILDING_BLOCKS, shapes.slab().get(), from, 2);
                if (shapes.wall() != null) cutting(out, RecipeCategory.DECORATIONS, shapes.wall().get(), from, 1);
            }
        }

        private void square(RecipeOutput out, Block result, net.minecraft.world.level.ItemLike from) {
            ShapedRecipeBuilder.shaped(RecipeCategory.BUILDING_BLOCKS, result, 4).define('#', from).pattern("##").pattern("##")
                    .unlockedBy("has_base", has(from)).save(out);
        }

        private static net.minecraft.world.item.crafting.Ingredient waterBottle() {
            return net.neoforged.neoforge.common.crafting.DataComponentIngredient.of(false, net.minecraft.core.component.DataComponents.POTION_CONTENTS,
                    new net.minecraft.world.item.alchemy.PotionContents(net.minecraft.world.item.alchemy.Potions.WATER), net.minecraft.world.item.Items.POTION);
        }

        private void cooking(RecipeOutput out, String type, net.minecraft.world.level.ItemLike from, net.minecraft.world.level.ItemLike result,
                             float xp, String id) {
            var builder = type.equals("blasting")
                    ? SimpleCookingRecipeBuilder.blasting(Ingredient.of(from), RecipeCategory.MISC, result, xp, 100)
                    : SimpleCookingRecipeBuilder.smelting(Ingredient.of(from), RecipeCategory.MISC, result, xp, 200);
            builder.unlockedBy("has_base", has(from)).save(out, id(id));
        }

        private void masonryRecipes(RecipeOutput out) {
            for (var f : Masonry.FAMILIES.values()) {
                Block raw = f.raw.get();
                if (f.rawShapes.stairs() != null) shapes(out, f.rawShapes, raw);
                Block polished = null;
                if (f.polished != null) {
                    polished = f.polished.base().get();
                    square(out, polished, raw);
                    cutting(out, RecipeCategory.BUILDING_BLOCKS, polished, raw, 1);
                    shapes(out, f.polished, raw, polished);
                }
                if (f.bricks != null) {
                    Block bricks = f.bricks.base().get();
                    square(out, bricks, polished != null ? polished : raw);
                    cutting(out, RecipeCategory.BUILDING_BLOCKS, bricks, raw, 1);
                    if (polished != null) {
                        cutting(out, RecipeCategory.BUILDING_BLOCKS, bricks, polished, 1);
                        shapes(out, f.bricks, raw, polished, bricks);
                    } else {
                        shapes(out, f.bricks, raw, bricks);
                    }
                    if (f.crackedBricks != null) cooking(out, "smelting", bricks, f.crackedBricks.get(), 0.1f, name(f.crackedBricks.get()));
                }
                if (f.chiseled != null) {
                    ShapedRecipeBuilder.shaped(RecipeCategory.BUILDING_BLOCKS, f.chiseled.get()).define('#', f.bricks.slab().get())
                            .pattern("#").pattern("#").unlockedBy("has_base", has(raw)).save(out);
                    cutting(out, RecipeCategory.BUILDING_BLOCKS, f.chiseled.get(), raw, 1);
                }
            }
            var items = new Object() {
                net.minecraft.world.item.Item get(String id) {
                    return net.minecraft.core.registries.BuiltInRegistries.ITEM.get(ResourceLocation.withDefaultNamespace(id));
                }
            };
            // Shapes of the single stones.
            shapes(out, Masonry.QUARTZITE_TILE_SHAPES, Masonry.QUARTZITE_TILE_SHAPES.base().get(), ModBlocks.QUARTZITE.get());
            shapes(out, Masonry.SCHIST_TILE_SHAPES, Masonry.SCHIST_TILE_SHAPES.base().get(), ModBlocks.SCHIST.get());
            shapes(out, Masonry.AMPHIBOLITE_TILE_SHAPES, Masonry.AMPHIBOLITE_TILE_SHAPES.base().get(), ModBlocks.AMPHIBOLITE.get());
            shapes(out, Masonry.GNEISS_COBBLE_SHAPES, Masonry.GNEISS_COBBLE_SHAPES.base().get());
            shapes(out, Masonry.FLAMED_DARK_GRANITE_SHAPES, Masonry.FLAMED_DARK_GRANITE_SHAPES.base().get());
            shapes(out, Masonry.SMOOTH_BEDDED_SANDSTONE_SHAPES, Masonry.SMOOTH_BEDDED_SANDSTONE_SHAPES.base().get());
            shapes(out, Masonry.BAKED_SHALE_SHAPES, Masonry.BAKED_SHALE_SHAPES.base().get());
            shapes(out, Masonry.MOSSY_LIMESTONE_BRICK_SHAPES, Masonry.MOSSY_LIMESTONE_BRICK_SHAPES.base().get());
            shapes(out, Masonry.WET_LIMESTONE, Masonry.WET_LIMESTONE.base().get());
            shapes(out, Masonry.CRACKED_MUD_TILE_SHAPES, Masonry.CRACKED_MUD_TILE_SHAPES.base().get(), ModBlocks.CRACKED_MUD.get());
            // Rocks with a trait of their own.
            cooking(out, "blasting", ModBlocks.QUARTZITE.get(), net.minecraft.world.level.block.Blocks.GLASS, 0.1f, "glass_from_blasting_quartzite");
            cutting(out, RecipeCategory.BUILDING_BLOCKS, Masonry.QUARTZITE_TILES.get(), ModBlocks.QUARTZITE.get(), 1);
            cutting(out, RecipeCategory.BUILDING_BLOCKS, Masonry.SCHIST_TILES.get(), ModBlocks.SCHIST.get(), 1);
            cutting(out, RecipeCategory.BUILDING_BLOCKS, Masonry.AMPHIBOLITE_TILES.get(), ModBlocks.AMPHIBOLITE.get(), 1);
            ShapedRecipeBuilder.shaped(RecipeCategory.DECORATIONS, Masonry.MICA_WINDOW.get(), 4).define('#', ModBlocks.SCHIST.get())
                    .define('P', net.minecraft.world.level.block.Blocks.GLASS_PANE).pattern(" # ").pattern("#P#").pattern(" # ")
                    .unlockedBy("has_schist", has(ModBlocks.SCHIST.get())).save(out);
            ShapelessRecipeBuilder.shapeless(RecipeCategory.BUILDING_BLOCKS, Masonry.GNEISS_COBBLE.get(), 4).requires(ModBlocks.GNEISS.get(), 2)
                    .requires(net.minecraft.world.level.block.Blocks.GRAVEL, 2).unlockedBy("has_gneiss", has(ModBlocks.GNEISS.get())).save(out);
            cooking(out, "smelting", Masonry.DARK_GRANITE.polished.base().get(), Masonry.FLAMED_DARK_GRANITE.get(), 0.1f, "flamed_dark_granite");
            ShapedRecipeBuilder.shaped(RecipeCategory.DECORATIONS, net.minecraft.world.level.block.Blocks.GRINDSTONE)
                    .define('I', items.get("stick")).define('-', Masonry.GABBRO.polished.slab().get()).define('#', ItemTags.PLANKS)
                    .pattern("I-I").pattern("# #").unlockedBy("has_gabbro", has(ModBlocks.GABBRO.get())).save(out, id("grindstone_from_gabbro"));
            cooking(out, "smelting", ModBlocks.BEDDED_SANDSTONE.get(), Masonry.SMOOTH_BEDDED_SANDSTONE.get(), 0.1f, "smooth_bedded_sandstone");
            ShapelessRecipeBuilder.shapeless(RecipeCategory.BUILDING_BLOCKS, net.minecraft.world.level.block.Blocks.SAND, 4)
                    .requires(ModBlocks.BEDDED_SANDSTONE.get()).unlockedBy("has_sandstone", has(ModBlocks.BEDDED_SANDSTONE.get()))
                    .save(out, id("sand_from_bedded_sandstone"));
            cooking(out, "smelting", ModBlocks.MUDSTONE.get(), net.minecraft.world.level.block.Blocks.TERRACOTTA, 0.35f, "terracotta_from_mudstone");
            ShapelessRecipeBuilder.shapeless(RecipeCategory.MISC, items.get("clay_ball"), 4).requires(ModBlocks.MUDSTONE.get())
                    .requires(items.get("water_bucket")).unlockedBy("has_mudstone", has(ModBlocks.MUDSTONE.get())).save(out, id("clay_ball_from_mudstone"));
            ShapelessRecipeBuilder.shapeless(RecipeCategory.MISC, items.get("flint")).requires(ModBlocks.HORNFELS.get())
                    .unlockedBy("has_hornfels", has(ModBlocks.HORNFELS.get())).save(out, id("flint_from_hornfels"));
            ShapedRecipeBuilder.shaped(RecipeCategory.COMBAT, items.get("arrow"), 4).define('H', ModBlocks.HORNFELS.get())
                    .define('S', items.get("stick")).define('F', items.get("feather")).pattern("H").pattern("S").pattern("F")
                    .unlockedBy("has_hornfels", has(ModBlocks.HORNFELS.get())).save(out, id("arrow_from_hornfels"));
            ShapelessRecipeBuilder.shapeless(RecipeCategory.BUILDING_BLOCKS, Masonry.KIMBERLITE_CLAY.get(), 4).requires(ModBlocks.KIMBERLITE.get(), 4)
                    .requires(items.get("water_bucket")).unlockedBy("has_kimberlite", has(ModBlocks.KIMBERLITE.get())).save(out);
            // Roofs.
            ShapelessRecipeBuilder.shapeless(RecipeCategory.MISC, Masonry.SHALE_SHINGLES.get(), 2).requires(ModBlocks.SHALE.get())
                    .unlockedBy("has_shale", has(ModBlocks.SHALE.get())).save(out);
            square(out, Masonry.SHALE_ROOF_TILES.get(), Masonry.SHALE_SHINGLES.get());
            shapes(out, Masonry.SHALE_ROOF, Masonry.SHALE_ROOF_TILES.get());
            cooking(out, "smelting", ModBlocks.SHALE.get(), Masonry.BAKED_SHALE.get(), 0.1f, "baked_shale");
            square(out, Masonry.PHYLLITE_TILES.get(), ModBlocks.PHYLLITE.get());
            cutting(out, RecipeCategory.BUILDING_BLOCKS, Masonry.PHYLLITE_TILES.get(), ModBlocks.PHYLLITE.get(), 1);
            shapes(out, Masonry.PHYLLITE_ROOF, Masonry.PHYLLITE_TILES.get(), ModBlocks.PHYLLITE.get());
            // Marble.
            shapes(out, Masonry.MARBLE_BRICKS, ModBlocks.MARBLE.get(), ModBlocks.POLISHED_MARBLE.get(), ModBlocks.MARBLE_BRICKS.get());
            SimpleCookingRecipeBuilder.smelting(Ingredient.of(ModBlocks.MARBLE.get()), RecipeCategory.MISC, ModBlocks.SLAKED_LIME.get(), 0.1f, 200)
                    .unlockedBy("has_marble", has(ModBlocks.MARBLE.get())).save(out, id("slaked_lime_from_marble"));
            // Limestone.
            shapes(out, Masonry.MOSSY_LIMESTONE, ModBlocks.MOSSY_LIMESTONE.get());
            var limestoneBricks = Masonry.LIMESTONE.bricks.base().get();
            for (var moss : List.of(net.minecraft.world.level.block.Blocks.MOSS_BLOCK, net.minecraft.world.level.block.Blocks.VINE)) {
                ShapelessRecipeBuilder.shapeless(RecipeCategory.BUILDING_BLOCKS, Masonry.MOSSY_LIMESTONE_BRICKS.get()).requires(limestoneBricks)
                        .requires(moss).group("mossy_limestone_bricks").unlockedBy("has_bricks", has(limestoneBricks))
                        .save(out, id("mossy_limestone_bricks_from_" + name(moss)));
            }
            ShapedRecipeBuilder.shaped(RecipeCategory.BUILDING_BLOCKS, ModBlocks.WET_LIMESTONE.get(), 8).define('#', ModBlocks.LIMESTONE.get())
                    .define('B', items.get("water_bucket")).pattern("###").pattern("#B#").pattern("###")
                    .unlockedBy("has_limestone", has(ModBlocks.LIMESTONE.get())).save(out, id("wet_limestone_from_water"));
            out.accept(id("slaked_lime_from_blasting_limestone_spike"), new net.minecraft.world.item.crafting.BlastingRecipe("",
                    net.minecraft.world.item.crafting.CookingBookCategory.MISC, Ingredient.of(ModBlocks.LIMESTONE_SPIKE.get()),
                    new net.minecraft.world.item.ItemStack(ModBlocks.SLAKED_LIME.get(), 2), 0.1f, 100), null);
            // Plants of the willow swamps and dry rivers.
            ShapedRecipeBuilder.shaped(RecipeCategory.MISC, items.get("paper"), 3).define('#', ModBlocks.REED.get()).pattern("###")
                    .unlockedBy("has_reed", has(ModBlocks.REED.get())).save(out, id("paper_from_reed"));
            ShapedRecipeBuilder.shaped(RecipeCategory.MISC, items.get("paper")).define('#', ModBlocks.DRY_REEDS.get()).pattern("###")
                    .unlockedBy("has_dry_reeds", has(ModBlocks.DRY_REEDS.get())).save(out, id("paper_from_dry_reeds"));
            for (Object[] thatch : new Object[][]{{Masonry.REED_THATCH_SHAPES, ModBlocks.REED.get()}, {Masonry.DRY_REED_THATCH_SHAPES, ModBlocks.DRY_REEDS.get()}}) {
                var shapes = (Masonry.Shapes) thatch[0];
                Block plant = (Block) thatch[1];
                ShapedRecipeBuilder.shaped(RecipeCategory.BUILDING_BLOCKS, shapes.base().get()).define('#', plant).pattern("###").pattern("###")
                        .pattern("###").unlockedBy("has_plant", has(plant)).save(out);
                shapes(out, shapes);
            }
            ShapelessRecipeBuilder.shapeless(RecipeCategory.MISC, items.get("green_dye")).requires(ModBlocks.WATER_GRASS.get())
                    .group("green_dye").unlockedBy("has_water_grass", has(ModBlocks.WATER_GRASS.get())).save(out, id("green_dye_from_water_grass"));
            ShapedRecipeBuilder.shaped(RecipeCategory.BUILDING_BLOCKS, Masonry.SPANISH_MOSS_BLOCK.get()).define('#', ModBlocks.SPANISH_MOSS.get())
                    .pattern("##").pattern("##").unlockedBy("has_moss", has(ModBlocks.SPANISH_MOSS.get())).save(out);
            ShapedRecipeBuilder.shaped(RecipeCategory.MISC, items.get("torch"), 2).define('C', ItemTags.COALS).define('M', ModBlocks.SPANISH_MOSS.get())
                    .define('S', items.get("stick")).pattern("C").pattern("M").pattern("S")
                    .unlockedBy("has_spanish_moss", has(ModBlocks.SPANISH_MOSS.get())).save(out, id("torch_from_spanish_moss"));
            for (Block wet : List.of(ModBlocks.SILT.get(), ModBlocks.CRACKED_MUD.get())) {
                ShapelessRecipeBuilder.shapeless(RecipeCategory.BUILDING_BLOCKS, net.minecraft.world.level.block.Blocks.MUD).requires(wet)
                        .requires(waterBottle()).unlockedBy("has_base", has(wet)).save(out, id("mud_from_" + name(wet)));
            }
            ShapedRecipeBuilder.shaped(RecipeCategory.BUILDING_BLOCKS, net.minecraft.world.level.block.Blocks.WHITE_WOOL).define('#', ModBlocks.DRY_CATTAIL.get())
                    .pattern("##").pattern("##").unlockedBy("has_dry_cattail", has(ModBlocks.DRY_CATTAIL.get())).save(out, id("white_wool_from_dry_cattail"));
            ShapedRecipeBuilder.shaped(RecipeCategory.MISC, items.get("torch")).define('C', ModBlocks.DRY_CATTAIL.get()).define('S', items.get("stick"))
                    .pattern("C").pattern("S").unlockedBy("has_dry_cattail", has(ModBlocks.DRY_CATTAIL.get())).save(out, id("torch_from_dry_cattail"));
            cutting(out, RecipeCategory.BUILDING_BLOCKS, Masonry.CRACKED_MUD_TILES.get(), ModBlocks.CRACKED_MUD.get(), 1);
            ShapedRecipeBuilder.shaped(RecipeCategory.DECORATIONS, Masonry.WICKER_BASKET.get()).define('#', Masonry.WILLOW_BARK.get())
                    .pattern("##").pattern("##").unlockedBy("has_bark", has(Masonry.WILLOW_BARK.get())).save(out);
            // Drying in the wicker basket: fresh plants of the swamps turn into the dry ones of the dry rivers.
            for (Block[] dry : new Block[][]{{ModBlocks.REED.get(), ModBlocks.DRY_REEDS.get()}, {ModBlocks.CATTAIL.get(), ModBlocks.DRY_CATTAIL.get()},
                    {ModBlocks.WATER_GRASS.get(), ModBlocks.DRY_REEDS.get()}}) {
                out.accept(id(name(dry[1]) + "_from_drying_" + name(dry[0])), new me.nyxia.altum.block.DryingRecipe(Ingredient.of(dry[0]),
                        new net.minecraft.world.item.ItemStack(dry[1]), me.nyxia.altum.block.DryingRecipe.DEFAULT_TIME), null);
            }
            ShapelessRecipeBuilder.shapeless(RecipeCategory.FOOD, Masonry.WILLOW_BARK_TEA.get()).requires(Masonry.WILLOW_BARK.get())
                    .requires(items.get("bowl")).requires(waterBottle()).unlockedBy("has_bark", has(Masonry.WILLOW_BARK.get())).save(out);
            // Glowing caves.
            ShapelessRecipeBuilder.shapeless(RecipeCategory.MISC, items.get("glow_ink_sac")).requires(ModBlocks.GLOWING_THREADS.get())
                    .requires(items.get("ink_sac")).unlockedBy("has_threads", has(ModBlocks.GLOWING_THREADS.get())).save(out, id("glow_ink_sac_from_glowing_threads"));
            ShapelessRecipeBuilder.shapeless(RecipeCategory.DECORATIONS, Masonry.GLOWING_ROPE.get(), 4).requires(ModBlocks.GLOWING_THREADS.get(), 4)
                    .requires(items.get("string")).unlockedBy("has_threads", has(ModBlocks.GLOWING_THREADS.get())).save(out);
            ShapedRecipeBuilder.shaped(RecipeCategory.DECORATIONS, Masonry.GLOWWORM_LANTERN.get()).define('N', items.get("iron_nugget"))
                    .define('G', ModBlocks.GLOWWORMS.get()).pattern("NNN").pattern("NGN").pattern("NNN")
                    .unlockedBy("has_glowworms", has(ModBlocks.GLOWWORMS.get())).save(out);
            var lime = ModBlocks.SLAKED_LIME.get();
            ShapelessRecipeBuilder.shapeless(RecipeCategory.BUILDING_BLOCKS, net.minecraft.world.level.block.Blocks.WHITE_CONCRETE_POWDER, 8).requires(lime)
                    .requires(net.minecraft.world.level.block.Blocks.SAND, 4).requires(net.minecraft.world.level.block.Blocks.GRAVEL, 4)
                    .group("white_concrete_powder").unlockedBy("has_lime", has(lime)).save(out, id("white_concrete_powder_from_slaked_lime"));
            var plaster = Masonry.LIME_PLASTER.get(net.minecraft.world.item.DyeColor.WHITE).get();
            ShapelessRecipeBuilder.shapeless(RecipeCategory.BUILDING_BLOCKS, plaster, 4).requires(lime).requires(items.get("water_bucket"))
                    .requires(items.get("clay_ball"), 4).unlockedBy("has_lime", has(lime)).save(out);
            for (var entry : Masonry.LIME_PLASTER.entrySet()) {
                if (entry.getKey() == net.minecraft.world.item.DyeColor.WHITE) continue;
                ShapedRecipeBuilder.shaped(RecipeCategory.BUILDING_BLOCKS, entry.getValue().get(), 8).define('#', plaster)
                        .define('D', net.minecraft.world.item.DyeItem.byColor(entry.getKey())).pattern("###").pattern("#D#").pattern("###")
                        .group("dyed_lime_plaster").unlockedBy("has_plaster", has(plaster)).save(out);
            }
        }

        private static ResourceLocation id(String path) {
            return ResourceLocation.fromNamespaceAndPath(Altum.MODID, path);
        }

        private void family(RecipeOutput out, Block base, Block stairs, Block slab, Block wall) {
            stairBuilder(stairs, Ingredient.of(base)).unlockedBy("has_base", has(base)).save(out);
            slab(out, RecipeCategory.BUILDING_BLOCKS, slab, base);
            wall(out, RecipeCategory.DECORATIONS, wall, base);
            cutting(out, RecipeCategory.BUILDING_BLOCKS, stairs, base, 1);
            cutting(out, RecipeCategory.BUILDING_BLOCKS, slab, base, 2);
            cutting(out, RecipeCategory.DECORATIONS, wall, base, 1);
        }

        private void cutting(RecipeOutput out, RecipeCategory category, Block result, Block base, int count) {
            net.minecraft.data.recipes.SingleItemRecipeBuilder.stonecutting(Ingredient.of(base), category, result, count)
                    .unlockedBy("has_base", has(base))
                    .save(out, ResourceLocation.fromNamespaceAndPath(Altum.MODID, name(result) + "_from_" + name(base) + "_stonecutting"));
        }
    }
}
