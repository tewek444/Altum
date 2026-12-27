package me.nyxia.altum.block;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import me.nyxia.altum.Altum;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Building stone cut from the rocks, and the finishing blocks and items made from the rocks and plants: polished
 * stone, bricks and their shapes, roof tiles, thatch, plaster, the willow bark and its basket and tea.
 */
public final class Masonry {
    private Masonry() {}

    /** A stone and its shapes (any shape may be missing). */
    public record Shapes(DeferredBlock<? extends Block> base, @Nullable DeferredBlock<StairBlock> stairs,
                         @Nullable DeferredBlock<SlabBlock> slab, @Nullable DeferredBlock<WallBlock> wall) {
        public List<DeferredBlock<?>> shapes() {
            var list = new ArrayList<DeferredBlock<?>>();
            if (stairs != null) list.add(stairs);
            if (slab != null) list.add(slab);
            if (wall != null) list.add(wall);
            return list;
        }
    }

    /** How much is cut from a rock. */
    public enum Tier {
        /** Raw, polished and bricks, each with stairs, slab and wall; cracked bricks and a chiseled block. */
        FULL,
        /** Polished; raw and polished with stairs, slab and wall. */
        MEDIUM,
        /** Raw shapes and bricks with their shapes (hornfels splits rather than polishes). */
        BRICKS,
        /** Only the raw shapes (shale and phyllite go to roofs instead). */
        RAW
    }

    /** A rock and the stones cut from it. */
    public static final class Family {
        public final String rock;
        public final DeferredBlock<? extends Block> raw;
        public final Tier tier;
        public Shapes rawShapes;
        @Nullable public Shapes polished;
        @Nullable public Shapes bricks;
        @Nullable public DeferredBlock<Block> crackedBricks;
        @Nullable public DeferredBlock<Block> chiseled;
        /** The new blocks of this family, in creative-tab order. */
        public final List<DeferredBlock<?>> blocks = new ArrayList<>();

        Family(String rock, DeferredBlock<? extends Block> raw, Tier tier) {
            this.rock = rock;
            this.raw = raw;
            this.tier = tier;
        }
    }

    /** Every family by rock id, in creative-tab order. */
    public static final Map<String, Family> FAMILIES = new LinkedHashMap<>();

    private static BlockBehaviour.Properties rockProperties(String rock) {
        for (var r : RockOres.ROCKS) {
            if (r.name().equals(rock)) {
                return BlockBehaviour.Properties.of().mapColor(r.color()).requiresCorrectToolForDrops().strength(r.hardness(), 6f)
                        .sound(r.sound()).instrument(NoteBlockInstrument.BASEDRUM);
            }
        }
        // Limestone, marble: as the stone() blocks of ModBlocks.
        return BlockBehaviour.Properties.ofFullCopy(Blocks.CALCITE).strength(1.5f, 6f);
    }

    private static DeferredBlock<Block> cube(String name, Supplier<BlockBehaviour.Properties> properties) {
        return ModBlocks.block(name, Block::new, properties.get());
    }

    private static Shapes shapes(String prefix, DeferredBlock<? extends Block> base, Supplier<BlockBehaviour.Properties> properties,
                                 boolean wall) {
        DeferredBlock<StairBlock> stairs = ModBlocks.block(prefix + "_stairs", p -> new StairBlock(base.get().defaultBlockState(), p), properties.get());
        DeferredBlock<SlabBlock> slab = ModBlocks.block(prefix + "_slab", SlabBlock::new, properties.get());
        DeferredBlock<WallBlock> walls = wall ? ModBlocks.block(prefix + "_wall", WallBlock::new, properties.get().forceSolidOn()) : null;
        return new Shapes(base, stairs, slab, walls);
    }

    private static Family family(String rock, DeferredBlock<? extends Block> raw, Tier tier) {
        Supplier<BlockBehaviour.Properties> p = () -> rockProperties(rock);
        var f = new Family(rock, raw, tier);
        f.rawShapes = shapes(rock, raw, p, true);
        f.blocks.addAll(f.rawShapes.shapes());
        if (tier == Tier.FULL || tier == Tier.MEDIUM) {
            var polished = cube("polished_" + rock, p);
            f.polished = shapes("polished_" + rock, polished, p, true);
            f.blocks.add(polished);
            f.blocks.addAll(f.polished.shapes());
        }
        if (tier == Tier.FULL || tier == Tier.BRICKS) {
            var bricks = cube(rock + "_bricks", p);
            f.bricks = shapes(rock + "_brick", bricks, p, true);
            f.blocks.add(bricks);
            f.blocks.addAll(f.bricks.shapes());
        }
        if (tier == Tier.FULL) {
            f.crackedBricks = cube("cracked_" + rock + "_bricks", p);
            f.chiseled = cube("chiseled_" + rock, p);
            f.blocks.add(f.crackedBricks);
            f.blocks.add(f.chiseled);
        }
        FAMILIES.put(rock, f);
        return f;
    }

