package me.nyxia.altum.client;

import javax.annotation.Nullable;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;

/** Entry point from the mod list, /altum settings and the Sodium page. */
final class AltumConfigScreen extends EditorScreen {
    private int x, y, w;
    private Button world;

    AltumConfigScreen(@Nullable Screen parent) { super(parent, text("Altum")); }

    @Override protected void init() {
        w = Math.min(344, width - 18);
        x = (width - w) / 2;
        y = Math.max(4, (height - 216) / 2);
        button(x + 10, y + 36, w - 20, 20, tr("defaults"), () -> minecraft.setScreen(WorldEditor.defaults(this)));
        world = button(x + 10, y + 77, w - 20, 20, tr("active"), () -> {
            if (ClientSettings.hasWorld()) minecraft.setScreen(WorldEditor.active(this));
        });
        world.active = ClientSettings.hasWorld();
        button(x + 10, y + 118, w - 20, 20, tr("performance"), () -> minecraft.setScreen(new PerformanceScreen(this)));
        button(x + 10, y + 184, w - 20, 20, CommonComponents.GUI_DONE, this::onClose);
    }

    @Override public void tick() { world.active = ClientSettings.hasWorld(); }

    @Override public void renderBackground(GuiGraphics g, int mx, int my, float tick) {
        super.renderBackground(g, mx, my, tick);
        panel(g, x, y, w, 216);
        g.fill(x + 1, y + 1, x + w - 1, y + 2, MINT);
        g.drawString(font, title, x + 12, y + 14, TEXT, false);
        g.drawString(font, "ALPHA 6", x + w - 12 - font.width("ALPHA 6"), y + 14, MINT, false);
        fit(g, tr("defaults_help"), x + 12, y + 60, w - 24, SUB, mx, my);
        String status = !ClientSettings.connected() ? "no_world" : !ClientSettings.allowed() ? "denied"
                : !ClientSettings.hasWorld() ? "not_altum" : ClientSettings.pending() ? "pending" : "active_help";
        fit(g, tr(status), x + 12, y + 101, w - 24, ClientSettings.pending() ? GOLD : SUB, mx, my);
        fit(g, tr("performance_help"), x + 12, y + 142, w - 24, SUB, mx, my);
        g.fill(x + 12, y + 158, x + w - 12, y + 159, LINE);
        fit(g, tr(!ClientSettings.connected() ? "local" : ClientSettings.allowed() ? "server" : "personal"),
                x + 12, y + 166, w - 24, MINT, mx, my);
    }
}
