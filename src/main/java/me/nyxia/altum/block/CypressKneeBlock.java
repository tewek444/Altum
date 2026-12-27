package me.nyxia.altum.block;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** The taper at the exposed end of an aerial root. */
public final class CypressKneeBlock extends Block {
    public static final MapCodec<CypressKneeBlock> CODEC = simpleCodec(CypressKneeBlock::new);
    private static final VoxelShape SHAPE = Shapes.or(
            box(1, 0, 1, 15, 5, 15), box(3, 5, 3, 13, 11, 13), box(5, 11, 5, 11, 16, 11));

    public CypressKneeBlock(Properties properties) {
        super(properties);
    }

    @Override
    public MapCodec<CypressKneeBlock> codec() {
        return CODEC;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }
}