    private static BlockBehaviour.Properties rock(String rock) {
        return rockProperties(rock);
    }

    // ---- families of the rocks of the underground layers, and of limestone
    public static final Family GNEISS = family("gneiss", ModBlocks.GNEISS, Tier.FULL);
    public static final Family DARK_GRANITE = family("dark_granite", ModBlocks.DARK_GRANITE, Tier.FULL);
    public static final Family GABBRO = family("gabbro", ModBlocks.GABBRO, Tier.FULL);
    public static final Family MIGMATITE = family("migmatite", ModBlocks.MIGMATITE, Tier.FULL);
    public static final Family QUARTZITE = family("quartzite", ModBlocks.QUARTZITE, Tier.FULL);
    public static final Family SCHIST = family("schist", ModBlocks.SCHIST, Tier.MEDIUM);
    public static final Family AMPHIBOLITE = family("amphibolite", ModBlocks.AMPHIBOLITE, Tier.MEDIUM);
    public static final Family PERIDOTITE = family("peridotite", ModBlocks.PERIDOTITE, Tier.MEDIUM);
    public static final Family ECLOGITE = family("eclogite", ModBlocks.ECLOGITE, Tier.MEDIUM);
    public static final Family BEDDED_SANDSTONE = family("bedded_sandstone", ModBlocks.BEDDED_SANDSTONE, Tier.MEDIUM);
    public static final Family MUDSTONE = family("mudstone", ModBlocks.MUDSTONE, Tier.MEDIUM);
    public static final Family KIMBERLITE = family("kimberlite", ModBlocks.KIMBERLITE, Tier.MEDIUM);
    public static final Family HORNFELS = family("hornfels", ModBlocks.HORNFELS, Tier.BRICKS);
    public static final Family SHALE = family("shale", ModBlocks.SHALE, Tier.RAW);
    public static final Family PHYLLITE = family("phyllite", ModBlocks.PHYLLITE, Tier.RAW);
    public static final Family LIMESTONE = family("limestone", ModBlocks.LIMESTONE, Tier.FULL);

    // ---- stones with a trait of their rock
    public static final DeferredBlock<Block> QUARTZITE_TILES = cube("quartzite_tiles", () -> rock("quartzite"));
    public static final DeferredBlock<Block> SCHIST_TILES = cube("schist_tiles", () -> rock("schist"));
    public static final DeferredBlock<Block> AMPHIBOLITE_TILES = cube("amphibolite_tiles", () -> rock("amphibolite"));
    public static final DeferredBlock<Block> GNEISS_COBBLE = cube("gneiss_cobble", () -> rock("gneiss"));
    public static final DeferredBlock<Block> FLAMED_DARK_GRANITE = cube("flamed_dark_granite", () -> rock("dark_granite"));
    public static final DeferredBlock<Block> SMOOTH_BEDDED_SANDSTONE = cube("smooth_bedded_sandstone", () -> rock("bedded_sandstone"));
    public static final Shapes QUARTZITE_TILE_SHAPES = shapes("quartzite_tile", QUARTZITE_TILES, () -> rock("quartzite"), true);
    public static final Shapes SCHIST_TILE_SHAPES = shapes("schist_tile", SCHIST_TILES, () -> rock("schist"), true);
    public static final Shapes AMPHIBOLITE_TILE_SHAPES = shapes("amphibolite_tile", AMPHIBOLITE_TILES, () -> rock("amphibolite"), true);
    public static final Shapes GNEISS_COBBLE_SHAPES = shapes("gneiss_cobble", GNEISS_COBBLE, () -> rock("gneiss"), true);
    public static final Shapes FLAMED_DARK_GRANITE_SHAPES = shapes("flamed_dark_granite", FLAMED_DARK_GRANITE, () -> rock("dark_granite"), true);
    public static final Shapes SMOOTH_BEDDED_SANDSTONE_SHAPES = shapes("smooth_bedded_sandstone", SMOOTH_BEDDED_SANDSTONE,
            () -> rock("bedded_sandstone"), false);
    /** Schist and a glass pane: a cloudy mica window, as in old log houses. */
    public static final DeferredBlock<IronBarsBlock> MICA_WINDOW = ModBlocks.block("mica_window", IronBarsBlock::new,
            BlockBehaviour.Properties.ofFullCopy(Blocks.GLASS_PANE).mapColor(MapColor.TERRACOTTA_YELLOW));
    public static final DeferredBlock<Block> KIMBERLITE_CLAY = ModBlocks.block("kimberlite_clay", Block::new,
            BlockBehaviour.Properties.ofFullCopy(Blocks.CLAY).mapColor(MapColor.COLOR_LIGHT_BLUE));

