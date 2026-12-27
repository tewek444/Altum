"""Writes BLOCKS.md: every block and item of the mod, how it is obtained and what it is crafted from and into.

Everything comes from the generated data (run `gradlew runData` first): recipes, loot tables, item tags, data maps and
the Russian names; vanilla names come from the Minecraft assets (pass the assets folder with indexes/ and objects/).

Usage: python tools/blocks_list.py <assets dir> [output .md]   (assets: e.g. ~/.gradle/caches/neoformruntime/assets)
"""
import json
import os
import re
import sys
from collections import defaultdict

ROOT = os.path.join(os.path.dirname(__file__), "..")
GEN = os.path.join(ROOT, "src", "generated", "resources")
SRC = os.path.join(ROOT, "src", "main", "java", "me", "nyxia", "altum")


def load(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)


ru = load(os.path.join(GEN, "assets", "altum", "lang", "ru_ru.json"))
assets = sys.argv[1]
index = load(os.path.join(assets, "indexes", "17.json"))["objects"]
h = index["minecraft/lang/ru_ru.json"]["hash"]
vanilla_ru = load(os.path.join(assets, "objects", h[:2], h))


def name(item_id):
    ns, path = item_id.split(":")
    if ns == "altum":
        return ru.get("block.altum." + path) or ru.get("item.altum." + path) or path
    return vanilla_ru.get("block.minecraft." + path) or vanilla_ru.get("item.minecraft." + path) or path


TAG_NAMES = {
    "altum:willow_logs": "любое ивовое бревно или древесина",
    "minecraft:coals": "уголь или древесный уголь",
}


def ingredient(ing):
    if isinstance(ing, list):
        return " / ".join(ingredient(i) for i in ing)
    if "item" in ing:
        return name(ing["item"])
    if ing.get("type") == "neoforge:components":
        return "бутылочка воды" if "water" in json.dumps(ing) else name(ing["items"] if isinstance(ing["items"], str) else ing["items"][0])
    return TAG_NAMES.get(ing["tag"], "#" + ing["tag"])


def ingredient_items(ing):
    if isinstance(ing, list):
        return [i for x in ing for i in ingredient_items(x)]
    if "item" in ing:
        return [ing["item"]]
    if ing.get("type") == "neoforge:components":
        return []
    return list(tag_items(ing["tag"]))


def tag_items(tag, seen=None):
    ns, path = tag.split(":")
    file = os.path.join(GEN, "data", ns, "tags", "item", path + ".json")
    if not os.path.exists(file):
        return []
    out = []
    for v in load(file)["values"]:
        v = v if isinstance(v, str) else v["id"]
        out.extend(tag_items(v[1:]) if v.startswith("#") else [v])
    return out


# ---------------------------------------------------------------------------------------------------- recipes

KIND = {
    "minecraft:crafting_shaped": "верстак", "minecraft:crafting_shapeless": "верстак",
    "minecraft:smelting": "печь", "minecraft:blasting": "плавильная печь", "minecraft:smoking": "коптильня",
    "minecraft:campfire_cooking": "костёр", "minecraft:stonecutting": "камнерез",
    "altum:drying": "сушка в плетёной корзине",
}

made_by = defaultdict(list)   # item -> how it is made
used_in = defaultdict(list)   # item -> what it makes

for file in sorted(os.listdir(os.path.join(GEN, "data", "altum", "recipe"))):
    r = load(os.path.join(GEN, "data", "altum", "recipe", file))
    t = r["type"]
    result = r["result"]["id"]
    count = r["result"].get("count", 1)
    out = name(result) + (f" ×{count}" if count > 1 else "")
    if t == "minecraft:crafting_shaped":
        counts = defaultdict(int)
        for row in r["pattern"]:
            for ch in row:
                if ch != " ":
                    counts[ch] += 1
        parts = [f"{ingredient(r['key'][ch])} ×{n}" if n > 1 else ingredient(r["key"][ch]) for ch, n in counts.items()]
        inputs = [i for ch in counts for i in ingredient_items(r["key"][ch])]
        how = " + ".join(parts) + " (по форме)"
    elif t == "minecraft:crafting_shapeless":
        counts = defaultdict(int)
        for ing in r["ingredients"]:
            counts[ingredient(ing)] += 1
        parts = [f"{k} ×{n}" if n > 1 else k for k, n in counts.items()]
        inputs = [i for ing in r["ingredients"] for i in ingredient_items(ing)]
        how = " + ".join(parts)
    else:
        ing = r["ingredient"]
        inputs = ingredient_items(ing)
        how = ingredient(ing) if len(inputs) < 4 else "любая из руд этого вида в наших породах"
        if t == "altum:drying":
            how += f" ({r.get('time', 2400) // 20} с)"
    station = KIND.get(t, t)
    if result.startswith("altum:"):
        made_by[result].append(f"{station}: {how}" + (f" → ×{count}" if count > 1 else ""))
    for i in set(inputs):
        if i.startswith("altum:"):
            used_in[i].append(f"{out} ({station})")

