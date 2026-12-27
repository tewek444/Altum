package me.nyxia.altum.integration;

import me.nyxia.altum.block.DryingRecipe;
import me.nyxia.altum.block.Masonry;
import me.nyxia.altum.registry.ModRegistries;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.drawable.IDrawableAnimated;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.registration.IRecipeCatalystRegistration;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeHolder;

/** JEI (and REI through its JEI support): the drying recipes of the wicker basket. Loaded by JEI only. */
@JeiPlugin
public class JeiCompat implements IModPlugin {
    private static final RecipeType<RecipeHolder<DryingRecipe>> DRYING = RecipeType.createRecipeHolderType(ModRegistries.id("drying"));

    @Override
    public ResourceLocation getPluginUid() {
        return ModRegistries.id("jei");
    }

    @Override
    public void registerCategories(IRecipeCategoryRegistration registration) {
        registration.addRecipeCategories(new Category(registration.getJeiHelpers().getGuiHelper()));
    }

    @Override
    public void registerRecipes(IRecipeRegistration registration) {
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        registration.addRecipes(DRYING, level.getRecipeManager().getAllRecipesFor(Masonry.DRYING.get()));
    }

    @Override
    public void registerRecipeCatalysts(IRecipeCatalystRegistration registration) {
        registration.addRecipeCatalyst(Masonry.WICKER_BASKET.get(), DRYING);
    }

    private static final class Category implements IRecipeCategory<RecipeHolder<DryingRecipe>> {
        private final IDrawable icon;
        private final mezz.jei.api.helpers.IGuiHelper gui;
        /** Animated arrows by drying time (an arrow animates from when it was made, so it is made once). */
        private final java.util.Map<Integer, IDrawableAnimated> arrows = new java.util.HashMap<>();

        Category(mezz.jei.api.helpers.IGuiHelper gui) {
            this.gui = gui;
            this.icon = gui.createDrawableItemLike(Masonry.WICKER_BASKET.get());
        }

        @Override
        public RecipeType<RecipeHolder<DryingRecipe>> getRecipeType() {
            return DRYING;
        }

        @Override
        public Component getTitle() {
            return Component.translatable("jei.altum.drying");
        }

        @Override
        public int getWidth() {
            return 82;
        }

        @Override
        public int getHeight() {
            return 30;
        }

        @Override
        public IDrawable getIcon() {
            return icon;
        }

        @Override
        public void setRecipe(IRecipeLayoutBuilder builder, RecipeHolder<DryingRecipe> recipe, IFocusGroup focuses) {
            builder.addSlot(RecipeIngredientRole.INPUT, 1, 1).addIngredients(recipe.value().ingredient());
            builder.addSlot(RecipeIngredientRole.OUTPUT, 61, 1).addItemStack(recipe.value().result());
        }

        @Override
        public void draw(RecipeHolder<DryingRecipe> recipe, IRecipeSlotsView slots, GuiGraphics graphics, double mouseX, double mouseY) {
            int ticks = recipe.value().time();
            IDrawableAnimated arrow = arrows.computeIfAbsent(ticks, gui::createAnimatedRecipeArrow);
            arrow.draw(graphics, 26, 1);
            graphics.drawString(Minecraft.getInstance().font, Component.translatable("jei.altum.drying.time", ticks / 20), 26, 20, 0xFF808080, false);
        }
    }
}
