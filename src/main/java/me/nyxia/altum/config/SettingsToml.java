package me.nyxia.altum.config;

import com.electronwill.nightconfig.core.UnmodifiableConfig;
import com.electronwill.nightconfig.toml.TomlParser;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/** Reads and writes the human-editable TOML form of {@link AltumSettings}. Missing keys keep their defaults. */
public final class SettingsToml {
    private SettingsToml() {}

    static final Map<String, List<String>> KNOWN = Map.ofEntries(
            Map.entry("world", List.of("min_y", "height", "height_limit", "sea_level")),
            Map.entry("biomes", List.of("global_size_multiplier", "overrides")),
            Map.entry("rivers", List.of("enabled", "min_width", "max_width", "width_variation", "depth_scales_with_width",
                    "connected_river_networks", "allow_mountain_gorges", "mountain_tunnels", "frequency")),
            Map.entry("lakes", List.of("enabled", "min_radius", "max_radius", "max_depth", "depth_scales_with_size",
                    "generate_islands", "connect_to_rivers")),
            Map.entry("oceans", List.of("enabled", "coverage", "underwater_mountains", "ocean_trenches", "max_depth", "generate_islands")),
            Map.entry("archipelagos", List.of("enabled", "min_island_radius", "max_island_radius")),
            Map.entry("compatibility", List.of("terrain_blending", "blending_distance")),
            Map.entry("sable", List.of("enabled", "base_pressure", "scale_height")),
            Map.entry("terrain", List.of("mountains", "relief", "snow_line", "roughness", "valley_width", "plateaus", "biome_shapes")),
            Map.entry("climate", List.of("rain_shadow", "coastal_moisture", "latitude", "biome_edge")),
            Map.entry("meta", List.of("generator_version", "note")));

