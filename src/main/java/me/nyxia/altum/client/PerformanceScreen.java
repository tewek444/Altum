package me.nyxia.altum.client;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import me.nyxia.altum.Altum;
import me.nyxia.altum.config.PerformanceOption;
import me.nyxia.altum.config.PerformanceOption.Group;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import static me.nyxia.altum.config.PerformanceOption.*;

final class PerformanceScreen extends EditorScreen {
    private final ClientSettings.Draft draft = new ClientSettings.Draft();
    private final EnumMap<PerformanceOption, String> original = new EnumMap<>(PerformanceOption.class);
    private final EnumMap<PerformanceOption, String> edits = new EnumMap<>(PerformanceOption.class);
    private final List<PerformanceOption> rows = new ArrayList<>();
    private Group group = ClientSettings.canEditHost() ? Group.GENERATION : Group.CLIENT;
    private int x, w, y, rowHeight;
    private Button apply;
    private Component problem;
    private boolean stale;

    PerformanceScreen(Screen parent) {
        super(parent, tr("performance"));
        for (var option : values()) original.put(option, ClientSettings.value(option));
        edits.putAll(original);
    }

    private static Component name(PerformanceOption field) { return Component.translatable("altum.options." + field.id); }
    private static Component help(PerformanceOption field) { return Component.translatable("altum.options." + field.id + ".tooltip"); }

    private boolean editable(PerformanceOption option) {
        if (option.personal()) return true;
        if (!ClientSettings.canEditHost() || !draft.valid()) return false;
        return switch (option) {
            case DEFERRED_MARGIN, DEFERRED_CAVES_BLOCK -> enabled(DEFERRED_CAVES);
            case VOXY_GENERATE, VOXY_RADIUS, VOXY_SHAPE -> enabled(VOXY_ENABLED);
            case VOXY_THREADS, VOXY_FEATURES -> enabled(VOXY_ENABLED) && enabled(VOXY_GENERATE);
            default -> true;
        };
    }

    private boolean enabled(PerformanceOption option) { return Boolean.parseBoolean(edits.get(option)); }

    @Override protected void init() {
        w = Math.min(410, width - 16);
        x = (width - w) / 2;
        y = 52;
        rowHeight = Math.clamp((height - y - 48) / 6, 21, 28);
        int tab = (w + 3) / 3;
        for (Group category : Group.values()) {
            var control = button(x + category.ordinal() * tab, 24, tab - 3, 20,
                    tr("group." + category.name().toLowerCase(java.util.Locale.ROOT)), () -> {
                        group = category;
                        rebuildWidgets();
                    });
            control.active = category != group;
        }
        rows.clear();
        for (var field : values()) {
            if (field.group != group) continue;
            int top = y + rowHeight * rows.size() + (rowHeight - 18) / 2;
            rows.add(field);
            int size = field == DEFERRED_CAVES_BLOCK ? Math.min(w - 103, 207) : 102;
            int start = x + w - 6 - size;
            if (field.flag() || field == VOXY_SHAPE) {
                Component label = field.flag() ? yes(enabled(field)) : Component.translatable(
                        edits.get(field).equals("CIRCLE") ? "altum.shape.circle" : "altum.shape.square");
                var toggle = button(start, top, size, 18, label, () -> {
                    edits.put(field, field.flag() ? Boolean.toString(!enabled(field))
                            : edits.get(field).equals("CIRCLE") ? "SQUARE" : "CIRCLE");
                    rebuildWidgets();
                });
                toggle.active = editable(field);
                hint(toggle, help(field));
            } else {
                int pad = field.integer() ? 20 : 0;
                var box = input(start + pad, top, size - pad * 2, 18, name(field), edits.get(field),
                        field.integer() ? 6 : 256, value -> { edits.put(field, value); check(); });
                box.setTooltip(Tooltip.create(help(field)));
                box.setEditable(editable(field));
                box.active = editable(field);
                if (field.integer()) {
                    for (int step : new int[]{-1, 1}) {
                        var adjust = button(step < 0 ? start : start + size - 18, top, 18, 18,
                                text(step < 0 ? "-" : "+"), () -> {
                                    int value;
                                    try { value = Integer.parseInt(edits.get(field)); }
                                    catch (NumberFormatException invalid) { value = Integer.parseInt(field.initial()); }
                                    box.setValue(Integer.toString(Math.clamp(value + step * (hasShiftDown() ? 16 : 1),
                                            field.min, field.max)));
                                });
                        adjust.active = editable(field);
                    }
                }
            }
        }
        int third = (w + 3) / 3;
        button(x, height - 26, third - 3, 20, tr("reset_group"), () -> {
            for (var field : rows) edits.put(field, field.initial());
            rebuildWidgets();
        }).active = group == Group.CLIENT || ClientSettings.canEditHost() && draft.valid();
        button(x + third, height - 26, third - 3, 20, CommonComponents.GUI_CANCEL, this::onClose);
        apply = button(x + third * 2, height - 26, third - 3, 20, tr("apply"), this::save);
        check();
    }

