package me.nyxia.altum.integration;

import dev.emi.emi.api.EmiEntrypoint;
import dev.emi.emi.api.EmiPlugin;
import dev.emi.emi.api.EmiRegistry;
import dev.emi.emi.api.recipe.EmiRecipe;
import dev.emi.emi.api.recipe.EmiRecipeCategory;
import dev.emi.emi.api.stack.EmiIngredient;
import dev.emi.emi.api.stack.EmiStack;
import dev.emi.emi.api.widget.WidgetHolder;
import java.util.List;
import me.nyxia.altum.block.DryingRecipe;
import me.nyxia.altum.block.Masonry;
import me.nyxia.altum.registry.ModRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeHolder;

/** EMI: the drying recipes of the wicker basket. Loaded by EMI only (it finds the {@link EmiEntrypoint}). */
@EmiEntrypoint
public class EmiCompat implements EmiPlugin {
    private static final EmiStack BASKET = EmiStack.of(Masonry.WICKER_BASKET.get());
    private static final EmiRecipeCategory DRYING = new EmiRecipeCategory(ModRegistries.id("drying"), BASKET);

    @Override
    public void register(EmiRegistry registry) {
        registry.addCategory(DRYING);
        registry.addWorkstation(DRYING, BASKET);
        for (var holder : registry.getRecipeManager().getAllRecipesFor(Masonry.DRYING.get())) registry.addRecipe(new Drying(holder));
    }

    private record Drying(RecipeHolder<DryingRecipe> holder) implements EmiRecipe {
        @Override
        public EmiRecipeCategory getCategory() {
            return DRYING;
        }

        @Override
        public ResourceLocation getId() {
            return holder.id();
        }

        @Override
        public List<EmiIngredient> getInputs() {
            return List.of(EmiIngredient.of(holder.value().ingredient()));
        }

        @Override
        public List<EmiStack> getOutputs() {
            return List.of(EmiStack.of(holder.value().result()));
        }

        @Override
        public int getDisplayWidth() {
            return 82;
        }

        @Override
        public int getDisplayHeight() {
            return 28;
        }

        @Override
        public void addWidgets(WidgetHolder widgets) {
            int ticks = holder.value().time();
            widgets.addSlot(getInputs().get(0), 0, 0);
            widgets.addFillingArrow(26, 0, ticks * 50);
            widgets.addSlot(getOutputs().get(0), 60, 0).recipeContext(this);
            widgets.addText(Component.translatable("jei.altum.drying.time", ticks / 20), 26, 19, 0xFF808080, false);
        }

        @Override
        public RecipeHolder<?> getBackingRecipe() {
            return holder;
        }
    }
}