    /** Parses TOML. Unknown keys are reported through {@code warnings}; type errors throw. */
    public static AltumSettings parse(String text, Consumer<String> warnings) {
        UnmodifiableConfig c = new TomlParser().parse(new StringReader(text));
        for (var entry : c.valueMap().entrySet()) {
            var known = KNOWN.get(entry.getKey());
            if (known == null) {
                warnings.accept("unknown section [" + entry.getKey() + "]");
            } else if (entry.getValue() instanceof UnmodifiableConfig section) {
                for (String key : section.valueMap().keySet()) {
                    if (!known.contains(key)) warnings.accept("unknown key " + entry.getKey() + "." + key);
                }
            }
        }
        var d = AltumSettings.DEFAULT;
        var world = new AltumSettings.World(
                integer(c, "world.min_y", d.world().minY()),
                integer(c, "world.height", d.world().height()),
                integer(c, "world.height_limit", d.world().heightLimit()),
                integer(c, "world.sea_level", d.world().seaLevel()));
        Map<String, AltumSettings.BiomeOverride> overrides = new LinkedHashMap<>();
        Object raw = c.get(List.of("biomes", "overrides"));
        if (raw instanceof UnmodifiableConfig table) {
            for (var entry : table.valueMap().entrySet()) {
                if (!(entry.getValue() instanceof UnmodifiableConfig o)) {
                    throw new IllegalArgumentException("biomes.overrides." + entry.getKey() + " must be a table");
                }
                for (String key : o.valueMap().keySet()) {
                    if (!Set.of("enabled", "size", "weight").contains(key)) {
                        warnings.accept("unknown key biomes.overrides." + entry.getKey() + "." + key);
                    }
                }
                String id = entry.getKey().contains(":") ? entry.getKey() : "altum:" + entry.getKey();
                overrides.put(id.toLowerCase(Locale.ROOT), new AltumSettings.BiomeOverride(
                        Optional.ofNullable(o.<Object>get("enabled")).map(v -> bool(v, id + ".enabled")),
                        Optional.ofNullable(o.<Object>get("size")).map(v -> number(v, id + ".size").doubleValue()),
                        Optional.ofNullable(o.<Object>get("weight")).map(v -> integer(v, id + ".weight"))));
            }
        }
        var biomes = new AltumSettings.Biomes(decimal(c, "biomes.global_size_multiplier", d.biomes().globalSizeMultiplier()), overrides);
        var r = d.rivers();
        var rivers = new AltumSettings.Rivers(flag(c, "rivers.enabled", r.enabled()),
                integer(c, "rivers.min_width", r.minWidth()), integer(c, "rivers.max_width", r.maxWidth()),
                decimal(c, "rivers.width_variation", r.widthVariation()),
                flag(c, "rivers.depth_scales_with_width", r.depthScalesWithWidth()),
                flag(c, "rivers.connected_river_networks", r.connectedNetworks()),
                flag(c, "rivers.allow_mountain_gorges", r.allowMountainGorges()),
                flag(c, "rivers.mountain_tunnels", r.mountainTunnels()), decimal(c, "rivers.frequency", r.frequency()));
        var l = d.lakes();
        var lakes = new AltumSettings.Lakes(flag(c, "lakes.enabled", l.enabled()),
                integer(c, "lakes.min_radius", l.minRadius()), integer(c, "lakes.max_radius", l.maxRadius()),
                integer(c, "lakes.max_depth", l.maxDepth()), flag(c, "lakes.depth_scales_with_size", l.depthScalesWithSize()),
                flag(c, "lakes.generate_islands", l.generateIslands()), flag(c, "lakes.connect_to_rivers", l.connectToRivers()));
        var o = d.oceans();
        var oceans = new AltumSettings.Oceans(flag(c, "oceans.enabled", o.enabled()),
                decimal(c, "oceans.coverage", o.coverage()), flag(c, "oceans.underwater_mountains", o.underwaterMountains()),
                flag(c, "oceans.ocean_trenches", o.trenches()), integer(c, "oceans.max_depth", o.maxDepth()),
                flag(c, "oceans.generate_islands", o.generateIslands()));
        var a = d.archipelagos();
        var archipelagos = new AltumSettings.Archipelagos(flag(c, "archipelagos.enabled", a.enabled()),
                integer(c, "archipelagos.min_island_radius", a.minIslandRadius()),
                integer(c, "archipelagos.max_island_radius", a.maxIslandRadius()));
        var cp = d.compatibility();
        var compatibility = new AltumSettings.Compatibility(flag(c, "compatibility.terrain_blending", cp.terrainBlending()),
                integer(c, "compatibility.blending_distance", cp.blendingDistance()));
        var td = d.terrain();
        var terrain = new AltumSettings.Terrain(decimal(c, "terrain.mountains", td.mountains()), decimal(c, "terrain.relief", td.relief()),
                integer(c, "terrain.snow_line", td.snowLine()), decimal(c, "terrain.roughness", td.roughness()),
                decimal(c, "terrain.valley_width", td.valleyWidth()), decimal(c, "terrain.plateaus", td.plateaus()),
                decimal(c, "terrain.biome_shapes", td.biomeShapes()));
        var cl = d.climate();
        var climate = new AltumSettings.Climate(decimal(c, "climate.rain_shadow", cl.rainShadow()),
                decimal(c, "climate.coastal_moisture", cl.coastalMoisture()), decimal(c, "climate.latitude", cl.latitude()),
                decimal(c, "climate.biome_edge", cl.biomeEdge()));
        var sd = d.sable();
        var sable = new AltumSettings.Sable(flag(c, "sable.enabled", sd.enabled()),
                decimal(c, "sable.base_pressure", sd.basePressure()), integer(c, "sable.scale_height", sd.scaleHeight()));
        return new AltumSettings(world, biomes, rivers, lakes, oceans, archipelagos, compatibility, terrain, climate, sable).validate();
    }

    /** Generator version recorded in a snapshot, or -1 when absent. */
    public static int generatorVersion(String text) {
        Object value = new TomlParser().parse(new StringReader(text)).get("meta.generator_version");
        return value instanceof Number n ? n.intValue() : -1;
    }

