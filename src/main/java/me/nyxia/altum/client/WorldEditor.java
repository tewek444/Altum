package me.nyxia.altum.client;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import me.nyxia.altum.Altum;
import me.nyxia.altum.config.AltumSettings;
import me.nyxia.altum.config.GenerationDraft;
import me.nyxia.altum.config.GenerationDraft.Field;
import me.nyxia.altum.data.WorldSettingsStore;
import me.nyxia.altum.registry.ModRegistries;
import me.nyxia.altum.worldgen.BiomeCatalog;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContext;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.levelgen.WorldOptions;

/** Seed explorer and generation controls for a new world, global defaults or the next load of an existing world. */
final class WorldEditor extends EditorScreen {
    private enum Target { CREATE, DEFAULTS, ACTIVE }
    private enum Picker { NONE, GROUPS, BIOMES }
    private static final List<String> GROUPS = me.nyxia.altum.integration.SableCompat.menuGroups(
            me.nyxia.altum.integration.SableCompat.available());
    private static final int PAD = 7;

    private final Target target;
    private final ClientSettings.Draft session = new ClientSettings.Draft();
    private final AltumSettings original;
    private final GenerationDraft draft;
    private final List<Field> rows = new ArrayList<>();
    private final List<Button> choices = new ArrayList<>();
    private final List<String> results = new ArrayList<>();
    private AltumSettings valid;
    private Component problem;
    private String seedText;
    private String biomeId = "altum:plains";
    private int groupIndex = 1;
    private Picker picker = Picker.NONE;
    private String filter = "";
    private int offset, total, rowHeight, rowY, visible, controlsWidth, controlSize, bodyY, bodyHeight;
    private int mapX, mapY, mapW, mapH;
    private double centerX, centerZ;
    private int span = 8192;
    private boolean expanded, dragging;
    private EditBox gotoX, gotoZ;
    private Button gotoButton;
    private double dragX, dragY;
    private int shiftX, shiftY;
    private long redrawAt;
    private SeedPreview preview;
    private SeedPreview.Layer layer = SeedPreview.Layer.RELIEF;
    private Button apply, home, previous, next, expand;

    static WorldEditor creation(CreateWorldScreen parent, WorldCreationContext context) {
        var settings = context.worldgenLoadContext().registryOrThrow(ModRegistries.WORLD_SETTINGS)
                .getOrThrow(ModRegistries.ACTIVE_SETTINGS);
        String seed = parent.getUiState().getSeed();
        return new WorldEditor(parent, Target.CREATE, settings, seed.isBlank() ? Long.toString(context.options().seed()) : seed);
    }

    static WorldEditor defaults(Screen parent) {
        return new WorldEditor(parent, Target.DEFAULTS, WorldSettingsStore.global(), Long.toString(WorldOptions.randomSeed()));
    }

    static WorldEditor active(Screen parent) {
        return new WorldEditor(parent, Target.ACTIVE, ClientSettings.world(), Long.toString(ClientSettings.seed()));
    }

    private WorldEditor(Screen parent, Target target, AltumSettings settings, String seed) {
        super(parent, tr("title." + target.name().toLowerCase(Locale.ROOT)));
        this.target = target;
        this.original = settings;
        this.valid = settings;
        this.draft = new GenerationDraft(settings);
        this.seedText = seed;
    }

    private String group() { return GROUPS.get(groupIndex); }
    private static Component biome(String id) { return Component.translatable("biome." + id.replace(':', '.')); }
    private static Component fieldName(Field field) { return tr("field." + field.label()); }

