"""Ore textures for the rocks of the underground layers, and the unexplored rock of deferred depths.

The ore pattern comes from the vanilla ore texture (the pixels that differ from plain stone or deepslate), laid over our
rock. Coloured pixels (the ore itself) are copied; grey pixels (the shading vanilla draws around the ore, made for grey
stone) are redrawn as a darker or lighter shade of the rock under them, so the ore sits in the rock instead of in a grey
patch.

Usage: python tools/rock_ores.py <minecraft resources jar>   (build/moddev/artifacts/*client-extra*.jar)
Existing PNGs are kept; pass --force to redraw them.
"""
import colorsys
import io
import os
import random
import sys
import zipfile

from PIL import Image

OUT = os.path.join(os.path.dirname(__file__), "..", "src", "main", "resources", "assets", "altum", "textures", "block")
FORCE = "--force" in sys.argv

# Rocks whose ores take the deepslate pattern (the deep rocks); the others take the stone pattern.
UPPER = ["bedded_sandstone", "mudstone", "shale", "schist", "quartzite", "phyllite", "gneiss"]
DEEP = ["dark_granite", "gabbro", "amphibolite", "migmatite", "peridotite", "eclogite", "kimberlite", "hornfels"]
KINDS = ["coal", "iron", "copper", "gold", "redstone", "lapis", "diamond", "emerald"]


def luminance(c):
    return 0.299 * c[0] + 0.587 * c[1] + 0.114 * c[2]


def saturation(c):
    return colorsys.rgb_to_hsv(c[0] / 255, c[1] / 255, c[2] / 255)[1]


def load(jar, name):
    return Image.open(io.BytesIO(jar.read("assets/minecraft/textures/block/" + name + ".png"))).convert("RGBA")


def ore_texture(rock, host, ore):
    out = rock.copy()
    for y in range(16):
        for x in range(16):
            h = host.getpixel((x, y))
            o = ore.getpixel((x, y))
            if o[:3] == h[:3]:
                continue
            r = rock.getpixel((x, y))
            # Coal is black-grey: its pixels are the ore, not shading.
            if saturation(o) > 0.18 or luminance(o) < 40:
                out.putpixel((x, y), o)
            else:
                f = max(0.45, min(1.6, luminance(o) / max(1.0, luminance(h))))
                out.putpixel((x, y), tuple(max(0, min(255, int(c * f))) for c in r[:3]) + (255,))
    return out


def unexplored():
    """Unexplored rock: a very dark, slightly blue slate with faint pale cracks."""
    r = random.Random("unexplored_rock")
    img = Image.new("RGBA", (16, 16))
    for y in range(16):
        for x in range(16):
            v = r.uniform(0.85, 1.1)
            img.putpixel((x, y), (int(34 * v), int(34 * v), int(44 * v), 255))
    for _ in range(4):
        x, y = r.randrange(16), r.randrange(16)
        for _ in range(r.randint(4, 8)):
            img.putpixel((x % 16, y % 16), (70, 70, 88, 255))
            if r.random() < 0.5:
                x += r.choice((-1, 1))
            else:
                y += r.choice((-1, 1))
    return img


def save(name, img):
    path = os.path.join(OUT, name + ".png")
    if os.path.exists(path) and not FORCE:
        return
    img.save(path)


def main():
    jar = zipfile.ZipFile(sys.argv[1])
    stone, deepslate = load(jar, "stone"), load(jar, "deepslate")
    for kind in KINDS:
        stone_ore = load(jar, kind + "_ore")
        deep_ore = load(jar, "deepslate_" + kind + "_ore")
        for name in UPPER + DEEP:
            rock = Image.open(os.path.join(OUT, name + ".png")).convert("RGBA")
            host, ore = (stone, stone_ore) if name in UPPER else (deepslate, deep_ore)
            save(name + "_" + kind + "_ore", ore_texture(rock, host, ore))
    save("unexplored_rock", unexplored())


if __name__ == "__main__":
    main()
