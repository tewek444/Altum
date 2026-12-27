package me.nyxia.altum.block;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import me.nyxia.altum.Altum;
import me.nyxia.altum.registry.ModRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SaplingBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.grower.TreeGrower;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Blocks of the willow swamps, rock layers, glowing caves and dry rivers. */
public final class ModBlocks {
    private ModBlocks() {}

    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(Altum.MODID);
    static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(Altum.MODID);
    private static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, Altum.MODID);

    /** Every block with an item, in creative-tab order. */
    public static final List<DeferredBlock<? extends Block>> ALL = new ArrayList<>();

    public static final ResourceKey<ConfiguredFeature<?, ?>> WILLOW_TREE =
            ResourceKey.create(Registries.CONFIGURED_FEATURE, ModRegistries.id("willow"));
    public static final ResourceKey<ConfiguredFeature<?, ?>> HUGE_WILLOW_TREE =
            ResourceKey.create(Registries.CONFIGURED_FEATURE, ModRegistries.id("huge_willow"));
    private static final TreeGrower WILLOW_GROWER = new TreeGrower("altum_willow", 0.1f,
            Optional.empty(), Optional.empty(), Optional.of(WILLOW_TREE), Optional.of(HUGE_WILLOW_TREE), Optional.empty(), Optional.empty());

    // ---- willow swamp
    public static final DeferredBlock<RotatedPillarBlock> WILLOW_LOG = block("willow_log",
            p -> new RotatedPillarBlock(p), BlockBehaviour.Properties.ofFullCopy(Blocks.OAK_LOG).mapColor(MapColor.TERRACOTTA_GREEN));
    public static final DeferredBlock<Block> WILLOW_PLANKS = block("willow_planks",
            Block::new, BlockBehaviour.Properties.ofFullCopy(Blocks.OAK_PLANKS).mapColor(MapColor.TERRACOTTA_LIGHT_GREEN));
    public static final DeferredBlock<LeavesBlock> WILLOW_LEAVES = block("willow_leaves",
            LeavesBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.OAK_LEAVES));
    public static final net.minecraft.world.level.block.state.properties.BlockSetType WILLOW_SET =
            net.minecraft.world.level.block.state.properties.BlockSetType.register(
                    new net.minecraft.world.level.block.state.properties.BlockSetType("altum:willow"));
    public static final net.minecraft.world.level.block.state.properties.WoodType WILLOW_TYPE =
            net.minecraft.world.level.block.state.properties.WoodType.register(
                    new net.minecraft.world.level.block.state.properties.WoodType("altum:willow", WILLOW_SET));
    public static final DeferredBlock<RotatedPillarBlock> WILLOW_WOOD = block("willow_wood",
            RotatedPillarBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.OAK_WOOD).mapColor(MapColor.TERRACOTTA_GREEN));
    public static final DeferredBlock<RotatedPillarBlock> STRIPPED_WILLOW_LOG = block("stripped_willow_log",
            RotatedPillarBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.STRIPPED_OAK_LOG).mapColor(MapColor.TERRACOTTA_LIGHT_GREEN));
    public static final DeferredBlock<RotatedPillarBlock> STRIPPED_WILLOW_WOOD = block("stripped_willow_wood",
            RotatedPillarBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.STRIPPED_OAK_WOOD).mapColor(MapColor.TERRACOTTA_LIGHT_GREEN));
    public static final DeferredBlock<StairBlock> WILLOW_STAIRS = block("willow_stairs",
            p -> new StairBlock(WILLOW_PLANKS.get().defaultBlockState(), p), BlockBehaviour.Properties.ofFullCopy(Blocks.OAK_STAIRS));
    public static final DeferredBlock<SlabBlock> WILLOW_SLAB = block("willow_slab",
            SlabBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.OAK_SLAB));
    public static final DeferredBlock<net.minecraft.world.level.block.FenceBlock> WILLOW_FENCE = block("willow_fence",
            net.minecraft.world.level.block.FenceBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.OAK_FENCE));
    public static final DeferredBlock<net.minecraft.world.level.block.FenceGateBlock> WILLOW_FENCE_GATE = block("willow_fence_gate",
            p -> new net.minecraft.world.level.block.FenceGateBlock(WILLOW_TYPE, p), BlockBehaviour.Properties.ofFullCopy(Blocks.OAK_FENCE_GATE));
    public static final DeferredBlock<net.minecraft.world.level.block.DoorBlock> WILLOW_DOOR = block("willow_door",
            p -> new net.minecraft.world.level.block.DoorBlock(WILLOW_SET, p), BlockBehaviour.Properties.ofFullCopy(Blocks.OAK_DOOR));
    public static final DeferredBlock<net.minecraft.world.level.block.TrapDoorBlock> WILLOW_TRAPDOOR = block("willow_trapdoor",
            p -> new net.minecraft.world.level.block.TrapDoorBlock(WILLOW_SET, p), BlockBehaviour.Properties.ofFullCopy(Blocks.OAK_TRAPDOOR));
    public static final DeferredBlock<net.minecraft.world.level.block.PressurePlateBlock> WILLOW_PRESSURE_PLATE = block("willow_pressure_plate",
            p -> new net.minecraft.world.level.block.PressurePlateBlock(WILLOW_SET, p), BlockBehaviour.Properties.ofFullCopy(Blocks.OAK_PRESSURE_PLATE));
    public static final DeferredBlock<net.minecraft.world.level.block.ButtonBlock> WILLOW_BUTTON = block("willow_button",
            p -> new net.minecraft.world.level.block.ButtonBlock(WILLOW_SET, 30, p), BlockBehaviour.Properties.ofFullCopy(Blocks.OAK_BUTTON));
    public static final DeferredBlock<net.minecraft.world.level.block.StandingSignBlock> WILLOW_SIGN = blockOnly("willow_sign",
            p -> new net.minecraft.world.level.block.StandingSignBlock(WILLOW_TYPE, p), BlockBehaviour.Properties.ofFullCopy(Blocks.OAK_SIGN));
    public static final DeferredBlock<net.minecraft.world.level.block.WallSignBlock> WILLOW_WALL_SIGN = blockOnly("willow_wall_sign",
            p -> new net.minecraft.world.level.block.WallSignBlock(WILLOW_TYPE, p),
            BlockBehaviour.Properties.ofFullCopy(Blocks.OAK_WALL_SIGN).lootFrom(WILLOW_SIGN));
    public static final DeferredBlock<net.minecraft.world.level.block.CeilingHangingSignBlock> WILLOW_HANGING_SIGN = blockOnly("willow_hanging_sign",
            p -> new net.minecraft.world.level.block.CeilingHangingSignBlock(WILLOW_TYPE, p), BlockBehaviour.Properties.ofFullCopy(Blocks.OAK_HANGING_SIGN));
    public static final DeferredBlock<net.minecraft.world.level.block.WallHangingSignBlock> WILLOW_WALL_HANGING_SIGN = blockOnly("willow_wall_hanging_sign",
            p -> new net.minecraft.world.level.block.WallHangingSignBlock(WILLOW_TYPE, p),
            BlockBehaviour.Properties.ofFullCopy(Blocks.OAK_WALL_HANGING_SIGN).lootFrom(WILLOW_HANGING_SIGN));
    public static final net.neoforged.neoforge.registries.DeferredItem<net.minecraft.world.item.SignItem> WILLOW_SIGN_ITEM = ITEMS.register("willow_sign",
            () -> new net.minecraft.world.item.SignItem(new Item.Properties().stacksTo(16), WILLOW_SIGN.get(), WILLOW_WALL_SIGN.get()));
    public static final net.neoforged.neoforge.registries.DeferredItem<net.minecraft.world.item.HangingSignItem> WILLOW_HANGING_SIGN_ITEM = ITEMS.register("willow_hanging_sign",
            () -> new net.minecraft.world.item.HangingSignItem(WILLOW_HANGING_SIGN.get(), WILLOW_WALL_HANGING_SIGN.get(), new Item.Properties().stacksTo(16)));
    public static final net.neoforged.neoforge.registries.DeferredItem<net.minecraft.world.item.BoatItem> WILLOW_BOAT = ITEMS.register("willow_boat",
            () -> new net.minecraft.world.item.BoatItem(false, ModBoats.WILLOW.getValue(), new Item.Properties().stacksTo(1)));
    public static final net.neoforged.neoforge.registries.DeferredItem<net.minecraft.world.item.BoatItem> WILLOW_CHEST_BOAT = ITEMS.register("willow_chest_boat",
            () -> new net.minecraft.world.item.BoatItem(true, ModBoats.WILLOW.getValue(), new Item.Properties().stacksTo(1)));
    public static final DeferredBlock<SaplingBlock> WILLOW_SAPLING = block("willow_sapling",
            p -> new SaplingBlock(WILLOW_GROWER, p), BlockBehaviour.Properties.ofFullCopy(Blocks.OAK_SAPLING));
    public static final DeferredBlock<CypressKneeBlock> CYPRESS_KNEE = block("cypress_knee",
            CypressKneeBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.OAK_WOOD).noOcclusion());
    public static final DeferredBlock<HangingStrandBlock> SPANISH_MOSS = block("spanish_moss",
            HangingStrandBlock::new, BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_LIGHT_GRAY).replaceable().noCollission()
                    .instabreak().sound(SoundType.MOSS_CARPET).pushReaction(PushReaction.DESTROY).ignitedByLava());
    public static final DeferredBlock<CattailBlock> CATTAIL = block("cattail",
            CattailBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.TALL_GRASS).mapColor(MapColor.COLOR_BROWN));
    public static final DeferredBlock<CattailBlock> REED = block("reed",
            CattailBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.TALL_GRASS).mapColor(MapColor.COLOR_GREEN));
    public static final DeferredBlock<WaterGrassBlock> WATER_GRASS = block("water_grass",
            WaterGrassBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.SEAGRASS).mapColor(MapColor.WATER));
    public static final DeferredBlock<Block> SILT = block("silt",
            Block::new, BlockBehaviour.Properties.of().mapColor(MapColor.TERRACOTTA_BROWN).strength(0.5f).sound(SoundType.MUD));

    // ---- metamorphic marble
    public static final DeferredBlock<Block> MARBLE = stone("marble", MapColor.QUARTZ);
    public static final DeferredBlock<Block> POLISHED_MARBLE = stone("polished_marble", MapColor.QUARTZ);
    public static final DeferredBlock<StairBlock> MARBLE_STAIRS = stairs("marble_stairs", MARBLE);
    public static final DeferredBlock<SlabBlock> MARBLE_SLAB = slab("marble_slab", MARBLE);
    public static final DeferredBlock<WallBlock> MARBLE_WALL = wall("marble_wall", MARBLE);
    public static final DeferredBlock<StairBlock> POLISHED_MARBLE_STAIRS = stairs("polished_marble_stairs", POLISHED_MARBLE);
    public static final DeferredBlock<SlabBlock> POLISHED_MARBLE_SLAB = slab("polished_marble_slab", POLISHED_MARBLE);
    public static final DeferredBlock<WallBlock> POLISHED_MARBLE_WALL = wall("polished_marble_wall", POLISHED_MARBLE);

    // ---- glowing caves
    public static final DeferredBlock<Block> LIMESTONE = stone("limestone", MapColor.SAND);
    public static final DeferredBlock<Block> WET_LIMESTONE = stone("wet_limestone", MapColor.TERRACOTTA_WHITE);
    public static final DeferredBlock<Block> MOSSY_LIMESTONE = stone("mossy_limestone", MapColor.TERRACOTTA_GREEN);
    public static final DeferredBlock<LimestoneSpikeBlock> LIMESTONE_SPIKE = block("limestone_spike",
            LimestoneSpikeBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.POINTED_DRIPSTONE).mapColor(MapColor.SAND)
                    .dynamicShape().offsetType(BlockBehaviour.OffsetType.XZ));
    public static final DeferredBlock<GlowwormBlock> GLOWWORMS = block("glowworms",
            GlowwormBlock::new, BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_LIGHT_BLUE).noCollission().instabreak()
                    .sound(SoundType.GLOW_LICHEN).lightLevel(s -> 5).pushReaction(PushReaction.DESTROY).replaceable());
    public static final DeferredBlock<HangingStrandBlock> GLOWING_THREADS = block("glowing_threads",
            HangingStrandBlock::new, BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_CYAN).noCollission().instabreak()
                    .sound(SoundType.CAVE_VINES).lightLevel(s -> 3).pushReaction(PushReaction.DESTROY).replaceable(),
            GlowingThreadsItem::new);
    public static final DeferredBlock<GlowwormJarBlock> GLOWWORM_JAR = block("glowworm_jar",
            GlowwormJarBlock::new, BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_LIGHT_BLUE).strength(0.3f)
                    .sound(SoundType.GLASS).lightLevel(s -> 5).noOcclusion().pushReaction(PushReaction.DESTROY));

    // ---- marble: building variants
    public static final DeferredBlock<RotatedPillarBlock> MARBLE_PILLAR = block("marble_pillar",
            RotatedPillarBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.CALCITE).mapColor(MapColor.QUARTZ).strength(1.5f, 6f));
    public static final DeferredBlock<Block> CHISELED_MARBLE = stone("chiseled_marble", MapColor.QUARTZ);
    public static final DeferredBlock<Block> MARBLE_BRICKS = stone("marble_bricks", MapColor.QUARTZ);

    // ---- swamp plants: products
    public static final DeferredBlock<CattailTorchBlock> CATTAIL_TORCH = block("cattail_torch",
            CattailTorchBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.TORCH).lightLevel(s -> 14));
    public static final net.neoforged.neoforge.registries.DeferredItem<Item> ROASTED_CATTAIL_ROOT = ITEMS.register("roasted_cattail_root",
            () -> new Item(new Item.Properties().food(new net.minecraft.world.food.FoodProperties.Builder().nutrition(5)
                    .saturationModifier(0.6f).build())));
    public static final net.neoforged.neoforge.registries.DeferredItem<SlakedLimeItem> SLAKED_LIME = ITEMS.register("slaked_lime",
            () -> new SlakedLimeItem(new Item.Properties()));

    // ---- dry rivers
    public static final DeferredBlock<CrackedMudBlock> CRACKED_MUD = block("cracked_mud",
            CrackedMudBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.PACKED_MUD).mapColor(MapColor.TERRACOTTA_BROWN).randomTicks());
    public static final DeferredBlock<Block> SILTSTONE = stone("siltstone", MapColor.TERRACOTTA_LIGHT_GRAY);
    public static final DeferredBlock<Block> POLISHED_SILTSTONE = stone("polished_siltstone", MapColor.TERRACOTTA_LIGHT_GRAY);
    public static final DeferredBlock<Block> SILTSTONE_BRICKS = stone("siltstone_bricks", MapColor.TERRACOTTA_LIGHT_GRAY);
    public static final DeferredBlock<StairBlock> SILTSTONE_STAIRS = stairs("siltstone_stairs", SILTSTONE);
    public static final DeferredBlock<SlabBlock> SILTSTONE_SLAB = slab("siltstone_slab", SILTSTONE);
    public static final DeferredBlock<WallBlock> SILTSTONE_WALL = wall("siltstone_wall", SILTSTONE);
    public static final DeferredBlock<StairBlock> POLISHED_SILTSTONE_STAIRS = stairs("polished_siltstone_stairs", POLISHED_SILTSTONE);
    public static final DeferredBlock<SlabBlock> POLISHED_SILTSTONE_SLAB = slab("polished_siltstone_slab", POLISHED_SILTSTONE);
    public static final DeferredBlock<WallBlock> POLISHED_SILTSTONE_WALL = wall("polished_siltstone_wall", POLISHED_SILTSTONE);
    public static final DeferredBlock<StairBlock> SILTSTONE_BRICK_STAIRS = stairs("siltstone_brick_stairs", SILTSTONE_BRICKS);
    public static final DeferredBlock<SlabBlock> SILTSTONE_BRICK_SLAB = slab("siltstone_brick_slab", SILTSTONE_BRICKS);
    public static final DeferredBlock<WallBlock> SILTSTONE_BRICK_WALL = wall("siltstone_brick_wall", SILTSTONE_BRICKS);
    public static final DeferredBlock<DryReedsBlock> DRY_REEDS = block("dry_reeds",
            DryReedsBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.TALL_GRASS).mapColor(MapColor.SAND));
    public static final DeferredBlock<DryReedsBlock> DRY_CATTAIL = block("dry_cattail",
            DryReedsBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.TALL_GRASS).mapColor(MapColor.TERRACOTTA_YELLOW));

    // ---- rocks of the underground layers (Geology): sedimentary, metamorphic, crystalline basement, mantle
    public static final DeferredBlock<Block> BEDDED_SANDSTONE = rock("bedded_sandstone", MapColor.TERRACOTTA_YELLOW, 1.5f, SoundType.STONE);
    public static final DeferredBlock<Block> MUDSTONE = rock("mudstone", MapColor.TERRACOTTA_BROWN, 1.5f, SoundType.STONE);
    public static final DeferredBlock<Block> SHALE = rock("shale", MapColor.COLOR_GRAY, 1.5f, SoundType.TUFF);
    public static final DeferredBlock<Block> SCHIST = rock("schist", MapColor.COLOR_LIGHT_GRAY, 2.8f, SoundType.DEEPSLATE);
    public static final DeferredBlock<Block> QUARTZITE = rock("quartzite", MapColor.QUARTZ, 3.0f, SoundType.STONE);
    public static final DeferredBlock<Block> PHYLLITE = rock("phyllite", MapColor.TERRACOTTA_GREEN, 2.5f, SoundType.DEEPSLATE);
    public static final DeferredBlock<Block> GNEISS = rock("gneiss", MapColor.COLOR_GRAY, 3.0f, SoundType.DEEPSLATE);
    public static final DeferredBlock<Block> DARK_GRANITE = rock("dark_granite", MapColor.TERRACOTTA_GRAY, 4.5f, SoundType.STONE);
    public static final DeferredBlock<Block> GABBRO = rock("gabbro", MapColor.COLOR_BLACK, 4.5f, SoundType.DEEPSLATE);
    public static final DeferredBlock<Block> AMPHIBOLITE = rock("amphibolite", MapColor.TERRACOTTA_GREEN, 4.0f, SoundType.DEEPSLATE);
    public static final DeferredBlock<Block> MIGMATITE = rock("migmatite", MapColor.COLOR_LIGHT_GRAY, 5.0f, SoundType.DEEPSLATE);
    public static final DeferredBlock<Block> PERIDOTITE = rock("peridotite", MapColor.COLOR_GREEN, 6.5f, SoundType.DEEPSLATE);
    public static final DeferredBlock<Block> ECLOGITE = rock("eclogite", MapColor.TERRACOTTA_RED, 8.0f, SoundType.DEEPSLATE);
    public static final DeferredBlock<Block> KIMBERLITE = rock("kimberlite", MapColor.TERRACOTTA_CYAN, 6.0f, SoundType.DEEPSLATE);
    public static final DeferredBlock<Block> HORNFELS = rock("hornfels", MapColor.TERRACOTTA_BLACK, 5.0f, SoundType.DEEPSLATE);

    /** Every vanilla overworld ore in every rock above ({@link RockOres}): rock name, then kind. */
    public static final java.util.Map<String, java.util.EnumMap<RockOres.Kind, DeferredBlock<Block>>> ROCK_ORES = rockOres();

    /**
     * Fills a deferred depth until it is generated ({@code DeferredDepth}): unbreakable, so nobody digs into the depth
     * before it is there. No drops, not pushed by pistons, no spawns on it.
     */
    public static final DeferredBlock<Block> UNEXPLORED_ROCK = block("unexplored_rock", Block::new, BlockBehaviour.Properties.of()
            .mapColor(MapColor.DEEPSLATE).strength(-1f, 3600000f).noLootTable().isValidSpawn(Blocks::never)
            .pushReaction(PushReaction.BLOCK).sound(SoundType.DEEPSLATE)
            .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASEDRUM));

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> TAB = TABS.register("blocks", () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.altum"))
            .icon(() -> new ItemStack(WILLOW_SAPLING.get()))
            .displayItems((parameters, output) -> CreativeSections.items().forEach(output::accept))
            .build());

    static <B extends Block> DeferredBlock<B> block(String name, Function<BlockBehaviour.Properties, B> factory,
                                                   BlockBehaviour.Properties properties) {
        DeferredBlock<B> block = BLOCKS.register(name, () -> factory.apply(properties));
        ITEMS.register(name, () -> new BlockItem(block.get(), new Item.Properties()));
        ALL.add(block);
        return block;
    }

    private static <B extends Block> DeferredBlock<B> block(String name, Function<BlockBehaviour.Properties, B> factory,
                                                           BlockBehaviour.Properties properties,
                                                           java.util.function.BiFunction<Block, Item.Properties, Item> item) {
        DeferredBlock<B> block = BLOCKS.register(name, () -> factory.apply(properties));
        ITEMS.register(name, () -> item.apply(block.get(), new Item.Properties()));
        ALL.add(block);
        return block;
    }

    /** A block without its own block item (signs: their items place the standing and the wall variant). */
    private static <B extends Block> DeferredBlock<B> blockOnly(String name, Function<BlockBehaviour.Properties, B> factory,
                                                               BlockBehaviour.Properties properties) {
        return BLOCKS.register(name, () -> factory.apply(properties));
    }

    private static DeferredBlock<Block> stone(String name, MapColor color) {
        return block(name, Block::new, BlockBehaviour.Properties.ofFullCopy(Blocks.CALCITE).mapColor(color).strength(1.5f, 6f));
    }

    /** A natural rock of the underground layers: mined with a pickaxe, harder the deeper it lies. */
    private static DeferredBlock<Block> rock(String name, MapColor color, float hardness, SoundType sound) {
        var block = block(name, Block::new, BlockBehaviour.Properties.of().mapColor(color).requiresCorrectToolForDrops()
                .strength(hardness, 6f).sound(sound).instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASEDRUM));
        RockOres.ROCKS.add(new RockOres.Rock(name, block, color, hardness, sound));
        return block;
    }

    /** Ores in the rocks: as hard as the rock plus what an ore adds in vanilla (1.5), dropping what the vanilla ore drops. */
    private static java.util.Map<String, java.util.EnumMap<RockOres.Kind, DeferredBlock<Block>>> rockOres() {
        var map = new java.util.LinkedHashMap<String, java.util.EnumMap<RockOres.Kind, DeferredBlock<Block>>>();
        for (var rock : RockOres.ROCKS) {
            var ores = new java.util.EnumMap<RockOres.Kind, DeferredBlock<Block>>(RockOres.Kind.class);
            for (var kind : RockOres.Kind.values()) {
                var properties = BlockBehaviour.Properties.of().mapColor(rock.color()).requiresCorrectToolForDrops()
                        .strength(rock.hardness() + 1.5f, 6f).sound(rock.sound())
                        .instrument(net.minecraft.world.level.block.state.properties.NoteBlockInstrument.BASEDRUM);
                if (kind == RockOres.Kind.REDSTONE) {
                    properties.randomTicks().lightLevel(state -> state.getValue(net.minecraft.world.level.block.RedStoneOreBlock.LIT) ? 9 : 0);
                }
                ores.put(kind, block(rock.name() + "_" + kind.id() + "_ore", kind::create, properties));
            }
            map.put(rock.name(), ores);
        }
        return map;
    }

    private static DeferredBlock<StairBlock> stairs(String name, DeferredBlock<Block> base) {
        return block(name, p -> new StairBlock(base.get().defaultBlockState(), p), BlockBehaviour.Properties.ofFullCopy(Blocks.CALCITE).strength(1.5f, 6f));
    }

    private static DeferredBlock<SlabBlock> slab(String name, DeferredBlock<Block> base) {
        return block(name, SlabBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.CALCITE).strength(1.5f, 6f));
    }

    private static DeferredBlock<WallBlock> wall(String name, DeferredBlock<Block> base) {
        return block(name, WallBlock::new, BlockBehaviour.Properties.ofFullCopy(Blocks.CALCITE).strength(1.5f, 6f).forceSolidOn());
    }

    public static void register(IEventBus modBus) {
        Masonry.register(modBus);
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        TABS.register(modBus);
    }
}
