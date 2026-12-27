package me.nyxia.altum.block;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.registries.DeferredBlock;

/**
 * Groups of the Altum creative tab. Every group starts on a new row, preceded by an empty row that the client
 * draws over with a banner (see {@code CreativeTabSections}): a picture of the group's place, its title on a tinted
 * plate in two shades.
 */
public enum CreativeSections {
    WILLOW_SWAMP(0xFFE4F5C8, 0xFF9CC77A, 0xB0142A16, () -> List.<net.minecraft.world.level.ItemLike>of(ModBlocks.WILLOW_LOG, ModBlocks.WILLOW_WOOD, ModBlocks.STRIPPED_WILLOW_LOG,
            ModBlocks.STRIPPED_WILLOW_WOOD, ModBlocks.WILLOW_PLANKS, ModBlocks.WILLOW_STAIRS, ModBlocks.WILLOW_SLAB, ModBlocks.WILLOW_FENCE,
            ModBlocks.WILLOW_FENCE_GATE, ModBlocks.WILLOW_DOOR, ModBlocks.WILLOW_TRAPDOOR, ModBlocks.WILLOW_PRESSURE_PLATE,
            ModBlocks.WILLOW_BUTTON, ModBlocks.WILLOW_SIGN_ITEM, ModBlocks.WILLOW_HANGING_SIGN_ITEM, ModBlocks.WILLOW_BOAT,
            ModBlocks.WILLOW_CHEST_BOAT, ModBlocks.WILLOW_LEAVES,
            ModBlocks.WILLOW_SAPLING, ModBlocks.CYPRESS_KNEE, ModBlocks.SPANISH_MOSS, ModBlocks.CATTAIL, ModBlocks.REED, ModBlocks.CATTAIL_TORCH, ModBlocks.ROASTED_CATTAIL_ROOT,
            ModBlocks.WATER_GRASS, ModBlocks.SILT, Masonry.WILLOW_BARK, Masonry.WILLOW_BARK_TEA, Masonry.WICKER_BASKET,
            Masonry.SPANISH_MOSS_BLOCK, Masonry.REED_THATCH, Masonry.REED_THATCH_SHAPES.stairs(), Masonry.REED_THATCH_SHAPES.slab())),
    GLOWING_CAVES(0xFFCFF8FF, 0xFF6CCBEB, 0xB0061226, () -> List.<net.minecraft.world.level.ItemLike>of(ModBlocks.LIMESTONE, ModBlocks.WET_LIMESTONE, ModBlocks.MOSSY_LIMESTONE,
            ModBlocks.LIMESTONE_SPIKE, ModBlocks.GLOWWORMS, ModBlocks.GLOWING_THREADS, ModBlocks.GLOWWORM_JAR, ModBlocks.SLAKED_LIME,
            Masonry.GLOWWORM_LANTERN, Masonry.GLOWING_ROPE)),
    LIMESTONE_MASONRY(0xFFFFF6DC, 0xFFD8C79C, 0xB0302818, () -> concat(Masonry.LIMESTONE.blocks, List.of(Masonry.MOSSY_LIMESTONE.stairs(),
            Masonry.MOSSY_LIMESTONE.slab(), Masonry.MOSSY_LIMESTONE.wall(), Masonry.MOSSY_LIMESTONE_BRICKS, Masonry.MOSSY_LIMESTONE_BRICK_SHAPES.stairs(), Masonry.MOSSY_LIMESTONE_BRICK_SHAPES.slab(), Masonry.MOSSY_LIMESTONE_BRICK_SHAPES.wall(),
            Masonry.WET_LIMESTONE.stairs(), Masonry.WET_LIMESTONE.slab(), Masonry.WET_LIMESTONE.wall()))),
    DRY_RIVERS(0xFFFFEBC4, 0xFFE0A866, 0xB0482A14, () -> List.<net.minecraft.world.level.ItemLike>of(ModBlocks.CRACKED_MUD, ModBlocks.DRY_REEDS, ModBlocks.DRY_CATTAIL, ModBlocks.SILTSTONE,
            ModBlocks.POLISHED_SILTSTONE, ModBlocks.SILTSTONE_BRICKS,
            ModBlocks.SILTSTONE_STAIRS, ModBlocks.SILTSTONE_SLAB, ModBlocks.SILTSTONE_WALL,
            ModBlocks.POLISHED_SILTSTONE_STAIRS, ModBlocks.POLISHED_SILTSTONE_SLAB, ModBlocks.POLISHED_SILTSTONE_WALL,
            ModBlocks.SILTSTONE_BRICK_STAIRS, ModBlocks.SILTSTONE_BRICK_SLAB, ModBlocks.SILTSTONE_BRICK_WALL, Masonry.CRACKED_MUD_TILES,
            Masonry.CRACKED_MUD_TILE_SHAPES.stairs(), Masonry.CRACKED_MUD_TILE_SHAPES.slab(), Masonry.CRACKED_MUD_TILE_SHAPES.wall(),
            Masonry.DRY_REED_THATCH, Masonry.DRY_REED_THATCH_SHAPES.stairs(), Masonry.DRY_REED_THATCH_SHAPES.slab())),
    // The rocks of the underground layers, one row per rock: the rock, then its eight ores.
    SEDIMENTARY(0xFFFFF0D2, 0xFFD2B48C, 0xB03C2E1E, () -> rockRows(ModBlocks.BEDDED_SANDSTONE, ModBlocks.MUDSTONE, ModBlocks.SHALE)),
    METAMORPHIC(0xFFF0F0F6, 0xFFA8B4A4, 0xB0202228, () -> concat(rockRows(ModBlocks.SCHIST, ModBlocks.QUARTZITE, ModBlocks.PHYLLITE,
            ModBlocks.GNEISS, ModBlocks.HORNFELS),
            List.<net.minecraft.world.level.ItemLike>of(ModBlocks.MARBLE,
            ModBlocks.POLISHED_MARBLE, ModBlocks.MARBLE_PILLAR, ModBlocks.CHISELED_MARBLE, ModBlocks.MARBLE_BRICKS,
            ModBlocks.MARBLE_STAIRS, ModBlocks.MARBLE_SLAB, ModBlocks.MARBLE_WALL,
            ModBlocks.POLISHED_MARBLE_STAIRS, ModBlocks.POLISHED_MARBLE_SLAB, ModBlocks.POLISHED_MARBLE_WALL,
            Masonry.MARBLE_BRICKS.stairs(), Masonry.MARBLE_BRICKS.slab(), Masonry.MARBLE_BRICKS.wall()))),
    BASEMENT(0xFFF4E6E2, 0xFFB4A09C, 0xB0181616, () -> rockRows(ModBlocks.DARK_GRANITE, ModBlocks.GABBRO, ModBlocks.AMPHIBOLITE,
            ModBlocks.MIGMATITE)),
    MANTLE(0xFFFFE8B0, 0xFFFF9A3C, 0xB0281A08, () -> rockRows(ModBlocks.PERIDOTITE, ModBlocks.ECLOGITE, ModBlocks.KIMBERLITE)),
    // Stone cut from the rocks: each family on its own rows, then the stones of a single trait.
    MASONRY(0xFFF2EEE6, 0xFFB8AC9C, 0xB0201C18, CreativeSections::masonry),
    FINISHING(0xFFFFE6D6, 0xFFE07A5A, 0xB0301410, () -> concat(List.of(Masonry.SHALE_SHINGLES, Masonry.BAKED_SHALE, Masonry.BAKED_SHALE_SHAPES.stairs(), Masonry.BAKED_SHALE_SHAPES.slab(), Masonry.BAKED_SHALE_SHAPES.wall(), Masonry.SHALE_ROOF_TILES,
            Masonry.SHALE_ROOF.stairs(), Masonry.SHALE_ROOF.slab(), Masonry.PHYLLITE_TILES, Masonry.PHYLLITE_ROOF.stairs(),
            Masonry.PHYLLITE_ROOF.slab(), Masonry.MICA_WINDOW),
            Masonry.LIME_PLASTER.values()));

