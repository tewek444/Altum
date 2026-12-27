"""Textures of the building stone and finishing blocks (Masonry): cut stone from the rock textures, and drawn ones.

Cut stone keeps the look of its rock: polished stone is the rock smoothed (its pattern shows, its grain does not) with a
bevelled edge; bricks are pieces of the rock in a running bond with dark mortar; cracked bricks add cracks; chiseled
stone is a framed panel; tiles are four squares with thin grout.

Usage: python tools/masonry_textures.py <minecraft resources jar>   (the jar is for the lantern frame)
Existing PNGs are kept; pass --force to redraw them.
"""
import io
import math
import os
import random
import sys
import zipfile

from PIL import Image

ROOT = os.path.join(os.path.dirname(__file__), "..", "src", "main", "resources", "assets", "altum", "textures")
BLOCK = os.path.join(ROOT, "block")
ITEM = os.path.join(ROOT, "item")
FORCE = "--force" in sys.argv


def clamp(v):
    return max(0, min(255, int(round(v))))


def shade(c, f):
    return (clamp(c[0] * f), clamp(c[1] * f), clamp(c[2] * f), c[3] if len(c) > 3 else 255)


def mix(a, b, t):
    return tuple(clamp(a[i] + (b[i] - a[i]) * t) for i in range(3)) + (255,)


def load(name):
    return Image.open(os.path.join(BLOCK, name + ".png")).convert("RGBA")


def save(img, name, folder=BLOCK):
    path = os.path.join(folder, name + ".png")
    if os.path.exists(path) and not FORCE:
        return
    img.save(path)