    // ---- roofs
    public static final DeferredItem<Item> SHALE_SHINGLES = ModBlocks.ITEMS.register("shale_shingles", () -> new Item(new Item.Properties()));
    public static final DeferredBlock<Block> BAKED_SHALE = cube("baked_shale", () -> rock("shale").mapColor(MapColor.TERRACOTTA_ORANGE));
    public static final Shapes BAKED_SHALE_SHAPES = shapes("baked_shale", BAKED_SHALE, () -> rock("shale").mapColor(MapColor.TERRACOTTA_ORANGE), true);
    public static final DeferredBlock<Block> SHALE_ROOF_TILES = cube("shale_roof_tiles", () -> rock("shale"));
    public static final Shapes SHALE_ROOF = shapes("shale_roof_tile", SHALE_ROOF_TILES, () -> rock("shale"), false);
    public static final DeferredBlock<Block> PHYLLITE_TILES = cube("phyllite_tiles", () -> rock("phyllite"));
    public static final Shapes PHYLLITE_ROOF = shapes("phyllite_tile", PHYLLITE_TILES, () -> rock("phyllite"), false);
    public static final DeferredBlock<SoftBlock> REED_THATCH = ModBlocks.block("reed_thatch", SoftBlock::new,
            BlockBehaviour.Properties.ofFullCopy(Blocks.HAY_BLOCK).mapColor(MapColor.COLOR_YELLOW));
    public static final Shapes REED_THATCH_SHAPES = shapes("reed_thatch", REED_THATCH,
            () -> BlockBehaviour.Properties.ofFullCopy(Blocks.HAY_BLOCK).mapColor(MapColor.COLOR_YELLOW), false);
    public static final DeferredBlock<SoftBlock> DRY_REED_THATCH = ModBlocks.block("dry_reed_thatch", SoftBlock::new,
            BlockBehaviour.Properties.ofFullCopy(Blocks.HAY_BLOCK).mapColor(MapColor.SAND));
    public static final Shapes DRY_REED_THATCH_SHAPES = shapes("dry_reed_thatch", DRY_REED_THATCH,
            () -> BlockBehaviour.Properties.ofFullCopy(Blocks.HAY_BLOCK).mapColor(MapColor.SAND), false);

    // ---- marble
    public static final Shapes MARBLE_BRICKS = shapes("marble_brick", ModBlocks.MARBLE_BRICKS, () -> rock("marble"), true);

    // ---- limestone
    public static final Shapes MOSSY_LIMESTONE = shapes("mossy_limestone", ModBlocks.MOSSY_LIMESTONE, () -> rock("limestone"), true);
    public static final DeferredBlock<Block> MOSSY_LIMESTONE_BRICKS = cube("mossy_limestone_bricks", () -> rock("limestone"));
    public static final Shapes MOSSY_LIMESTONE_BRICK_SHAPES = shapes("mossy_limestone_brick", MOSSY_LIMESTONE_BRICKS, () -> rock("limestone"), true);
    public static final Shapes WET_LIMESTONE = shapes("wet_limestone", ModBlocks.WET_LIMESTONE, () -> rock("limestone"), true);

    // ---- dry rivers
    public static final DeferredBlock<Block> CRACKED_MUD_TILES = ModBlocks.block("cracked_mud_tiles", Block::new,
            BlockBehaviour.Properties.ofFullCopy(Blocks.MUD_BRICKS).mapColor(MapColor.TERRACOTTA_BROWN));
    public static final Shapes CRACKED_MUD_TILE_SHAPES = shapes("cracked_mud_tile", CRACKED_MUD_TILES,
            () -> BlockBehaviour.Properties.ofFullCopy(Blocks.MUD_BRICKS).mapColor(MapColor.TERRACOTTA_BROWN), true);

