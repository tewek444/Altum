package me.nyxia.altum.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import me.nyxia.altum.block.WickerBasketBlockEntity;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

/** The plants drying in a wicker basket, lying on its bottom in a little heap. */
public class WickerBasketRenderer implements BlockEntityRenderer<WickerBasketBlockEntity> {
    /** Where each of the four plants lies (x, z in blocks) and how it is turned (degrees). */
    private static final float[][] PLACES = {{0.36f, 0.38f, 20}, {0.64f, 0.36f, 110}, {0.62f, 0.64f, 200}, {0.38f, 0.62f, 290}};

    private final ItemRenderer items;

    public WickerBasketRenderer(BlockEntityRendererProvider.Context context) {
        this.items = context.getItemRenderer();
    }

    @Override
    public void render(WickerBasketBlockEntity basket, float partialTick, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        var list = basket.items();
        int seed = (int) basket.getBlockPos().asLong();
        for (int i = 0; i < list.size(); i++) {
            ItemStack stack = list.get(i);
            if (stack.isEmpty()) continue;
            float[] place = PLACES[i];
            pose.pushPose();
            pose.translate(place[0], 1.2f / 16 + i * 0.012f, place[1]);
            pose.mulPose(Axis.YP.rotationDegrees(place[2]));
            pose.mulPose(Axis.XP.rotationDegrees(90));
            pose.scale(0.42f, 0.42f, 0.42f);
            items.renderStatic(stack, ItemDisplayContext.FIXED, light, overlay, pose, buffers, basket.getLevel(), seed + i);
            pose.popPose();
        }
    }
}
