package me.nyxia.altum.block;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A rope of glowing threads: climbable (in {@code #minecraft:climbable}) and, unlike the strands it is made of, firm
 * enough in the middle for a lantern (or a chain) to hang from its end.
 */
public class GlowingRopeBlock extends HangingStrandBlock {
    public static final MapCodec<GlowingRopeBlock> CODEC = simpleCodec(GlowingRopeBlock::new);
    /** The core of the rope: what a hanging lantern holds on to (lanterns check the middle of the face above them). */
    private static final VoxelShape CORE = Block.box(6, 0, 6, 10, 16, 10);

    public GlowingRopeBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return CODEC;
    }

    @Override
    protected VoxelShape getBlockSupportShape(BlockState state, BlockGetter level, BlockPos pos) {
        return CORE;
    }

    /** Over a lantern or a chain the rope runs down to the bottom of its block (no tip), so the two meet. */
    private boolean continues(BlockState below) {
        return below.is(this) || below.getBlock() instanceof net.minecraft.world.level.block.LanternBlock
                || below.is(net.minecraft.world.level.block.Blocks.CHAIN);
    }

    @Override
    public BlockState getStateForPlacement(net.minecraft.world.item.context.BlockPlaceContext context) {
        BlockState state = super.getStateForPlacement(context);
        if (state == null) return null;
        return state.setValue(TIP, !continues(context.getLevel().getBlockState(context.getClickedPos().below())));
    }

    @Override
    protected BlockState updateShape(BlockState state, net.minecraft.core.Direction direction, BlockState neighbor,
                                     net.minecraft.world.level.LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        BlockState updated = super.updateShape(state, direction, neighbor, level, pos, neighborPos);
        if (direction == net.minecraft.core.Direction.DOWN && updated.is(this)) return updated.setValue(TIP, !continues(neighbor));
        return updated;
    }
}