# Vanilla recipes that take our blocks through the tags they are in.
TAG_USES = {
    "minecraft:planks": "как любые доски: палки, верстак, сундук, бочка, деревянные инструменты и т.д.",
    "minecraft:logs_that_burn": "древесный уголь в печи; как топливо",
    "minecraft:wooden_slabs": "как деревянные плиты: бочка, датчик дневного света",
    "minecraft:leaves": "как листва (компостер)",
    "minecraft:saplings": "как саженец (компостер)",
    "minecraft:boats": "как лодка",
    "minecraft:stone_tool_materials": "как камень: каменные инструменты, печь, каменные плиты для рецептов",
}
tags_of = defaultdict(list)
for tag, use in TAG_USES.items():
    for i in tag_items(tag):
        tags_of[i].append(use)

made_by["altum:unexplored_rock"].append("только командой /give; генератор заполняет им ещё не сгенерированную глубину")
made_by["altum:willow_bark"].append("обтёсывание ивового бревна или древесины топором")
used_in["altum:wicker_basket"].append("сушит свежий камыш, рогоз и водную траву (клик растением по корзине, до 4 штук; "
                                         "пустой рукой — достать)")
fuel = {k: v["burn_time"] for k, v in load(os.path.join(GEN, "data", "neoforge", "data_maps", "item", "furnace_fuels.json"))["values"].items()}
compost = {k: v["chance"] for k, v in load(os.path.join(GEN, "data", "neoforge", "data_maps", "item", "compostables.json"))["values"].items()}


# ---------------------------------------------------------------------------------------------------- drops

def drops(item_id):
    path = item_id.split(":")[1]
    file = os.path.join(GEN, "data", "altum", "loot_table", "blocks", path + ".json")
    if not os.path.exists(file):
        return "—" if item_id in ITEMS_ONLY else "ничего (не ломается)"
    text = json.dumps(load(file))
    produced = sorted(set(re.findall(r'"name": "([a-z_]+:[a-z_]+)"', text)) - {item_id})
    silk = "silk_touch" in text
    shears = "minecraft:shears" in text
    if not produced:
        if shears:
            return "только ножницами"
        if silk:
            return "только с шёлковым касанием"
        return "сам блок"
    others = ", ".join(name(p) for p in produced)
    if path == "willow_leaves":
        return f"с ножницами или шёлковым касанием сама листва, иначе {others}"
    return f"{others}; с шёлковым касанием сам блок" if silk else others


# ---------------------------------------------------------------------------------------------------- sections

# The tab order as the mod has it: written by the datagen (gradlew runData) to build/reports/creative_sections.json.
ORE_KINDS = ["coal", "iron", "copper", "gold", "redstone", "lapis", "diamond", "emerald"]
ROCK_SECTIONS = {"sedimentary", "metamorphic", "basement", "mantle"}
sections = []
for key, ids in load(os.path.join(ROOT, "build", "reports", "creative_sections.json")).items():
    sections.append((ru.get("itemGroup.altum.section." + key, key), [i for i in ids if i], key in ROCK_SECTIONS))

ITEMS_ONLY = {"altum:willow_boat", "altum:willow_chest_boat", "altum:willow_sign", "altum:willow_hanging_sign",
              "altum:roasted_cattail_root", "altum:slaked_lime", "altum:willow_bark", "altum:willow_bark_tea",
              "altum:shale_shingles"}
FIX_IDS = {"altum:willow_sign_item": "altum:willow_sign", "altum:willow_hanging_sign_item": "altum:willow_hanging_sign"}


