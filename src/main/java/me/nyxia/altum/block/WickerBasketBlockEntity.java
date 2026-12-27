package me.nyxia.altum.block;

import java.util.Optional;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What lies in a wicker basket: up to four plants, each drying by its {@link DryingRecipe}. Like food on a campfire, the
 * plants are shown on the model and synced to the players who see the basket.
 */
public class WickerBasketBlockEntity extends BlockEntity {
    public static final int SLOTS = 4;

    private final NonNullList<ItemStack> items = NonNullList.withSize(SLOTS, ItemStack.EMPTY);
    private final int[] progress = new int[SLOTS];
    private final int[] total = new int[SLOTS];

    public WickerBasketBlockEntity(BlockPos pos, BlockState state) {
        super(Masonry.WICKER_BASKET_ENTITY.get(), pos, state);
    }

    public NonNullList<ItemStack> items() {
        return items;
    }

    public static Optional<RecipeHolder<DryingRecipe>> recipe(Level level, ItemStack stack) {
        return level.getRecipeManager().getRecipeFor(Masonry.DRYING.get(), new SingleRecipeInput(stack), level);
    }

    /** Lays one of {@code stack} into a free place; false if the basket is full. */
    public boolean add(ItemStack stack, int time) {
        for (int i = 0; i < SLOTS; i++) {
            if (!items.get(i).isEmpty()) continue;
            items.set(i, stack.copyWithCount(1));
            progress[i] = 0;
            total[i] = time;
            changed();
            return true;
        }
        return false;
    }

    /** Takes out the last thing laid in (dried or not), or empty. */
    public ItemStack take() {
        for (int i = SLOTS - 1; i >= 0; i--) {
            ItemStack stack = items.get(i);
            if (stack.isEmpty()) continue;
            items.set(i, ItemStack.EMPTY);
            progress[i] = 0;
            total[i] = 0;
            changed();
            return stack;
        }
        return ItemStack.EMPTY;
    }

    public int count() {
        int n = 0;
        for (ItemStack stack : items) if (!stack.isEmpty()) n++;
        return n;
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, WickerBasketBlockEntity basket) {
        boolean dried = false;
        for (int i = 0; i < SLOTS; i++) {
            ItemStack stack = basket.items.get(i);
            if (stack.isEmpty() || basket.total[i] <= 0) continue;
            if (++basket.progress[i] < basket.total[i]) continue;
            var recipe = recipe(level, stack);
            basket.items.set(i, recipe.map(r -> r.value().assemble(new SingleRecipeInput(stack), level.registryAccess())).orElse(stack));
            basket.progress[i] = 0;
            basket.total[i] = 0;
            dried = true;
        }
        if (dried) basket.changed();
        else if (level.getGameTime() % 20 == 0) basket.setChanged();
    }

    private void changed() {
        setChanged();
        if (level != null) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        ContainerHelper.saveAllItems(tag, items, true, registries);
        tag.putIntArray("progress", progress);
        tag.putIntArray("total", total);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        items.clear();
        ContainerHelper.loadAllItems(tag, items, registries);
        int[] p = tag.getIntArray("progress");
        int[] t = tag.getIntArray("total");
        for (int i = 0; i < SLOTS; i++) {
            progress[i] = i < p.length ? p[i] : 0;
            total[i] = i < t.length ? t[i] : 0;
        }
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        ContainerHelper.saveAllItems(tag, items, true, registries);
        return tag;
    }

    @Nullable
    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