def average(img):
    px = [img.getpixel((x, y)) for y in range(16) for x in range(16)]
    return tuple(sum(p[i] for p in px) // len(px) for i in range(3)) + (255,)


def blur(img, strength=0.65):
    out = Image.new("RGBA", (16, 16))
    for y in range(16):
        for x in range(16):
            acc = [0, 0, 0]
            for dy in (-1, 0, 1):
                for dx in (-1, 0, 1):
                    p = img.getpixel(((x + dx) % 16, (y + dy) % 16))
                    for i in range(3):
                        acc[i] += p[i]
            own = img.getpixel((x, y))
            out.putpixel((x, y), mix(own, tuple(a / 9 for a in acc), strength))
    return out


def bevel(img):
    out = img.copy()
    for i in range(16):
        out.putpixel((i, 0), shade(img.getpixel((i, 0)), 1.12))
        out.putpixel((0, i), shade(img.getpixel((0, i)), 1.08))
        out.putpixel((i, 15), shade(img.getpixel((i, 15)), 0.78))
        out.putpixel((15, i), shade(img.getpixel((15, i)), 0.84))
    return out


def polished(base):
    smooth = blur(blur(base, 0.8), 0.6)
    avg = average(base)
    out = Image.new("RGBA", (16, 16))
    for y in range(16):
        for x in range(16):
            # The pattern stays, the contrast softens towards the average colour: a polished face.
            out.putpixel((x, y), mix(smooth.getpixel((x, y)), avg, 0.35))
    return bevel(out)


def bricks(base, seed, mortar_f=0.55):
    r = random.Random(seed)
    smooth = blur(base, 0.45)
    mortar = shade(average(base), mortar_f)
    out = Image.new("RGBA", (16, 16))
    for y in range(16):
        row, inside = y // 4, y % 4
        offset = 0 if row % 2 == 0 else 4
        for x in range(16):
            col = ((x + offset) % 16) // 8
            within = (x + offset) % 8
            if inside == 3 or within == 7:
                out.putpixel((x, y), mortar)
                continue
            tint = 0.92 + 0.16 * random.Random(seed * 31 + row * 7 + col).random()
            # Each brick is a whole piece of the rock, cut from its own place (the pattern runs on inside a brick).
            shift = random.Random(seed * 17 + row * 3 + col)
            c = shade(smooth.getpixel(((x + shift.randrange(16)) % 16, (y + shift.randrange(16)) % 16)), tint)
            if inside == 0:
                c = shade(c, 1.08)
            elif inside == 2:
                c = shade(c, 0.93)
            out.putpixel((x, y), c)
    return out


def cracked(img, seed):
    r = random.Random(seed)
    out = img.copy()
    dark = shade(average(img), 0.45)
    for _ in range(4):
        x, y = r.randrange(16), r.randrange(16)
        for _ in range(r.randint(3, 6)):
            out.putpixel((x % 16, y % 16), dark)
            if r.random() < 0.5:
                x += r.choice((-1, 1))
            y += r.choice((0, 1))
    return out


def chiseled(base):
    flat = polished(base)
    avg = average(base)
    light, dark = shade(avg, 1.15), shade(avg, 0.7)
    out = flat.copy()
    for i in range(1, 15):
        for (x, y) in ((i, 1), (1, i)):
            out.putpixel((x, y), dark)
        for (x, y) in ((i, 14), (14, i)):
            out.putpixel((x, y), light)
    for i in range(3, 13):
        for (x, y) in ((i, 3), (3, i)):
            out.putpixel((x, y), light)
        for (x, y) in ((i, 12), (12, i)):
            out.putpixel((x, y), dark)
    # A rosette in the middle.
    for y in range(5, 11):
        for x in range(5, 11):
            d = abs(x - 7.5) + abs(y - 7.5)
            if d < 1.5:
                out.putpixel((x, y), light)
            elif d < 3.2 and (x + y) % 2 == 0:
                out.putpixel((x, y), dark)
    return out


def tiles(base, seed, grout_f=0.6):
    smooth = blur(base, 0.6)
    avg = average(base)
    grout = shade(avg, grout_f)
    out = Image.new("RGBA", (16, 16))
    for y in range(16):
        for x in range(16):
            if x % 8 == 7 or y % 8 == 7:
                out.putpixel((x, y), grout)
                continue
            tile = (x // 8) + 2 * (y // 8)
            tint = 0.94 + 0.12 * random.Random(seed * 13 + tile).random()
            c = mix(smooth.getpixel((x, y)), avg, 0.3)
            if x % 8 == 0 or y % 8 == 0:
                c = shade(c, 1.07)
            out.putpixel((x, y), shade(c, tint))
    return out


def cobble(base, seed):
    """Rubble stone: irregular rounded stones of the rock in dark joints."""
    r = random.Random(seed)
    centres = [(r.uniform(0, 16), r.uniform(0, 16)) for _ in range(9)]
    joint = shade(average(base), 0.45)
    out = Image.new("RGBA", (16, 16))
    for y in range(16):
        for x in range(16):
            ds = sorted(math.hypot(min(abs(x - cx), 16 - abs(x - cx)), min(abs(y - cy), 16 - abs(y - cy))) for cx, cy in centres)
            if ds[1] - ds[0] < 1.0:
                out.putpixel((x, y), joint)
            else:
                k = centres.index(min(centres, key=lambda c: math.hypot(min(abs(x - c[0]), 16 - abs(x - c[0])), min(abs(y - c[1]), 16 - abs(y - c[1])))))
                c = shade(base.getpixel(((x + k * 5) % 16, (y + k * 3) % 16)), 0.9 + 0.2 * random.Random(seed + k).random())
                if ds[0] < 1.5:
                    c = shade(c, 1.1)
                out.putpixel((x, y), c)
    return out


def noise_fill(colors, seed, speck=0.0, speck_color=None):
    r = random.Random(seed)
    out = Image.new("RGBA", (16, 16))
    for y in range(16):
        for x in range(16):
            c = r.choice(colors)
            if speck and r.random() < speck:
                c = speck_color
            out.putpixel((x, y), c if len(c) == 4 else c + (255,))
    return out


def roof(dark, light, seed):
    """Overlapping roof tiles: rows of four-pixel tiles, round at the bottom, each row shading over the next."""
    r = random.Random(seed)
    out = Image.new("RGBA", (16, 16))
    for y in range(16):
        row, inside = y // 4, y % 4
        offset = 0 if row % 2 == 0 else 2
        for x in range(16):
            within = (x + offset) % 4
            base = mix(dark, light, 0.25 + 0.5 * random.Random(seed * 7 + row * 5 + (x + offset) // 4).random())
            c = shade(base, 1.12 - inside * 0.09)
            if inside == 3 and within in (0, 3):
                c = shade(dark, 0.6)
            if within == 3 and inside < 3:
                c = shade(c, 0.85)
            out.putpixel((x, y), c)
    return out


def thatch_side(colors, band, seed):
    r = random.Random(seed)
    out = Image.new("RGBA", (16, 16))
    strands = [r.choice(colors) for _ in range(16)]
    for x in range(16):
        for y in range(16):
            c = shade(strands[x], 0.9 + 0.2 * r.random())
            if (x + y * 3) % 7 == 0:
                c = shade(c, 0.82)
            out.putpixel((x, y), c)
    for x in range(16):
        for y in (4, 11):
            out.putpixel((x, y), shade(band, 0.95 + 0.1 * r.random()))
    return out


def thatch_top(colors, seed):
    r = random.Random(seed)
    out = Image.new("RGBA", (16, 16))
    for y in range(16):
        for x in range(16):
            c = shade(r.choice(colors), 0.85 + 0.25 * r.random())
            if r.random() < 0.18:
                c = shade(c, 0.7)
            out.putpixel((x, y), c)
    return out


def plaster(color, seed):
    r = random.Random(seed)
    out = Image.new("RGBA", (16, 16))
    for y in range(16):
        for x in range(16):
            out.putpixel((x, y), shade(color, 0.96 + 0.07 * r.random()))
    return out


DYES = {
    "white": (232, 230, 220), "orange": (226, 132, 64), "magenta": (196, 98, 186), "light_blue": (124, 180, 220),
    "yellow": (232, 206, 92), "lime": (148, 196, 82), "pink": (226, 160, 178), "gray": (112, 112, 112),
    "light_gray": (176, 176, 172), "cyan": (72, 148, 156), "purple": (132, 82, 170), "blue": (70, 90, 168),
    "brown": (130, 94, 66), "green": (96, 122, 58), "red": (170, 66, 58), "black": (52, 50, 54),
}


def mica_window():
    """A leaded window of mica: amber, cloudy and flaky panes in a dark grid of 2 x 3."""
    r = random.Random("mica")
    out = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    lead = (58, 52, 46, 255)
    for y in range(16):
        for x in range(16):
            if x in (0, 15, 7, 8) or y in (0, 15, 5, 10):
                out.putpixel((x, y), lead)
            else:
                c = (210 + r.randint(-14, 10), 170 + r.randint(-14, 10), 104 + r.randint(-14, 10), 150 + r.randint(-20, 20))
                if r.random() < 0.12:
                    c = (246, 230, 190, 190)
                out.putpixel((x, y), c)
    return out


def mica_top():
    out = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    for y in range(16):
        for x in range(7, 9):
            out.putpixel((x, y), (58, 52, 46, 255))
    return out


def wicker(dark, light, seed):
    """Woven willow bark: over-and-under strips."""
    out = Image.new("RGBA", (16, 16))
    for y in range(16):
        for x in range(16):
            over = ((x // 4) + (y // 4)) % 2 == 0
            k = (y % 4) if over else (x % 4)
            c = mix(dark, light, 0.35 + 0.18 * k)
            if k == 3:
                c = shade(dark, 0.75)
            out.putpixel((x, y), c)
    return out


def rope(tip):
    """A rope of glowing threads: twisted strands with bright beads."""
    out = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    length = 12 if tip else 16
    for y in range(length):
        for dx in (-1, 0, 1):
            x = 8 + dx + (1 if (y // 2) % 2 else 0) * (1 if dx == 0 else 0)
            c = (60, 150, 170, 255) if (y + dx) % 3 else (110, 210, 230, 255)
            out.putpixel((x, y), c)
        if y % 4 == 1:
            out.putpixel((8, y), (200, 255, 255, 255))
    if tip:
        out.putpixel((8, 12), (220, 255, 255, 255))
        out.putpixel((8, 13), (150, 240, 255, 255))
    return out


def lantern(jar, block):
    """The glowworm lantern: the vanilla lantern's frame, its flame turned to a cluster of blue-green glowworms."""
    src = Image.open(io.BytesIO(jar.read("assets/minecraft/textures/" + ("block" if block else "item") + "/lantern.png"))).convert("RGBA")
    out = src.copy()
    for y in range(src.size[1]):
        for x in range(src.size[0]):
            p = src.getpixel((x, y))
            if p[3] == 0:
                continue
            r_, g, b = p[:3]
            # Warm, bright pixels are the flame and its glow: recolour them blue-green, keep their brightness.
            if r_ > 150 and r_ > b + 40:
                lum = (0.3 * r_ + 0.6 * g + 0.1 * b) / 255
                out.putpixel((x, y), (clamp(60 + 80 * lum), clamp(150 + 105 * lum), clamp(170 + 85 * lum), p[3]))
    return out


def item_bark():
    out = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    r = random.Random("bark")
    for y in range(3, 13):
        for x in range(4, 12):
            curl = abs(x - 7.5) / 4
            if (x + y) % 9 == 0 and r.random() < 0.6:
                continue
            c = mix((92, 74, 52), (140, 118, 82), 1 - curl)
            if (x * 2 + y) % 5 == 0:
                c = shade(c, 0.75)
            out.putpixel((x + (y // 4) - 1, y), c)
    return out


def item_tea():
    out = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    bowl_dark, bowl, bowl_light = (86, 56, 34, 255), (122, 84, 52, 255), (150, 108, 70, 255)
    for x in range(2, 14):
        out.putpixel((x, 7), (176, 120, 62, 255) if 3 < x < 12 else bowl_light)
    for y in range(8, 13):
        inset = (y - 8) // 2 + (1 if y == 12 else 0)
        for x in range(2 + inset, 14 - inset):
            out.putpixel((x, y), bowl_light if x < 5 else bowl_dark if x > 10 else bowl)
    for x in range(3, 13):
        out.putpixel((x, 6), (196, 140, 72, 255) if 4 < x < 11 else bowl)
    # Steam.
    for (x, y) in ((6, 4), (7, 3), (9, 4), (10, 2)):
        out.putpixel((x, y), (230, 230, 230, 140))
    return out


def item_shingles():
    out = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    for k, (ox, oy) in enumerate(((2, 9), (4, 6), (6, 3))):
        for y in range(4):
            for x in range(9):
                c = (78, 80, 90, 255) if y < 3 else (52, 54, 62, 255)
                if x == 0 or y == 0:
                    c = shade(c, 1.2)
                out.putpixel((ox + x, oy + y), c)
    return out


def main():
    jar = zipfile.ZipFile(sys.argv[1])
    families = {
        "gneiss": "full", "dark_granite": "full", "gabbro": "full", "migmatite": "full", "quartzite": "full", "limestone": "full",
        "schist": "medium", "amphibolite": "medium", "peridotite": "medium", "eclogite": "medium", "bedded_sandstone": "medium",
        "mudstone": "medium", "kimberlite": "medium", "hornfels": "bricks",
    }
    for rock, tier in families.items():
        base = load(rock)
        if tier != "bricks":
            save(polished(base), "polished_" + rock)
        if tier != "medium":
            b = bricks(base, sum(map(ord, rock)))
            save(b, rock + "_bricks")
        if tier == "full":
            save(cracked(b, sum(map(ord, rock)) * 3), "cracked_" + rock + "_bricks")
            save(chiseled(base), "chiseled_" + rock)
    save(tiles(load("quartzite"), 3), "quartzite_tiles")
    save(tiles(load("schist"), 5), "schist_tiles")
    save(tiles(load("amphibolite"), 7), "amphibolite_tiles")
    save(cobble(load("gneiss"), 11), "gneiss_cobble")
    flamed = polished(load("dark_granite"))
    r = random.Random("flamed")
    for y in range(16):
        for x in range(16):
            if r.random() < 0.3:
                flamed.putpixel((x, y), shade(flamed.getpixel((x, y)), 1.25 if r.random() < 0.5 else 0.8))
    save(flamed, "flamed_dark_granite")
    smooth = polished(load("bedded_sandstone"))
    save(smooth, "smooth_bedded_sandstone")
    save(noise_fill([(110, 140, 156), (100, 130, 146), (122, 150, 164), (94, 122, 138)], "kclay"), "kimberlite_clay")
    baked = Image.new("RGBA", (16, 16))
    shale = load("shale")
    for y in range(16):
        for x in range(16):
            p = shale.getpixel((x, y))
            lum = (p[0] + p[1] + p[2]) / 3 / 255
            baked.putpixel((x, y), mix((96, 48, 28), (176, 98, 56), lum * 1.4))
    save(baked, "baked_shale")
    save(roof((50, 52, 60), (98, 100, 110), 13), "shale_roof_tiles")
    save(roof((86, 100, 84), (150, 168, 146), 17), "phyllite_tiles")
    mossy = load("limestone_bricks").copy()
    moss = load("mossy_limestone")
    r = random.Random("mossy bricks")
    for y in range(16):
        for x in range(16):
            m = moss.getpixel((x, y))
            if m[1] > m[0] + 12 and r.random() < 0.75:
                mossy.putpixel((x, y), m)
    save(mossy, "mossy_limestone_bricks")
    save(tiles(load("cracked_mud"), 19, 0.55), "cracked_mud_tiles")
    save(noise_fill([(150, 156, 140), (136, 142, 126), (168, 172, 156), (120, 128, 110)], "moss bale"), "spanish_moss_block")
    for color, rgb in DYES.items():
        base = mix((236, 232, 222), rgb, 0.0 if color == "white" else 0.85)
        save(plaster(base, color), "lime_plaster" if color == "white" else color + "_lime_plaster")
    reed = [(170, 176, 96), (152, 160, 84), (186, 188, 110), (140, 150, 78)]
    dry = [(206, 180, 120), (190, 164, 106), (218, 196, 136), (176, 150, 96)]
    save(thatch_side(reed, (110, 92, 56), 23), "reed_thatch_side")
    save(thatch_top(reed, 29), "reed_thatch_top")
    save(thatch_side(dry, (120, 96, 60), 31), "dry_reed_thatch_side")
    save(thatch_top(dry, 37), "dry_reed_thatch_top")
    save(mica_window(), "mica_window")
    save(mica_top(), "mica_window_top")
    save(rope(False), "glowing_rope")
    save(rope(True), "glowing_rope_tip")
    save(lantern(jar, True), "glowworm_lantern")
    save(lantern(jar, False), "glowworm_lantern", ITEM)
    save(wicker((96, 76, 50), (164, 136, 92), 41), "wicker_basket_side")
    save(wicker((86, 68, 44), (150, 124, 84), 43), "wicker_basket_bottom")
    save(noise_fill([(70, 54, 36), (62, 48, 32), (78, 60, 40)], "basket inside"), "wicker_basket_inside")
    save(item_bark(), "willow_bark", ITEM)
    save(item_tea(), "willow_bark_tea", ITEM)
    save(item_shingles(), "shale_shingles", ITEM)


if __name__ == "__main__":
    main()