    @Override protected void init() {
        if (preview == null) preview = new SeedPreview();
        dragging = false;
        shiftX = shiftY = 0;
        if (expanded) {
            bodyY = PAD;
            mapX = PAD;
            mapY = bodyY + 25;
            mapW = width - PAD * 2;
            mapH = height - mapY - 34;
            initTools();
            int y = height - 27;
            int box = Math.min(87, (width - 164) / 2);
            gotoX = input(PAD + 11, y, box, 20, text("X"), Integer.toString((int) Math.round(centerX)), 9, v -> checkPosition());
            gotoZ = input(PAD + 26 + box, y, box, 20, text("Z"), Integer.toString((int) Math.round(centerZ)), 9, v -> checkPosition());
            gotoButton = hint(button(PAD + box * 2 + 30, y, 56, 20, tr("go"), this::goToPosition), tr("go_help"));
            button(width - PAD - 60, y, 60, 20, CommonComponents.GUI_BACK, this::toggleMap);
            redrawAt = 1;
            return;
        }
        gotoX = gotoZ = null;
        controlsWidth = Math.clamp((int) (width * .415), Math.min(196, width - 146), 330);
        controlSize = Math.clamp(controlsWidth / 2 - 7, 77, 116);
        bodyY = 34;
        bodyHeight = height - bodyY - 47;
        mapX = PAD * 2 + controlsWidth;
        mapY = bodyY + 25;
        mapW = width - mapX - PAD;
        mapH = bodyHeight - 25;
        rowHeight = Math.clamp((bodyHeight - 30) / 7, 21, 29);

        int seedX = width >= 480 ? mapX + 34 : 43;
        int randomWidth = target == Target.ACTIVE ? 0 : width >= 450 ? 86 : 72;
        var seed = input(seedX, 7, width - seedX - PAD - randomWidth, 20, tr("seed"), seedText, 32, value -> {
            seedText = value;
            changed();
        });
        seed.setEditable(target != Target.ACTIVE);
        seed.setTooltip(Tooltip.create(tr(target == Target.ACTIVE ? "locked_seed" : "seed_help")));
        if (randomWidth > 0) button(width - PAD - randomWidth + 3, 7, randomWidth - 3, 20, tr("random"),
                () -> seed.setValue(Long.toString(WorldOptions.randomSeed())));

        int right = PAD + controlsWidth;
        previous = hint(button(PAD, bodyY, 20, 20, text("<"), () -> navigate(-1)), tr("previous"));
        next = hint(button(right - 20, bodyY, 20, 20, text(">"), () -> navigate(1)), tr("next"));
        button(PAD + 22, bodyY, controlsWidth - 44, 20,
                picker == Picker.NONE ? tr("group." + group()) : CommonComponents.GUI_BACK,
                () -> pick(picker == Picker.NONE ? Picker.GROUPS : Picker.NONE));
        rows.clear();
        choices.clear();
        rowY = bodyY + 24;
        if (picker == Picker.NONE) initFields();
        else initPicker();

        initTools();
        int unit = (width - PAD * 2 - 6) / 3;
        button(PAD, height - 27, unit, 20, tr("reset_group"), this::resetGroup).active = picker == Picker.NONE;
        button(PAD + unit + 3, height - 27, unit, 20, CommonComponents.GUI_CANCEL, this::onClose);
        apply = button(width - PAD - unit, height - 27, unit, 20,
                target == Target.ACTIVE ? tr("schedule") : tr("apply"), this::save);
        check();
        redrawAt = 1;
    }

    private void initTools() {
        int tool = mapW >= 160 ? 21 : 16;
        int expandWidth = expanded ? 0 : mapW >= 224 ? 59 : tool + 2;
        int layerWidth = mapW - 3 * (tool + 2) - expandWidth;
        hint(button(mapX, bodyY, layerWidth, 20, layerName(), () -> {
            var layers = SeedPreview.Layer.values();
            layer = layers[Math.floorMod(layer.ordinal() + (hasShiftDown() ? -1 : 1), layers.length)];
            rebuildWidgets();
        }), tr("layer_help"));
        int buttons = mapX + layerWidth + 2;
        hint(button(buttons, bodyY, tool, 20, text("-"), () -> zoom(false, .5, .5)), tr("zoom_out"));
        hint(button(buttons + tool + 2, bodyY, tool, 20, text("+"), () -> zoom(true, .5, .5)), tr("zoom_in"));
        home = hint(button(buttons + (tool + 2) * 2, bodyY, tool, 20, text("S"), () -> {
            var spawn = preview.spawn();
            centerX = spawn != null ? spawn.getX() : 0;
            centerZ = spawn != null ? spawn.getZ() : 0;
            syncPosition();
            redrawAt = 1;
        }), tr("spawn"));
        if (!expanded) {
            var name = expandWidth > 30 ? tr("expand") : text("[]");
            expand = hint(button(mapX + mapW - expandWidth + 2, bodyY, expandWidth - 2, 20, name, this::toggleMap),
                    tr("expand_help"));
        }
    }

