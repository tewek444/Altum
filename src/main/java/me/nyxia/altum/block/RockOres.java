package me.nyxia.altum.block;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.util.valueproviders.ConstantInt;
import net.minecraft.util.valueproviders.IntProvider;
import net.minecraft.util.valueproviders.UniformInt;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DropExperienceBlock;
import net.minecraft.world.level.block.RedStoneOreBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.neoforge.registries.DeferredBlock;

/**
 * Ores wrapped in the rocks of the underground layers. World generation places the vanilla ores (the rocks are in the
 * stone and deepslate ore tags); {@link #swap} turns an ore placed into one of our rocks into that rock's own ore.
 */
public final class RockOres {
    private RockOres() {}

    /** The vanilla overworld ores: their stone and deepslate blocks, what they smelt into, the tool tier they need. */
    public enum Kind {
        COAL(Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE, Items.COAL, 0.1f, 0, UniformInt.of(0, 2)),
        IRON(Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE, Items.IRON_INGOT, 0.7f, 1, ConstantInt.of(0)),
        COPPER(Blocks.COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE, Items.COPPER_INGOT, 0.7f, 1, ConstantInt.of(0)),
        GOLD(Blocks.GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE, Items.GOLD_INGOT, 1.0f, 2, ConstantInt.of(0)),
        REDSTONE(Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE, Items.REDSTONE, 0.7f, 2, ConstantInt.of(0)),
        LAPIS(Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE, Items.LAPIS_LAZULI, 0.2f, 1, UniformInt.of(2, 5)),
        DIAMOND(Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE, Items.DIAMOND, 1.0f, 2, UniformInt.of(3, 7)),
        EMERALD(Blocks.EMERALD_ORE, Blocks.DEEPSLATE_EMERALD_ORE, Items.EMERALD, 1.0f, 2, UniformInt.of(3, 7));

        public final Block stoneOre;
        public final Block deepslateOre;
        /** What the ore block smelts into (the vanilla recipes do the same for the vanilla ore blocks). */
        public final Item smelted;
        public final float experience;
        /** 0: any pickaxe, 1: stone, 2: iron. */
        public final int tier;
        private final IntProvider xp;

        Kind(Block stoneOre, Block deepslateOre, Item smelted, float experience, int tier, IntProvider xp) {
            this.stoneOre = stoneOre;
            this.deepslateOre = deepslateOre;
            this.smelted = smelted;
            this.experience = experience;
            this.tier = tier;
            this.xp = xp;
        }

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        Block create(BlockBehaviour.Properties properties) {
            return this == REDSTONE ? new RedStoneOreBlock(properties) : new DropExperienceBlock(xp, properties);
        }
    }

    /** A rock that holds ores, as {@code ModBlocks} registers it. */
    public record Rock(String name, DeferredBlock<Block> block, MapColor color, float hardness, SoundType sound) {}

    /** The rocks in registration order (filled by {@code ModBlocks}). */
    public static final List<Rock> ROCKS = new ArrayList<>();

    /** The ore of {@code kind} in the rock {@code rock}, or {@code null} for a block that is not one of our rocks. */
    public static Block ore(Block rock, Kind kind) {
        Block[] ores = Table.BY_ROCK.get(rock);
        return ores == null ? null : ores[kind.ordinal()];
    }

    /** The kind of a vanilla ore block, or {@code null}. */
    public static Kind kind(Block vanillaOre) {
        return Table.BY_VANILLA.get(vanillaOre);
    }

    /** The state to place for {@code ore} where {@code existing} is: our rock's own ore instead of a vanilla one. */
    public static BlockState swap(BlockState existing, BlockState ore) {
        Kind kind = Table.BY_VANILLA.get(ore.getBlock());
        if (kind == null) return ore;
        Block[] ores = Table.BY_ROCK.get(existing.getBlock());
        return ores == null ? ore : ores[kind.ordinal()].defaultBlockState();
    }

    /** Built on first use, after registration (class initialisation makes it safe for the generation threads). */
    private static final class Table {
        static final Map<Block, Block[]> BY_ROCK = new IdentityHashMap<>();
        static final Map<Block, Kind> BY_VANILLA = new IdentityHashMap<>();

        static {
            for (var rock : ROCKS) {
                var ores = ModBlocks.ROCK_ORES.get(rock.name());
                Block[] array = new Block[Kind.values().length];
                for (var kind : Kind.values()) array[kind.ordinal()] = ores.get(kind).get();
                BY_ROCK.put(rock.block().get(), array);
            }
            for (var kind : Kind.values()) {
                BY_VANILLA.put(kind.stoneOre, kind);
                BY_VANILLA.put(kind.deepslateOre, kind);
            }
        }
    }
}
