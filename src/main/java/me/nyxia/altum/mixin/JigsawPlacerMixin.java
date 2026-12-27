package me.nyxia.altum.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import me.nyxia.altum.worldgen.JigsawCandidates;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.pools.LegacySinglePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import me.nyxia.altum.config.AltumPerformance;
import me.nyxia.altum.worldgen.AltumChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.block.JigsawBlock;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.apache.commons.lang3.mutable.MutableObject;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The jigsaw placer tests a rectangular candidate against the remaining space,
 * then subtracts the accepted piece's full box. Rebuilding the growing voxel grid
 * for each subtraction is expensive. A box fits iff it fits the original space
 * and intersects none of the boxes removed from that space. Each shared holder
 * is one space, including the independent spaces inside existing pieces.
 */
@Mixin(targets = "net.minecraft.world.level.levelgen.structure.pools.JigsawPlacement$Placer")
public abstract class JigsawPlacerMixin {
    @Shadow @Final private ChunkGenerator chunkGenerator;

    @Unique private IdentityHashMap<MutableObject<VoxelShape>, ArrayList<AABB>> altum$occupied;

    @Unique private JigsawCandidates altum$candidates;

    @WrapOperation(method = "tryPlacingChildren", at = @At(value = "INVOKE", ordinal = 1,
            target = "Lnet/minecraft/world/level/levelgen/structure/pools/StructurePoolElement;getShuffledJigsawBlocks(Lnet/minecraft/world/level/levelgen/structure/templatesystem/StructureTemplateManager;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Rotation;Lnet/minecraft/util/RandomSource;)Ljava/util/List;"))
    private List<StructureBlockInfo> altum$rotated(StructurePoolElement element, StructureTemplateManager manager,
            BlockPos pos, Rotation rotation, RandomSource random, Operation<List<StructureBlockInfo>> original,
            @Local(ordinal = 0) StructureBlockInfo parent) {
        if (pos == BlockPos.ZERO && parent.nbt() != null
                && (element.getClass() == SinglePoolElement.class || element.getClass() == LegacySinglePoolElement.class)
                && chunkGenerator instanceof AltumChunkGenerator && AltumPerformance.fastGeneration()) {
            if (altum$candidates == null) altum$candidates = new JigsawCandidates();
            return altum$candidates.connectors(element, manager, rotation, random, parent);
        }
        return original.call(element, manager, pos, rotation, random);
    }

    // Reject incompatible connectors before parsing the joint type. The original
    // alignment and top-face checks still decide every possible match.
    @WrapOperation(method = "tryPlacingChildren", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/JigsawBlock;canAttach(Lnet/minecraft/world/level/levelgen/structure/templatesystem/StructureTemplate$StructureBlockInfo;Lnet/minecraft/world/level/levelgen/structure/templatesystem/StructureTemplate$StructureBlockInfo;)Z"))
    private boolean altum$compatible(StructureBlockInfo parent, StructureBlockInfo candidate, Operation<Boolean> original) {
        if (altum$occupied != null) {
            if (JigsawBlock.getFrontFacing(parent.state()) != JigsawBlock.getFrontFacing(candidate.state()).getOpposite()) return false;
            if (parent.nbt() != null && candidate.nbt() != null && !parent.nbt().getString("target").equals(candidate.nbt().getString("name"))) return false;
        }
        return original.call(parent, candidate);
    }

    @WrapOperation(method = "tryPlacingChildren", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/phys/shapes/Shapes;joinIsNotEmpty(Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/BooleanOp;)Z"))
    private boolean altum$intersects(VoxelShape space, VoxelShape candidate, BooleanOp op, Operation<Boolean> original,
                                         @Local(ordinal = 2) MutableObject<VoxelShape> holder) {
        if (altum$occupied != null && op == BooleanOp.ONLY_SECOND && !candidate.isEmpty()) {
            var boxes = altum$occupied.get(holder);
            if (boxes != null) {
                // Both inputs to this call are made by the placer. The candidate is
                // deflated by exactly 1/4 block, so no near-equal faces need snapping.
                var bounds = candidate.bounds();
                for (int i = boxes.size() - 1; i >= 0; i--) {
                    if (boxes.get(i).intersects(bounds)) return true;
                }
            }
        }
        return original.call(space, candidate, op);
    }

    @WrapOperation(method = "tryPlacingChildren", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/phys/shapes/Shapes;joinUnoptimized(Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/BooleanOp;)Lnet/minecraft/world/phys/shapes/VoxelShape;"))
    private VoxelShape altum$reserve(VoxelShape space, VoxelShape accepted, BooleanOp op, Operation<VoxelShape> original,
                                         @Local(ordinal = 2) MutableObject<VoxelShape> holder) {
        if (op != BooleanOp.ONLY_FIRST || !(chunkGenerator instanceof AltumChunkGenerator)) return original.call(space, accepted, op);
        if (altum$occupied == null) {
            if (!AltumPerformance.fastGeneration()) return original.call(space, accepted, op);
            altum$occupied = new IdentityHashMap<>();
        }
        if (!accepted.isEmpty()) altum$occupied.computeIfAbsent(holder, ignored -> new ArrayList<>()).add(accepted.bounds());
        return space;
    }
}
