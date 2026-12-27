package me.nyxia.altum.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * LODs: structures place no entities. They would be dropped anyway, and making them was not harmless: a villager's
 * cat asks the real level which structure it stands in, which made the LOD thread wait for a real chunk while it held
 * the locks that chunk's generation needed (the server hung until the watchdog stopped it).
 */
@Mixin(StructureTemplate.class)
public abstract class StructureTemplateLodMixin {
    @Inject(method = "addEntitiesToWorld", at = @At("HEAD"), cancellable = true)
    private void altum$noEntitiesInLods(ServerLevelAccessor level, BlockPos pos, StructurePlaceSettings settings, CallbackInfo ci) {
        if (me.nyxia.altum.voxy.LodContext.active()) ci.cancel();
    }
}
