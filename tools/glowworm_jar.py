"""Glowworm jar: plain glass sides, and an animated texture of glowworms flying inside.

Run: python tools/glowworm_jar.py   (overwrites glowworm_jar.png and writes glowworm_jar_inner.png + .mcmeta)
The inner texture goes on two crossed planes inside the jar (see models/block/glowworm_jar.json), so the glowworms are
seen at different depths from every side. Each glowworm follows a smooth wandering path made of a few sine waves whose
frequencies are whole numbers of cycles per loop, so the animation loops without a jump, and it fades in and out.
"""
import json
import math
import os
import random

from PIL import Image

BLOCK = os.path.join(os.path.dirname(__file__), "..", "src", "main", "resources", "assets", "altum", "textures", "block")

FRAMES = 60
FRAME_TIME = 2  # ticks per frame: a 6-second loop
GLOWWORMS = 6
CORE = (200, 255, 255)
GLOW = (90, 210, 235)


def glass():
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    glass_color = (200, 230, 236, 90)
    rim = (230, 245, 250, 200)
    highlight = (245, 252, 255, 150)
    for y in range(16):
        for x in range(16):
            if x in (0, 15) or y == 15:
                img.putpixel((x, y), rim)
            else:
                img.putpixel((x, y), glass_color)
    # A vertical glint on the glass.
    for y in range(9, 14):
        img.putpixel((6, y), highlight)
    return img


def paths(r):
    worms = []
    for _ in range(GLOWWORMS):
        waves = []
        for axis in range(2):
            terms = []
            for _ in range(3):
                terms.append((r.choice((1, 1, 2, 2, 3, 4)), r.uniform(0, 2 * math.pi), r.uniform(0.4, 1.0)))
            waves.append(terms)
        blink = (r.choice((1, 2, 3)), r.uniform(0, 2 * math.pi))
        worms.append((waves, blink))
    return worms


def position(terms, t):
    total = sum(a for _, _, a in terms)
    return sum(a * math.sin(2 * math.pi * f * t + p) for f, p, a in terms) / total


def main():
    glass().save(os.path.join(BLOCK, "glowworm_jar.png"))
    r = random.Random(77031)
    worms = paths(r)
    sheet = Image.new("RGBA", (16, 16 * FRAMES), (0, 0, 0, 0))
    for frame in range(FRAMES):
        t = frame / FRAMES
        layer = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
        for waves, (bf, bp) in worms:
            x = 8 + 6.0 * position(waves[0], t)
            y = 8 + 6.5 * position(waves[1], t)
            # Glow fades in and out (some of the time a glowworm is dark).
            brightness = max(0.0, min(1.0, 0.65 + 0.6 * math.sin(2 * math.pi * bf * t + bp)))
            if brightness <= 0.05:
                continue
            cx, cy = int(round(x)), int(round(y))
            for dx in (-1, 0, 1):
                for dy in (-1, 0, 1):
                    px, py = cx + dx, cy + dy
                    if not (0 <= px < 16 and 0 <= py < 16):
                        continue
                    if dx == 0 and dy == 0:
                        color, alpha = CORE, 255 * brightness
                    elif dx == 0 or dy == 0:
                        color, alpha = GLOW, 120 * brightness
                    else:
                        continue
                    old = layer.getpixel((px, py))
                    if alpha > old[3]:
                        layer.putpixel((px, py), color + (int(alpha),))
        sheet.paste(layer, (0, frame * 16))
    sheet.save(os.path.join(BLOCK, "glowworm_jar_inner.png"))
    with open(os.path.join(BLOCK, "glowworm_jar_inner.png.mcmeta"), "w") as f:
        json.dump({"animation": {"frametime": FRAME_TIME, "interpolate": False}}, f, indent=2)
        f.write("\n")
    print("wrote glowworm jar glass and", FRAMES, "frames of glowworms")


if __name__ == "__main__":
    main()