def cell(items):
    return "<br>".join(items) if items else "—"


def row(item_id):
    item_id = FIX_IDS.get(item_id, item_id)
    uses = list(used_in.get(item_id, [])) + tags_of.get(item_id, [])
    extra = []
    if item_id in fuel:
        extra.append(f"топливо ({fuel[item_id] / 200:g} предмета)")
    if item_id in compost:
        extra.append(f"компостер ({int(compost[item_id] * 100)}%)")
    uses += extra
    return f"| {name(item_id)} | `{item_id.split(':')[1]}` | {drops(item_id)} | {cell(made_by.get(item_id, []))} | {cell(uses)} |"


lines = [
    "# Блоки и предметы Altum",
    "",
    "Все блоки и предметы мода по разделам творческой вкладки: что выпадает при добыче, из чего крафтится и куда идёт.",
    "Список собран из данных мода скриптом `tools/blocks_list.py` (после `gradlew runData`), поэтому совпадает с игрой.",
    "",
]
listed = set()
for title, ids, rocks in sections:
    lines += [f"## {title}", ""]
    if rocks:
        lines += ["Каждая порода, кроме себя самой, содержит восемь ванильных руд — см. «Руды в породах» ниже.", ""]
        ids = [i for i in ids if not i.endswith("_ore")]
    lines += ["| Название | ID | Добыча | Как получить | Где используется |", "|---|---|---|---|---|"]
    for i in ids:
        lines.append(row(i))
        listed.add(FIX_IDS.get(i, i))
    lines.append("")

# Ores: one table by kind instead of 120 rows.
rock_ids = [i for _, ids, rocks in sections if rocks for i in ids if not i.endswith("_ore")]
lines += ["## Руды в породах", "",
          f"Каждая из {len(rock_ids)} пород содержит все восемь ванильных руд, всего {len(rock_ids) * 8} блоков: "
          "«Железная руда в гнейсе», «Алмазная руда в кимберлите» и т.д. (ID: `<порода>_<руда>_ore`, например "
          "`gneiss_iron_ore`). Руды генерируются там же, где ванильные, но в той породе, которая лежит на этой высоте. "
          "Добыча, опыт и чары как у ванильной руды. Прочность: прочность породы + 1,5. Кирка нужна не хуже той, что "
          "требует руда или порода. Все они входят в ванильные теги руд (`#minecraft:iron_ores` и т.п.) и в `#c:ores`.",
          "", "| Руда | Добыча | Печь (200 тиков) / плавильная печь (100 тиков) | Кирка не хуже |", "|---|---|---|---|"]
TIER = {"coal": "деревянной", "iron": "каменной", "copper": "каменной", "lapis": "каменной",
        "gold": "железной", "redstone": "железной", "diamond": "железной", "emerald": "железной"}
for kind in ORE_KINDS:
    sample = rock_ids[0].split(":")[1] + "_" + kind + "_ore"
    result = next((r for f in os.listdir(os.path.join(GEN, "data", "altum", "recipe"))
                   if f.endswith("_from_smelting_rock_ores.json")
                   for r in [load(os.path.join(GEN, "data", "altum", "recipe", f))]
                   if "altum:" + sample in json.dumps(r)), None)
    lines.append(f"| {ru['block.altum.' + sample].split(' в ')[0]} | {drops('altum:' + sample).split(';')[0]} | "
                 f"{name(result['result']['id'])} ({result['experience']:g} опыта) | {TIER[kind]} |")
lines += ["", "Названия пород в рудах: " + ", ".join(name(i) for i in rock_ids) + ".", ""]

# Everything registered but in no section.
models = os.path.join(GEN, "assets", "altum", "models", "item")
rest = sorted("altum:" + f[:-5] for f in os.listdir(models)
              if "altum:" + f[:-5] not in listed and not f[:-5].endswith("_ore"))
if rest:
    lines += ["## Вне творческой вкладки", "", "| Название | ID | Добыча | Как получить | Где используется |", "|---|---|---|---|---|"]
    lines += [row(i) for i in rest]
    lines.append("")

with open(sys.argv[2] if len(sys.argv) > 2 else os.path.join(ROOT, "BLOCKS.md"), "w", encoding="utf-8") as f:
    f.write("\n".join(lines))
print("ok", len(listed), "listed,", len(rest), "outside the tab")
