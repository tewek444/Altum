package me.nyxia.altum.client;

import java.util.function.Consumer;
import javax.annotation.Nullable;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Shared layout primitives for the mod menu and the world editor. */
abstract class EditorScreen extends Screen {
    static final int TEXT = 0xfff0f3eb;
    static final int SUB = 0xffa0b7ba;
    static final int MINT = 0xff8be4c1;
    static final int GOLD = 0xffffce7e;
    static final int ERROR = 0xffff9187;
    static final int LINE = 0xff354b52;
    static final int PANEL = 0xff19282f;
    static final int ROW = 0xff20333a;
    @Nullable final Screen parent;

    EditorScreen(@Nullable Screen parent, Component title) {
        super(title);
        this.parent = parent;
    }

    static Component tr(String id, Object... args) {
        return Component.translatable("altum.editor." + id, args);
    }

    static Component text(String value) { return Component.literal(value); }

    static Component yes(boolean value) {
        return Component.translatable(value ? "options.on" : "options.off").withColor(value ? MINT & 0xffffff : 0xe9b495);
    }

    Button button(int x, int y, int w, int h, Component name, Runnable click) {
        return addRenderableWidget(Button.builder(name, button -> click.run()).bounds(x, y, w, h).build());
    }

    Button hint(Button button, Component help) {
        button.setTooltip(Tooltip.create(help));
        return button;
    }

    EditBox input(int x, int y, int w, int h, Component title, String value, int limit, Consumer<String> change) {
        var box = new EditBox(font, x, y, w, h, title);
        box.setMaxLength(limit);
        box.setValue(value);
        box.setResponder(change);
        box.setTextColor(TEXT);
        return addRenderableWidget(box);
    }

    void fit(GuiGraphics g, Component message, int x, int y, int space, int color, int mx, int my) {
        if (space < 4) return;
        String s = message.getString();
        if (font.width(s) > space) {
            if (inside(mx, my, x, y - 3, space, 15)) setTooltipForNextRenderPass(message);
            s = font.plainSubstrByWidth(s, Math.max(0, space - font.width("…"))) + "…";
        }
        g.drawString(font, s, x, y, color, false);
    }

    static boolean inside(double x, double y, int left, int top, int w, int h) {
        return x >= left && y >= top && x < left + w && y < top + h;
    }

    static void panel(GuiGraphics g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, LINE);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, PANEL);
    }

    @Override public void renderBackground(GuiGraphics g, int mx, int my, float tick) {
        g.fillGradient(0, 0, width, height, 0xff111e26, 0xff091016);
    }

    @Override public void onClose() { minecraft.setScreen(parent); }
}