    // ---- willow swamp
    public static final DeferredItem<Item> WILLOW_BARK = ModBlocks.ITEMS.register("willow_bark", () -> new Item(new Item.Properties()));
    public static final DeferredItem<WillowBarkTeaItem> WILLOW_BARK_TEA = ModBlocks.ITEMS.register("willow_bark_tea",
            () -> new WillowBarkTeaItem(new Item.Properties().stacksTo(16)));
    public static final DeferredBlock<WickerBasketBlock> WICKER_BASKET = ModBlocks.block("wicker_basket", WickerBasketBlock::new,
            BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(0.8f).sound(SoundType.BAMBOO_WOOD).noOcclusion().ignitedByLava());
    public static final DeferredBlock<SoftBlock> SPANISH_MOSS_BLOCK = ModBlocks.block("spanish_moss_block", SoftBlock::new,
            BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_LIGHT_GRAY).strength(0.4f).sound(SoundType.MOSS).ignitedByLava());

    // ---- glowing caves
    public static final DeferredBlock<GlowingRopeBlock> GLOWING_ROPE = ModBlocks.block("glowing_rope", GlowingRopeBlock::new,
            BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_CYAN).noCollission().instabreak().sound(SoundType.WOOL)
                    .lightLevel(s -> 8).pushReaction(PushReaction.DESTROY));
    public static final DeferredBlock<LanternBlock> GLOWWORM_LANTERN = ModBlocks.block("glowworm_lantern", LanternBlock::new,
            BlockBehaviour.Properties.ofFullCopy(Blocks.LANTERN).mapColor(MapColor.COLOR_LIGHT_BLUE).lightLevel(s -> 10));
    /** White lime plaster and its dyed variants (by dye colour; white is the plain plaster). */
    public static final Map<DyeColor, DeferredBlock<Block>> LIME_PLASTER = plaster();

    private static Map<DyeColor, DeferredBlock<Block>> plaster() {
        var map = new LinkedHashMap<DyeColor, DeferredBlock<Block>>();
        for (DyeColor color : DyeColor.values()) {
            String name = color == DyeColor.WHITE ? "lime_plaster" : color.getSerializedName() + "_lime_plaster";
            map.put(color, ModBlocks.block(name, Block::new, BlockBehaviour.Properties.ofFullCopy(Blocks.WHITE_TERRACOTTA)
                    .mapColor(color.getMapColor()).strength(1.0f, 4.0f)));
        }
        return map;
    }

    private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES = DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, Altum.MODID);
    @SuppressWarnings("DataFlowIssue")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<WickerBasketBlockEntity>> WICKER_BASKET_ENTITY =
            BLOCK_ENTITIES.register("wicker_basket", () -> BlockEntityType.Builder.of(WickerBasketBlockEntity::new, WICKER_BASKET.get()).build(null));

    private static final DeferredRegister<net.minecraft.world.item.crafting.RecipeType<?>> RECIPE_TYPES =
            DeferredRegister.create(Registries.RECIPE_TYPE, Altum.MODID);
    private static final DeferredRegister<net.minecraft.world.item.crafting.RecipeSerializer<?>> RECIPE_SERIALIZERS =
            DeferredRegister.create(Registries.RECIPE_SERIALIZER, Altum.MODID);
    /** Drying in the wicker basket. */
    public static final DeferredHolder<net.minecraft.world.item.crafting.RecipeType<?>, net.minecraft.world.item.crafting.RecipeType<DryingRecipe>> DRYING =
            RECIPE_TYPES.register("drying", () -> net.minecraft.world.item.crafting.RecipeType.simple(me.nyxia.altum.registry.ModRegistries.id("drying")));
    public static final DeferredHolder<net.minecraft.world.item.crafting.RecipeSerializer<?>, net.minecraft.world.item.crafting.RecipeSerializer<DryingRecipe>> DRYING_SERIALIZER =
            RECIPE_SERIALIZERS.register("drying", () -> DryingRecipe.SERIALIZER);

    /** Loads this class (its blocks join the registers of ModBlocks) and registers block entities and recipe types. */
    static void register(IEventBus modBus) {
        BLOCK_ENTITIES.register(modBus);
        RECIPE_TYPES.register(modBus);
        RECIPE_SERIALIZERS.register(modBus);
    }
}