    public static final int PER_ROW = 9;

    /** Title colours (ARGB): the upper half of the letters, the lower half, and the plate behind them. */
    public final int titleLight;
    public final int titleDark;
    public final int titleBackground;
    private final Supplier<List<net.minecraft.world.level.ItemLike>> blocks;

    CreativeSections(int titleLight, int titleDark, int titleBackground, Supplier<List<net.minecraft.world.level.ItemLike>> blocks) {
        this.titleLight = titleLight;
        this.titleDark = titleDark;
        this.titleBackground = titleBackground;
        this.blocks = blocks;
    }

    private static List<net.minecraft.world.level.ItemLike> concat(java.util.Collection<? extends net.minecraft.world.level.ItemLike> a,
                                                                   java.util.Collection<? extends net.minecraft.world.level.ItemLike> b) {
        var list = new ArrayList<net.minecraft.world.level.ItemLike>(a);
        list.addAll(b);
        return list;
    }

    /** Every family of building stone, each starting on a new row ({@code null}: an empty slot), then the single stones. */
    private static List<net.minecraft.world.level.ItemLike> masonry() {
        var list = new ArrayList<net.minecraft.world.level.ItemLike>();
        for (var family : Masonry.FAMILIES.values()) {
            if (family == Masonry.LIMESTONE) continue;
            list.addAll(family.blocks);
            while (list.size() % PER_ROW != 0) list.add(null);
        }
        list.addAll(List.of(Masonry.QUARTZITE_TILES, Masonry.QUARTZITE_TILE_SHAPES.stairs(), Masonry.QUARTZITE_TILE_SHAPES.slab(), Masonry.QUARTZITE_TILE_SHAPES.wall(), Masonry.SCHIST_TILES, Masonry.SCHIST_TILE_SHAPES.stairs(), Masonry.SCHIST_TILE_SHAPES.slab(), Masonry.SCHIST_TILE_SHAPES.wall(),
                Masonry.AMPHIBOLITE_TILES, Masonry.AMPHIBOLITE_TILE_SHAPES.stairs(), Masonry.AMPHIBOLITE_TILE_SHAPES.slab(), Masonry.AMPHIBOLITE_TILE_SHAPES.wall(), Masonry.GNEISS_COBBLE, Masonry.GNEISS_COBBLE_SHAPES.stairs(), Masonry.GNEISS_COBBLE_SHAPES.slab(), Masonry.GNEISS_COBBLE_SHAPES.wall(),
                Masonry.FLAMED_DARK_GRANITE, Masonry.FLAMED_DARK_GRANITE_SHAPES.stairs(), Masonry.FLAMED_DARK_GRANITE_SHAPES.slab(), Masonry.FLAMED_DARK_GRANITE_SHAPES.wall(), Masonry.SMOOTH_BEDDED_SANDSTONE, Masonry.SMOOTH_BEDDED_SANDSTONE_SHAPES.stairs(), Masonry.SMOOTH_BEDDED_SANDSTONE_SHAPES.slab(),
                Masonry.KIMBERLITE_CLAY));
        return list;
    }

