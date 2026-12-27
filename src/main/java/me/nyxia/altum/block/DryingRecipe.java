package me.nyxia.altum.block;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.Level;

/**
 * Drying in a wicker basket ({@code altum:drying}): a fresh plant laid in the basket turns into {@code result} after
 * {@code time} ticks. A recipe type of its own, so datapacks can add more and recipe viewers can show them.
 */
public record DryingRecipe(Ingredient ingredient, ItemStack result, int time) implements Recipe<SingleRecipeInput> {
    public static final int DEFAULT_TIME = 2400;

    public static final MapCodec<DryingRecipe> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
            Ingredient.CODEC_NONEMPTY.fieldOf("ingredient").forGetter(DryingRecipe::ingredient),
            ItemStack.STRICT_CODEC.fieldOf("result").forGetter(DryingRecipe::result),
            Codec.INT.optionalFieldOf("time", DEFAULT_TIME).forGetter(DryingRecipe::time)
    ).apply(i, DryingRecipe::new));

    public static final StreamCodec<RegistryFriendlyByteBuf, DryingRecipe> STREAM_CODEC = StreamCodec.composite(
            Ingredient.CONTENTS_STREAM_CODEC, DryingRecipe::ingredient,
            ItemStack.STREAM_CODEC, DryingRecipe::result,
            ByteBufCodecs.VAR_INT, DryingRecipe::time,
            DryingRecipe::new);

    public static final RecipeSerializer<DryingRecipe> SERIALIZER = new RecipeSerializer<>() {
        @Override
        public MapCodec<DryingRecipe> codec() {
            return CODEC;
        }

        @Override
        public StreamCodec<RegistryFriendlyByteBuf, DryingRecipe> streamCodec() {
            return STREAM_CODEC;
        }
    };

    @Override
    public boolean matches(SingleRecipeInput input, Level level) {
        return ingredient.test(input.item());
    }

    @Override
    public ItemStack assemble(SingleRecipeInput input, HolderLookup.Provider registries) {
        return result.copy();
    }

    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return true;
    }

    @Override
    public ItemStack getResultItem(HolderLookup.Provider registries) {
        return result;
    }

    @Override
    public ItemStack getToastSymbol() {
        return new ItemStack(Masonry.WICKER_BASKET.get());
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return Masonry.DRYING_SERIALIZER.get();
    }

    @Override
    public RecipeType<?> getType() {
        return Masonry.DRYING.get();
    }
}