    private void toggleMap() {
        expanded = !expanded;
        rebuildWidgets();
    }

    private static boolean coordinate(EditBox field) {
        try {
            int v = Integer.parseInt(field.getValue().strip());
            return v >= -29_900_000 && v <= 29_900_000;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    private void checkPosition() {
        gotoX.setTextColor(coordinate(gotoX) ? TEXT : ERROR);
        gotoZ.setTextColor(coordinate(gotoZ) ? TEXT : ERROR);
        gotoButton.active = coordinate(gotoX) && coordinate(gotoZ);
    }

    private void syncPosition() {
        if (!expanded) return;
        gotoX.setValue(Integer.toString((int) Math.round(centerX)));
        gotoZ.setValue(Integer.toString((int) Math.round(centerZ)));
    }

    private void goToPosition() {
        if (!gotoButton.active) return;
        centerX = Integer.parseInt(gotoX.getValue().strip());
        centerZ = Integer.parseInt(gotoZ.getValue().strip());
        setFocused(null);
        redrawAt = 1;
    }

    @Override public boolean keyPressed(int key, int scan, int mods) {
        if (expanded && (key == 257 || key == 335) && (gotoX.isFocused() || gotoZ.isFocused())) {
            goToPosition();
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override public void onClose() {
        if (expanded && (target != Target.ACTIVE || ClientSettings.hasWorld())) toggleMap();
        else super.onClose();
    }

    private void initFields() {
        rows.addAll(draft.fields(group()));
        if (group().equals("biomes")) {
            hint(button(PAD + 4, rowY, controlsWidth - 8, 19, biome(biomeId), () -> pick(Picker.BIOMES)), tr("choose_biome"));
            rowY += 22;
            rows.addAll(draft.fields(biomeId));
        }
        total = rows.size();
        visible = Math.max(1, (bodyY + bodyHeight - rowY - 1) / rowHeight);
        offset = Math.clamp(offset, 0, Math.max(0, total - visible));
        for (int i = 0; i < Math.min(total - offset, visible); i++) {
            var field = rows.get(offset + i);
            int top = rowY + i * rowHeight + (rowHeight - 18) / 2;
            int start = PAD + controlsWidth - controlSize - 7;
            boolean locked = target == Target.ACTIVE && field.path().equals("world.min_y");
            if (field.flag()) {
                boolean flag = Boolean.parseBoolean(draft.get(field));
                hint(button(start, top, controlSize, 18, yes(flag), () -> {
                    draft.put(field, Boolean.toString(!flag));
                    changed();
                    rebuildWidgets();
                }), fieldTip(field));
            } else {
                int pad = controlSize >= 96 ? 20 : 16;
                var box = input(start + pad, top, controlSize - pad * 2, 18, fieldName(field), draft.get(field), 22, value -> {
                    draft.put(field, value.replace(',', '.'));
                    changed();
                });
                box.setTooltip(Tooltip.create(locked ? tr("bounds") : fieldTip(field)));
                box.setEditable(!locked);
                box.active = !locked;
                for (int delta : new int[]{-1, 1}) {
                    int x = delta < 0 ? start : start + controlSize - pad + 2;
                    hint(button(x, top, pad - 2, 18, text(delta < 0 ? "-" : "+"),
                            () -> box.setValue(field.adjust(draft.get(field), delta * (hasShiftDown() ? 10 : 1)))),
                            tr("step")).active = !locked;
                }
            }
        }
        if (total > visible) {
            previous.setTooltip(Tooltip.create(tr("previous").copy().append(" / ").append(tr("scroll"))));
            next.setTooltip(Tooltip.create(tr("next").copy().append(" / ").append(tr("scroll"))));
        }
    }

    private Component fieldTip(Field field) {
        var message = fieldName(field).copy().append("\n").append(text(field.path()).copy().withColor(0xa6c8c0));
        if (!field.flag()) message.append("\n").append(format(field.min()) + " – " + format(field.max()));
        message.append("\n").append(tr("default_value", field.flag() ? yes(Boolean.parseBoolean(field.initial())) : field.initial()));
        if (field.group().equals("sable")) {
            boolean flag = field.flag();
            if (flag && !Boolean.parseBoolean(draft.get(field))) message.append("\n").append(tr("sable_hint")).append("\n").append(tr("sable_off_hint"));
            else if (flag) message.append("\n").append(tr("sable_hint"));
            else message.append("\n").append(tr(field.key().equals("base_pressure") ? "sable_pressure_hint" : "sable_scale_hint"));
        }
        if (field.group().startsWith("altum:") && !field.flag()) {
            boolean river = field.group().equals("altum:river") || field.group().equals("altum:frozen_river");
            message.append("\n").append(tr(river ? "river_hint" : "biome_hint"));
        }
        return message;
    }

    private static String format(double value) { return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString(); }

    private void pick(Picker next) {
        offset = 0;
        picker = next;
        filter = "";
        rebuildWidgets();
    }

    private void navigate(int direction) {
        if (picker != Picker.NONE || (hasShiftDown() && total > visible)) {
            scroll(direction * visible);
        } else {
            groupIndex = Math.floorMod(groupIndex + direction, GROUPS.size());
            offset = 0;
            rebuildWidgets();
        }
    }

    private void initPicker() {
        EditBox search = null;
        if (picker == Picker.BIOMES) {
            search = input(PAD + 4, rowY, controlsWidth - 8, 18, tr("search"), filter, 56, value -> {
                filter = value;
                offset = 0;
                match();
            });
            search.setHint(tr("search"));
            rowY += 21;
        }
        visible = Math.max(1, (bodyY + bodyHeight - rowY) / 20);
        for (int i = 0; i < visible; i++) {
            int k = i;
            choices.add(button(PAD + 4, rowY + i * 20, controlsWidth - 11, 19, text(""), () -> {
                int n = offset + k;
                if (n >= results.size()) return;
                if (picker == Picker.BIOMES) biomeId = results.get(n);
                else groupIndex = GROUPS.indexOf(results.get(n));
                pick(Picker.NONE);
            }));
        }
        match();
        if (search != null) setInitialFocus(search);
    }

    private void match() {
        results.clear();
        if (picker == Picker.BIOMES) {
            String query = filter.toLowerCase(Locale.ROOT).strip();
            for (var entry : BiomeCatalog.ENTRIES) {
                if (entry.id().contains(query) || biome(entry.id()).getString().toLowerCase(Locale.ROOT).contains(query))
                    results.add(entry.id());
            }
        } else results.addAll(GROUPS);
        total = results.size();
        offset = Math.clamp(offset, 0, Math.max(0, total - visible));
        for (int i = 0; i < choices.size(); i++) {
            var choice = choices.get(i);
            choice.visible = choice.active = i + offset < results.size();
            if (!choice.visible) continue;
            String id = results.get(offset + i);
            choice.setMessage(picker == Picker.BIOMES ? biome(id) : tr("group." + id));
            choice.setTooltip(Tooltip.create(text(id)));
        }
        previous.active = offset > 0;
        next.active = offset + visible < total;
    }

    private void scroll(int by) {
        int position = Math.clamp(offset + by, 0, Math.max(0, total - visible));
        if (offset == position) return;
        offset = position;
        if (picker != Picker.NONE) match();
        else rebuildWidgets();
    }

    private void resetGroup() {
        for (var field : rows) {
            String value = field.initial();
            if (target == Target.ACTIVE && field.path().equals("world.min_y")) value = Integer.toString(original.world().minY());
            if (target == Target.ACTIVE && field.path().equals("world.height_limit"))
                value = Integer.toString(Math.max(ClientSettings.activeLimit(), Integer.parseInt(value)));
            draft.put(field, value);
        }
        changed();
        rebuildWidgets();
    }

    private void changed() {
        preview.cancel();
        check();
        redrawAt = Util.getMillis() + 260;
    }

    private void check() {
        problem = null;
        try {
            valid = draft.build();
            if (target == Target.ACTIVE && (!session.valid() || !ClientSettings.hasWorld())) problem = tr("stale");
            else if (target == Target.ACTIVE && (valid.world().minY() != original.world().minY()
                    || valid.world().heightLimit() < ClientSettings.activeLimit())) problem = tr("bounds");
            else if (seedText.isBlank()) problem = tr("empty_seed");
        } catch (GenerationDraft.InvalidNumber ex) {
            Field field = ex.field;
            Component name = fieldName(field);
            if (field.group().startsWith("altum:")) name = biome(field.group()).copy().append(" · ").append(name);
            problem = tr(field.whole() ? "integer" : "range", name, format(field.min()), format(field.max()));
        } catch (AltumSettings.Constraint ex) {
            problem = tr("constraint." + ex.key);
        } catch (IllegalArgumentException ex) {
            String error = ex.getMessage().replace("Invalid Altum setting: ", "");
            problem = tr("invalid_field", error);
        }
        if (apply != null) apply.active = problem == null;
        if (expand != null) expand.active = problem == null;
    }

    private void save() {
        check();
        if (problem != null) return;
        try {
            switch (target) {
                case CREATE -> ((CreationSettings) parent).altum$apply(valid, seedText);
                case DEFAULTS -> {
                    if (!original.equals(valid)) {
                        if (!original.equals(WorldSettingsStore.global())) {
                            problem = tr("stale");
                            return;
                        }
                        WorldSettingsStore.saveEdits(null, valid, original);
                    }
                    onClose();
                }
                case ACTIVE -> {
                    if (!original.equals(valid)) session.saveWorld(valid);
                    onClose();
                }
            }
        } catch (IOException | RuntimeException error) {
            Altum.LOGGER.error("Could not apply generation settings", error);
            problem = tr("failed");
        }
    }

    @Override public void tick() {
        if (target == Target.ACTIVE) {
            if (!ClientSettings.hasWorld()) { onClose(); return; }
            if (!session.valid() && apply.active) check();
        }
        if (problem == null && !dragging && redrawAt > 0 && Util.getMillis() >= redrawAt) {
            redrawAt = 0;
            long seed = WorldOptions.parseSeed(seedText).orElse(0);
            preview.update(seed, valid, centerX, centerZ, span, mapW, mapH, layer, expanded);
        }
        home.active = preview.spawn() != null;
    }

    private Component layerName() {
        return tr("layer." + layer.name().toLowerCase(Locale.ROOT));
    }

    private void zoom(boolean closer, double u, double v) {
        int next = Math.clamp(closer ? span / 2 : span * 2, 128, 65536);
        centerX += (u - .5) * (span - next);
        centerZ += (v - .5) * (span - next) * mapH / mapW;
        span = next;
        clampCenter();
    }

    private void clampCenter() {
        centerX = Math.clamp(centerX, -29_900_000, 29_900_000);
        centerZ = Math.clamp(centerZ, -29_900_000, 29_900_000);
        syncPosition();
        redrawAt = Util.getMillis() + 85;
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (vertical == 0) return super.mouseScrolled(x, y, horizontal, vertical);
        if (inside(x, y, mapX, mapY, mapW, mapH)) {
            zoom(vertical > 0, (x - mapX) / mapW, (y - mapY) / mapH);
            return true;
        }
        if (!expanded && inside(x, y, PAD, bodyY, controlsWidth, bodyHeight)) {
            scroll(vertical > 0 ? -1 : 1);
            return true;
        }
        return super.mouseScrolled(x, y, horizontal, vertical);
    }

    @Override public boolean mouseClicked(double x, double y, int button) {
        if (inside(x, y, mapX, mapY, mapW, mapH)) {
            setFocused(null);
            if (button == 1 && problem == null && redrawAt == 0) {
                var point = preview.at((x - mapX) / mapW, (y - mapY) / mapH);
                if (point != null) {
                    expanded = false;
                    biomeId = BiomeCatalog.get(point.biome()).id();
                    groupIndex = GROUPS.indexOf("biomes");
                    pick(Picker.NONE);
                }
            } else if (button == 0) {
                dragging = true;
                dragX = x;
                dragY = y;
            }
            return true;
        }
        return super.mouseClicked(x, y, button);
    }

    @Override public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (dragging && button == 0) {
            shiftX = (int) Math.round(x - dragX);
            shiftY = (int) Math.round(y - dragY);
            return true;
        }
        return super.mouseDragged(x, y, button, dx, dy);
    }

    @Override public boolean mouseReleased(double x, double y, int button) {
        if (dragging && button == 0) {
            dragging = false;
            centerX -= shiftX * (double) span / mapW;
            centerZ -= shiftY * (double) span / mapW;
            shiftX = shiftY = 0;
            clampCenter();
            return true;
        }
        return super.mouseReleased(x, y, button);
    }

    @Override public void renderBackground(GuiGraphics g, int mx, int my, float tick) {
        super.renderBackground(g, mx, my, tick);
        if (expanded) {
            drawMap(g, mx, my);
            g.drawString(font, "X", PAD, height - 21, MINT, false);
            g.drawString(font, "Z", gotoZ.getX() - 10, height - 21, MINT, false);
            int start = gotoButton.getX() + gotoButton.getWidth() + 8;
            int space = width - PAD - 67 - start;
            if (space > 70) fit(g, tr("seed").copy().append(" " + seedText), start, height - 21, space, SUB, mx, my);
            return;
        }
        if (width >= 480) fit(g, title, PAD + 1, 13, controlsWidth, TEXT, mx, my);
        g.drawString(font, tr("seed"), width >= 480 ? mapX : PAD, 13, MINT, false);
        int right = PAD + controlsWidth;
        panel(g, PAD, bodyY + 23, controlsWidth, bodyHeight - 23);
        if (picker == Picker.NONE) {
            for (int i = 0; i < Math.min(visible, total - offset); i++) {
                int top = rowY + i * rowHeight;
                var field = rows.get(i + offset);
                if ((i & 1) == 1) g.fill(PAD + 1, top, right - 1, top + rowHeight, ROW);
                int color = draft.get(field).equals(field.initial()) ? TEXT : GOLD;
                fit(g, fieldName(field), PAD + 6, top + (rowHeight - 8) / 2, controlsWidth - controlSize - 16, color, mx, my);
                if (inside(mx, my, PAD, top, controlsWidth - controlSize - 9, rowHeight))
                    setTooltipForNextRenderPass(fieldTip(field));
            }
        } else if (results.isEmpty()) fit(g, tr("none"), PAD + 6, rowY + 5, controlsWidth - 12, SUB, mx, my);
        if (total > visible) {
            int area = bodyY + bodyHeight - 2 - rowY;
            int start = rowY + area * offset / total;
            g.fill(right - 4, start, right - 2, start + Math.max(3, area * visible / total), MINT);
        }
        drawMap(g, mx, my);
        String scope = target == Target.CREATE ? "create_help" : target == Target.DEFAULTS ? "defaults_help" : "restart";
        if (problem != null) fit(g, problem, PAD, height - 40, width - 2 * PAD, ERROR, mx, my);
        else if (preview.failed()) fit(g, tr("map_failed"), PAD, height - 40, width - 2 * PAD, ERROR, mx, my);
        else fit(g, tr(scope), PAD, height - 40, width - 2 * PAD, target == Target.ACTIVE ? GOLD : SUB, mx, my);
    }

    private void drawMap(GuiGraphics g, int mx, int my) {
        int right = mapX + mapW, bottom = mapY + mapH;
        panel(g, mapX - 1, mapY - 1, mapW + 2, mapH + 2);
        g.enableScissor(mapX, mapY, right, bottom);
        preview.draw(g, mapX + shiftX, mapY + shiftY, mapW, mapH);
        if (problem != null) g.fill(mapX, mapY, right, bottom, 0x9b0c1a21);
        var spawn = preview.spawn();
        if (expanded && !dragging) {
            int cx = mapX + mapW / 2, cy = mapY + mapH / 2;
            g.fill(cx - 4, cy, cx + 5, cy + 1, 0xcbffffff);
            g.fill(cx, cy - 4, cx + 1, cy + 5, 0xcbffffff);
        }
        if (spawn != null && redrawAt == 0) {
            int sx = mapX + mapW / 2 + (int) Math.round((spawn.getX() - centerX) * mapW / span) + shiftX;
            int sy = mapY + mapH / 2 + (int) Math.round((spawn.getZ() - centerZ) * mapW / span) + shiftY;
            g.fill(sx - 5, sy - 1, sx + 6, sy + 2, 0xff352812);
            g.fill(sx - 1, sy - 5, sx + 2, sy + 6, 0xff352812);
            g.fill(sx - 4, sy, sx + 5, sy + 1, GOLD);
            g.fill(sx, sy - 4, sx + 1, sy + 5, GOLD);
        }
        g.fill(mapX + 4, mapY + 4, mapX + 10 + font.width(Integer.toString(span)), mapY + 17, 0xba07151b);
        g.drawString(font, Integer.toString(span), mapX + 7, mapY + 7, TEXT, false);
        g.fill(right - 18, mapY + 4, right - 4, mapY + 17, 0xba07151b);
        g.drawString(font, "N", right - 14, mapY + 7, TEXT, false);
        if (preview.busy() || redrawAt > 0 && problem == null) {
            int start = (int) ((Util.getMillis() / 4) % (mapW + 50)) - 50;
            g.fill(mapX + start, mapY, mapX + start + 50, mapY + 2, MINT);
        }
        if (mapW >= 226 && problem == null && (layer == SeedPreview.Layer.HEIGHT ||
                layer == SeedPreview.Layer.TEMPERATURE || layer == SeedPreview.Layer.HUMIDITY)) drawLegend(g);
        boolean over = inside(mx, my, mapX, mapY, mapW, mapH);
        var point = !over || dragging || redrawAt > 0 || problem != null ? null : preview.at((mx - mapX) / (double) mapW, (my - mapY) / (double) mapH);
        boolean twoLines = point != null && mapW < 246;
        int infoY = bottom - (twoLines ? 26 : 15);
        g.fill(mapX, infoY, right, bottom, 0xd009151c);
        if (point == null) {
            Component status = problem != null ? problem : preview.failed() ? tr("map_failed")
                    : preview.busy() || redrawAt > 0 ? tr("sampling")
                    : tr(mapW < 250 ? "map_compact" : "map_help");
            fit(g, status, mapX + 5, infoY + 4, mapW - 10, TEXT, mx, my);
        } else {
            var name = biome(BiomeCatalog.get(point.biome()).id());
            int altitude = (int) Math.floor(point.y());
            String coords = point.x() + "  " + altitude + "  " + point.z();
            if (layer == SeedPreview.Layer.HUMIDITY || layer == SeedPreview.Layer.TEMPERATURE) {
                coords += "  " + String.format(Locale.ROOT, "%.2f",
                        layer == SeedPreview.Layer.HUMIDITY ? point.humidity() : point.temperature());
            }
            int space = twoLines ? mapW - 10 : mapW - 15 - font.width(coords);
            fit(g, name, mapX + 5, infoY + 4, space, TEXT, mx, my);
            g.drawString(font, coords, twoLines ? mapX + 5 : right - 5 - font.width(coords), bottom - 11, MINT, false);
        }
        g.disableScissor();
        if (inside(mx, my, mapX, mapY, 42, 19)) setTooltipForNextRenderPass(tr("span", span));
    }

    private void drawLegend(GuiGraphics g) {
        String low, high;
        if (layer == SeedPreview.Layer.HEIGHT) {
            low = Integer.toString(valid.world().seaLevel() - valid.usableDepth(valid.oceans().maxDepth()));
            high = Integer.toString(valid.world().height());
        } else {
            boolean heat = layer == SeedPreview.Layer.TEMPERATURE;
            low = tr(heat ? "cold" : "dry").getString();
            high = tr(heat ? "hot" : "wet").getString();
        }
        int cx = mapX + mapW / 2;
        int left = cx - 36 - font.width(low);
        g.fill(left - 4, mapY + 4, cx + 40 + font.width(high), mapY + 17, 0xd009151c);
        g.drawString(font, low, left, mapY + 7, TEXT, false);
        g.drawString(font, high, cx + 36, mapY + 7, TEXT, false);
        for (int i = 0; i < 64; i++) {
            g.fill(cx - 32 + i, mapY + 8, cx - 31 + i, mapY + 13, SeedPreview.scaleColor(layer, valid, i / 63.0));
        }
    }

    @Override public void removed() {
        if (preview != null) preview.close();
        preview = null;
    }
}