    private static List<net.minecraft.world.level.ItemLike> rockRows(DeferredBlock<?>... rocks) {
        var list = new ArrayList<net.minecraft.world.level.ItemLike>();
        for (var rock : rocks) {
            list.add(rock);
            String name = rock.getId().getPath();
            for (var kind : RockOres.Kind.values()) list.add(ModBlocks.ROCK_ORES.get(name).get(kind));
        }
        return list;
    }

    /** The banner: {@code textures/gui/sections/<name>.png}, {@link #BANNER_FRAMES} frames of 162x18 stacked vertically. */
    public net.minecraft.resources.ResourceLocation banner() {
        return net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(me.nyxia.altum.Altum.MODID,
                "textures/gui/sections/" + name().toLowerCase(java.util.Locale.ROOT) + ".png");
    }

    public static final int BANNER_FRAMES = 16;

    public List<net.minecraft.world.level.ItemLike> blocks() {
        return blocks.get();
    }

    public Component title() {
        return Component.translatable("itemGroup.altum.section." + name().toLowerCase(java.util.Locale.ROOT));
    }

    /** Tab contents in section order, without spacing. */
    public static List<ItemStack> items() {
        var list = new ArrayList<ItemStack>();
        for (var section : values()) section.blocks().forEach(b -> { if (b != null) list.add(new ItemStack(b)); });
        return list;
    }

    /** Total item count; the creative menu holds exactly this many entries before padding. */
    public static int itemCount() {
        int n = 0;
        for (var section : values()) n += (int) section.blocks().stream().filter(java.util.Objects::nonNull).count();
        return n;
    }

    /**
     * Inserts an empty header row before each section and fills each section's last row, so every section starts on
     * its own row. Returns the header row index of each section.
     */
    public static int[] pad(List<ItemStack> items) {
        int[] headerRows = new int[values().length];
        var padded = new ArrayList<ItemStack>();
        int index = 0;
        for (var section : values()) {
            headerRows[section.ordinal()] = padded.size() / PER_ROW;
            for (int i = 0; i < PER_ROW; i++) padded.add(ItemStack.EMPTY);
            // A null entry of a section is an empty slot (a family of stones starting on a new row).
            for (var block : section.blocks()) padded.add(block == null ? ItemStack.EMPTY : items.get(index++));
            while (padded.size() % PER_ROW != 0) padded.add(ItemStack.EMPTY);
        }
        items.clear();
        items.addAll(padded);
        return headerRows;
    }
}