    private static Number number(Object value, String path) {
        if (value instanceof Number n) return n;
        throw new IllegalArgumentException(path + " must be a number (got " + value + ")");
    }

    private static boolean bool(Object value, String path) {
        if (value instanceof Boolean b) return b;
        throw new IllegalArgumentException(path + " must be true or false (got " + value + ")");
    }

    private static int integer(UnmodifiableConfig c, String path, int fallback) {
        Object value = c.get(path);
        return value == null ? fallback : integer(value, path);
    }

    private static int integer(Object value, String path) {
        double d = number(value, path).doubleValue();
        if (d != Math.rint(d) || d < Integer.MIN_VALUE || d > Integer.MAX_VALUE)
            throw new IllegalArgumentException(path + " must be a whole number within 32-bit range");
        return (int) d;
    }

    private static double decimal(UnmodifiableConfig c, String path, double fallback) {
        Object value = c.get(path);
        return value == null ? fallback : number(value, path).doubleValue();
    }

    private static boolean flag(UnmodifiableConfig c, String path, boolean fallback) {
        Object value = c.get(path);
        return value == null ? fallback : bool(value, path);
    }

    /** Full commented file. {@code snapshotNote} adds the snapshot header used inside world saves. */
    public static String write(AltumSettings s, boolean snapshot) {
        var b = new StringBuilder();
        b.append("# ==========================================\n# ALTUM\n# World Generation Configuration\n# ==========================================\n");
        if (snapshot) {
            b.append("#\n# СНИМОК НАСТРОЕК ЭТОГО МИРА.\n");
            b.append("# Мир использует только этот файл; глобальный config/altum.toml на него не влияет.\n");
            b.append("# Изменение значений здесь — явное обновление генерации: уже созданные чанки не меняются,\n");
            b.append("# новые чанки сглаживаются с ними (раздел [compatibility]).\n");
            b.append("# min_y менять нельзя, height_limit можно только увеличивать: иначе мир не загрузится (защита построек).\n");
            b.append("\n[meta]\ngenerator_version = ").append(AltumSettings.GENERATOR_VERSION).append('\n');
        }
        var w = s.world();
        b.append("""


                # ==========================================
                # 1. WORLD SETTINGS
                # ==========================================

                [world]

                # Минимальная высота мира
                # Должна быть кратна 16
                min_y = %d

                # Верхняя Y-граница, до которой генератор может создавать местность
                # Это координата, а не число блоков: при min_y = -64 и height = 448
                # вертикальный диапазон генерации составляет 512 блоков.
                # Должна быть кратна 16
                height = %d

                # Верхняя граница, до которой игрок может строить (исключительная; последний блок — height_limit - 1).
                # Должна быть кратна 16, не меньше height и не больше 2032 (предел Minecraft).
                height_limit = %d

                # Уровень моря
                sea_level = %d


                # ==========================================
                # 2. BIOME SETTINGS
                # ==========================================

                [biomes]

                # Глобальный множитель площади биомов
                # Диапазон: 0.1 - 100.0
                global_size_multiplier = %s


                # Индивидуальные настройки биомов
                #
                # Пример:
                #
                # [biomes.overrides."altum:plains"]
                # enabled = true
                # size = 1.0
                # weight = 40
                #
                # size   - множитель пространственного масштаба областей биома (0.1 - 10);
                #          границы зависят и от климата, а ширина русла задаётся в разделе rivers
                # weight - относительный вес при выборе среди биомов, подходящих по климату и рельефу
                # weight не задаёт минимальное расстояние между областями биома
                # Список ID и значения по умолчанию: README.md мода.
                """.formatted(w.minY(), w.height(), w.heightLimit(), w.seaLevel(), num(s.biomes().globalSizeMultiplier())));
        for (var entry : s.biomes().overrides().entrySet()) {
            b.append("\n[biomes.overrides.\"").append(entry.getKey()).append("\"]\n");
            entry.getValue().enabled().ifPresent(v -> b.append("enabled = ").append(v).append('\n'));
            entry.getValue().size().ifPresent(v -> b.append("size = ").append(num(v)).append('\n'));
            entry.getValue().weight().ifPresent(v -> b.append("weight = ").append(v).append('\n'));
        }
        var r = s.rivers();
        var l = s.lakes();
        var o = s.oceans();
        var a = s.archipelagos();
        var c = s.compatibility();
        b.append("""


                # ==========================================
                # 3. RIVER GENERATION
                # ==========================================

                [rivers]

                # Генерация рек
                enabled = %s

                # Минимальная ширина реки (блоки)
                min_width = %d

                # Максимальная ширина реки (блоки)
                max_width = %d

                # Максимальное относительное колебание
                # ширины одной реки (0.0 - 1.0)
                width_variation = %s

                # Глубина зависит от ширины реки
                depth_scales_with_width = %s

                # Формировать связанные речные системы (притоки впадают в более крупные реки)
                connected_river_networks = %s

                # Возможность прорезать горные массивы (ущелья); false — широкие долины в обход вершин
                allow_mountain_gorges = %s

                # Часть рек проходит сквозь горы тоннелем (обычным, светящимся или с голубыми светлячками),
                # а не ущельем; работает вместе с allow_mountain_gorges
                mountain_tunnels = %s

                # Как часто встречаются реки: меньше — реже, больше — чаще (0.2 - 3.0).
                # В жарком сухом климате рек всегда меньше.
                frequency = %s


                # ==========================================
                # 4. LAKE GENERATION
                # ==========================================

                [lakes]

                # Генерация озёр
                enabled = %s

                # Минимальный радиус озера
                min_radius = %d

                # Максимальный радиус озера
                max_radius = %d

                # Максимальная глубина
                max_depth = %d

                # Глубина зависит от размера озера
                depth_scales_with_size = %s

                # Генерация островов внутри озёр
                generate_islands = %s

                # Связь озёр с речными системами
                connect_to_rivers = %s


                # ==========================================
                # 5. OCEAN GENERATION
                # ==========================================

                [oceans]

                # Генерация океанов
                enabled = %s

                # Целевая доля океанов (0.0 - 0.95): доля площади, занятой океаническими биомами
                coverage = %s

                # Генерация подводных гор и хребтов
                underwater_mountains = %s

                # Генерация глубоководных впадин
                ocean_trenches = %s

                # Максимальная глубина океана
                max_depth = %d

                # Генерация островов
                generate_islands = %s


                # ==========================================
                # 6. ARCHIPELAGOS
                # ==========================================

                [archipelagos]

                # Генерация архипелагов
                enabled = %s

                # Примерный радиус островов
                min_island_radius = %d
                max_island_radius = %d


                # ==========================================
                # 7. COMPATIBILITY
                # ==========================================

                [compatibility]

                # Плавный переход между старой
                # и новой генерацией
                terrain_blending = %s

                # Дистанция сглаживания (блоки)
                blending_distance = %d
                """.formatted(r.enabled(), r.minWidth(), r.maxWidth(), num(r.widthVariation()), r.depthScalesWithWidth(),
                r.connectedNetworks(), r.allowMountainGorges(), r.mountainTunnels(), num(r.frequency()),
                l.enabled(), l.minRadius(), l.maxRadius(), l.maxDepth(), l.depthScalesWithSize(), l.generateIslands(), l.connectToRivers(),
                o.enabled(), num(o.coverage()), o.underwaterMountains(), o.trenches(), o.maxDepth(), o.generateIslands(),
                a.enabled(), a.minIslandRadius(), a.maxIslandRadius(),
                c.terrainBlending(), c.blendingDistance()));
        var tr = s.terrain();
        b.append("""


                # ==========================================
                # 8. TERRAIN
                # ==========================================

                [terrain]

                # Сколько гор: меньше — реже и уже горные хребты, 0 — почти без гор (0.0 - 2.0)
                mountains = %s

                # Перепады высот: насколько высоко поднимаются нагорья, плато и холмы над морем.
                # Меньше — больше равнин и пологих холмов (0.2 - 2.0)
                relief = %s

                # Снеговая линия: высота (Y), с которой горы умеренного климата становятся снежными.
                # В холодном климате снег ниже, в жарком выше.
                snow_line = %d

                # Неровность: насколько изрезаны холмы и склоны (овраги, отроги, гребни).
                # 0 — гладкие пологие холмы, 2 — очень изрезанная местность (0.0 - 2.0)
                roughness = %s

                # Ширина долин рек: насколько полого земля спускается к рекам.
                # Больше — шире и положе долины, меньше — круче склоны (0.5 - 3.0)
                valley_width = %s

                # Плато: доля ступенчатых столовых земель с обрывами между уровнями.
                # 0 — без плато (0.0 - 1.0)
                plateaus = %s

                # Формы биомов: насколько биомы сами меняют землю (дюны пустынь, террасы бесплодных земель).
                # 0 — рельеф не зависит от биомов (0.0 - 1.0)
                biome_shapes = %s
                """.formatted(num(tr.mountains()), num(tr.relief()), tr.snowLine(), num(tr.roughness()),
                num(tr.valleyWidth()), num(tr.plateaus()), num(tr.biomeShapes())));
        var cm = s.climate();
        b.append("""


                # ==========================================
                # 9. CLIMATE
                # ==========================================

                [climate]

                # Влияние высоты и ветра на влажность (0.0 - 1.0).
                # На наветренном склоне влажнее, за хребтом суше.
                # 0 отключает высотное иссушение и дождевую тень.
                rain_shadow = %s

                # Прибрежное увлажнение: море делает прибрежную сушу влажнее (0.0 - 1.0).
                # Эффект силён у берега и сходит на нет вглубь материка и с высотой.
                # 0 — побережье не влажнее остальной суши.
                coastal_moisture = %s

                # Широтные пояса: тёплый «экватор» и холодные «полюса» вдоль оси Z (0.0 - 1.0).
                # Добавляет к шумовому климату плавную полосу тепла/холода с периодом ~90 км;
                # 0 — климат только из шума, как в старых мирах.
                latitude = %s

                # Изрезанность границ биомов (0.0 - 2.0): шум сдвигает границы климатических
                # областей пальцами и бахромой в несколько сотен блоков, биомы перемежаются.
                # 0 — гладкие границы, как в старых мирах.
                biome_edge = %s
                """.formatted(num(cm.rainShadow()), num(cm.coastalMoisture()), num(cm.latitude()), num(cm.biomeEdge())));
        var sb = s.sable();
        b.append("""


                # ==========================================
                # 10. SABLE COMPATIBILITY
                # ==========================================

                [sable]

                # Переопределять давление воздуха Sable под высоты этого мира (нужен мод Sable).
                # Sable строит кривую давления от уровня моря 63, поэтому в поднятом мире Altum
                # считает низины большой высотой. Мод кладёт в сохранение датапак с кривой от нашего
                # уровня моря; другие миры и измерения не меняются.
                enabled = %s

                # Давление на уровне моря (как в Sable по умолчанию — 1.0). Диапазон: 0.1 - 4.0
                base_pressure = %s

                # Высота шкалы давления в блоках: через сколько блоков вверх давление падает в e раз.
                # Как у Sable по умолчанию — 250 (падение в 2 раза примерно каждые 173 блока). Диапазон: 50 - 2000
                scale_height = %d
                """.formatted(sb.enabled(), num(sb.basePressure()), sb.scaleHeight()));
        return b.toString();
    }

    private static String num(double value) {
        // Preserve small values such as 1.0E-4 through an editor/snapshot round trip.
        return Double.toString(value);
    }

    /** Collects warnings into a list (handy for tests). */
    public static List<String> warningsOf(String text) {
        var warnings = new ArrayList<String>();
        parse(text, warnings::add);
        return warnings;
    }
}
