package me.nyxia.altum.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LevelChunkSection.class)
public abstract class LevelChunkSectionMixin {
    /** Local palettes use consecutive ids. Count their occurrences in a small array on load. */
    @WrapOperation(method = "recalcBlockCounts", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/chunk/PalettedContainer;count(Lnet/minecraft/world/level/chunk/PalettedContainer$CountConsumer;)V"))
    private void altum$localCounts(PalettedContainer<BlockState> states,
                                       PalettedContainer.CountConsumer<BlockState> consumer, Operation<Void> original) {
        var data = states.data;
        if (!(data.storage() instanceof SimpleBitStorage storage) || storage.getBits() > 8) {
            original.call(states, consumer);
            return;
        }
        int[] counts = new int[1 << storage.getBits()];
        storage.getAll(id -> counts[id]++);
        for (int i = 0; i < counts.length; i++) {
            if (counts[i] != 0) consumer.accept(data.palette().valueFor(i), counts[i]);
        }
    }
}
