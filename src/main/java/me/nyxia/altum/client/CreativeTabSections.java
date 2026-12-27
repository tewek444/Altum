package me.nyxia.altum.client;

import me.nyxia.altum.block.CreativeSections;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

/**
 * Client state and drawing of the section banners in the Altum creative tab: a 162x18 picture over the empty row
 * before each section (the slot row exactly, frame included), animated while the mouse is over it, with the title on a
 * tinted plate, its letters light above and darker below.
 */
public final class CreativeTabSections {
    private CreativeTabSections() {}

    public static int[] headerRows = new int[0];
    public static int currentRow;

    private static final int WIDTH = 162;
    private static final int HEIGHT = 18;
    /** Milliseconds per banner frame (6 ticks). */
    private static final float FRAME_MS = 300;

    /** Animation time of each banner: runs only while hovered, so a banner rests on the frame where it stopped. */
    private static final float[] played = new float[CreativeSections.values().length];
    private static long lastFrame = Util.getMillis();

    /** Draws the banners in GUI-relative coordinates (called from renderLabels, before tooltips). */
    public static void render(GuiGraphics graphics, int mouseX, int mouseY) {
        var font = Minecraft.getInstance().font;
        var sections = CreativeSections.values();
        // renderLabels is translated to the screen's corner; scissors and the mouse are in screen coordinates.
        var pose = graphics.pose().last().pose();
        int left = (int) pose.m30();
        int top = (int) pose.m31();
        long now = Util.getMillis();
        float elapsed = Math.min(250, now - lastFrame);
        lastFrame = now;
        for (int i = 0; i < sections.length && i < headerRows.length; i++) {
            int row = headerRows[i] - currentRow;
            if (row < 0 || row > 4) continue;
            var section = sections[i];
            int x = 8;
            int y = 17 + row * HEIGHT;
            boolean hovered = mouseX >= left + x && mouseX < left + x + WIDTH && mouseY >= top + y && mouseY < top + y + HEIGHT;
            if (hovered) played[i] += elapsed;
            int frame = (int) (played[i] / FRAME_MS) % CreativeSections.BANNER_FRAMES;

            graphics.pose().pushPose();
            graphics.pose().translate(0, 0, 200);
            graphics.blit(section.banner(), x, y, 0, frame * HEIGHT, WIDTH, HEIGHT, WIDTH, HEIGHT * CreativeSections.BANNER_FRAMES);
            Component title = section.title();
            int textWidth = font.width(title);
            graphics.fill(x + 2, y + 2, x + textWidth + 8, y + HEIGHT - 2, section.titleBackground);
            graphics.pose().translate(0, 0, 1);
            int tx = x + 5;
            int ty = y + 5;
            graphics.drawString(font, title, tx, ty, section.titleDark, true);
            graphics.pose().translate(0, 0, 1);
            graphics.enableScissor(left + tx, top + ty, left + tx + textWidth, top + ty + 5);
            graphics.drawString(font, title, tx, ty, section.titleLight, false);
            graphics.disableScissor();
            graphics.pose().popPose();
        }
    }

    /** In the creative menu, an item of a section names its section under the item's name. */
    public static void onTooltip(ItemTooltipEvent event) {
        if (!(Minecraft.getInstance().screen instanceof CreativeModeInventoryScreen) || event.getToolTip().isEmpty()) return;
        CreativeSections section = sectionOf(event.getItemStack().getItem());
        if (section != null) event.getToolTip().add(1, section.title().copy().withStyle(ChatFormatting.BLUE));
    }

    private static java.util.Map<Item, CreativeSections> bySection;

    private static CreativeSections sectionOf(Item item) {
        if (bySection == null) {
            var map = new java.util.IdentityHashMap<Item, CreativeSections>();
            for (var section : CreativeSections.values()) {
                for (var block : section.blocks()) if (block != null) map.putIfAbsent(block.asItem(), section);
            }
            bySection = map;
        }
        return BuiltInRegistries.ITEM.getKey(item).getNamespace().equals(me.nyxia.altum.Altum.MODID) ? bySection.get(item) : null;
    }
}