    private void check() {
        problem = null;
        for (var entry : edits.entrySet()) {
            var key = entry.getKey();
            if (original.get(key).equals(entry.getValue())) continue;
            try { key.parse(entry.getValue()); }
            catch (IllegalArgumentException ex) {
                problem = key.integer() ? tr("range", name(key), key.min, key.max) : tr("bad_block");
                break;
            }
        }
        if (!draft.valid()) problem = tr("stale");
        if (apply != null) apply.active = problem == null && !original.equals(edits);
    }

    private void save() {
        check();
        if (problem != null) return;
        try {
            edits.forEach((key, value) -> {
                if (!value.equals(original.get(key))) draft.set(key, value);
            });
            draft.apply();
            onClose();
        } catch (RuntimeException error) {
            Altum.LOGGER.warn("Could not save performance settings", error);
            problem = tr("failed");
        }
    }

    @Override public void tick() {
        if (!stale && !draft.valid()) {
            stale = true;
            if (!ClientSettings.allowed() || edits.equals(original)) {
                // In particular, discard authoritative values immediately when operator rights are revoked.
                var replacement = new PerformanceScreen(parent);
                if (ClientSettings.allowed()) replacement.group = group;
                for (var key : values()) if (key.personal()) replacement.edits.put(key, edits.get(key));
                minecraft.setScreen(replacement);
            } else rebuildWidgets();
        }
    }

    @Override public void renderBackground(GuiGraphics g, int mx, int my, float tick) {
        super.renderBackground(g, mx, my, tick);
        g.drawCenteredString(font, title, width / 2, 8, TEXT);
        panel(g, x - 1, y - 1, w + 2, rows.size() * rowHeight + 2);
        for (int i = 0; i < rows.size(); i++) {
            var key = rows.get(i);
            int top = y + i * rowHeight;
            if ((i & 1) == 1) g.fill(x, top, x + w, top + rowHeight, ROW);
            int field = key == DEFERRED_CAVES_BLOCK ? Math.min(w - 103, 207) : 102;
            fit(g, name(key), x + 7, top + (rowHeight - 8) / 2, w - field - 18,
                    !editable(key) ? SUB : edits.get(key).equals(original.get(key)) ? TEXT : GOLD, mx, my);
            if (inside(mx, my, x, top, w - field - 8, rowHeight))
                setTooltipForNextRenderPass(name(key).copy().append("\n").append(help(key)));
        }
        String info = group == Group.CLIENT ? "personal" : !ClientSettings.connected() ? "local"
                : ClientSettings.allowed() ? "server" : "denied";
        fit(g, problem != null ? problem : tr(info), x, height - 40, w, problem == null ? MINT : ERROR, mx, my);
    }
}
