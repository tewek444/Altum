"""Banners of the sections of the Altum creative tab: 162x18 pixel-art scenes framed like a slot row, animated
(frames stacked vertically, played while the mouse is over the banner).

Usage: python tools/banners.py      (always redraws; writes assets/altum/textures/gui/sections/*.png)
The frame counts must match CreativeSections.
"""
import math
import os
import random

from PIL import Image

OUT = os.path.join(os.path.dirname(__file__), "..", "src", "main", "resources", "assets", "altum", "textures", "gui", "sections")
os.makedirs(OUT, exist_ok=True)

W, H = 160, 16  # the scene inside the frame
FRAMES = 16


def clamp(v):
    return max(0, min(255, int(v)))


def mix(a, b, t):
    t = max(0.0, min(1.0, t))
    return tuple(clamp(a[i] + (b[i] - a[i]) * t) for i in range(3))


def shade(c, f):
    return tuple(clamp(v * f) for v in c[:3])


def noise1(r, n, cells):
    """Smooth 1D value noise over n samples, periodic."""
    pts = [r.random() for _ in range(cells)]
    out = []
    for i in range(n):
        x = i / n * cells
        a, t = int(x), x - int(x)
        t = t * t * (3 - 2 * t)
        out.append(pts[a % cells] * (1 - t) + pts[(a + 1) % cells] * t)
    return out


def noise2(r, w, h, cx, cy):
    grid = [[r.random() for _ in range(cx)] for _ in range(cy)]
    out = [[0.0] * w for _ in range(h)]
    for y in range(h):
        fy = y / h * cy
        y0, ty = int(fy), fy - int(fy)
        ty = ty * ty * (3 - 2 * ty)
        for x in range(w):
            fx = x / w * cx
            x0, tx = int(fx), fx - int(fx)
            tx = tx * tx * (3 - 2 * tx)
            a = grid[y0 % cy][x0 % cx] * (1 - tx) + grid[y0 % cy][(x0 + 1) % cx] * tx
            b = grid[(y0 + 1) % cy][x0 % cx] * (1 - tx) + grid[(y0 + 1) % cy][(x0 + 1) % cx] * tx
            out[y][x] = a * (1 - ty) + b * ty
    return out


class Canvas:
    def __init__(self):
        self.img = Image.new("RGB", (W, H))

    def set(self, x, y, c):
        if 0 <= x < W and 0 <= y < H:
            self.img.putpixel((int(x), int(y)), tuple(c[:3]))

    def get(self, x, y):
        return self.img.getpixel((int(x), int(y)))

    def blend(self, x, y, c, a):
        if 0 <= x < W and 0 <= y < H:
            self.set(x, y, mix(self.get(x, y), c, a))


def fade_left(cv, color, width=34):
    """The left end calms down to a plain colour, behind the title."""
    for x in range(width):
        a = (1 - x / width) ** 1.6 * 0.85
        for y in range(H):
            cv.blend(x, y, color, a)


# ------------------------------------------------------------------------------------------------ scenes

def willow_swamp(f, r0):
    cv = Canvas()
    r = random.Random(1)
    for y in range(H):
        for x in range(W):
            cv.set(x, y, mix((150, 196, 170), (112, 160, 120), y / 9) if y < 10 else (0, 0, 0))
    # distant tree line
    far = noise1(r, W, 9)
    for x in range(W):
        top = int(5 + far[x] * 4)
        for y in range(top, 10):
            cv.set(x, y, mix((86, 122, 84), (70, 104, 70), (y - top) / 5))
    # water, with ripples moving to the right
    for y in range(10, H):
        for x in range(W):
            c = mix((64, 98, 84), (40, 66, 60), (y - 10) / 6)
            wave = math.sin((x - f * 0.75) * 0.55 + y * 1.7) + math.sin((x + f * 0.5) * 0.23 - y)
            if wave > 1.45:
                c = shade(c, 1.35)
            cv.set(x, y, c)
    # willows: trunk and hanging strands that sway
    for tx in (58, 104, 146):
        for y in range(3, 11):
            cv.set(tx, y, (70, 58, 42))
            cv.set(tx + 1, y, (58, 48, 34))
        for dx in range(-11, 13):
            crown = int(1 + abs(dx) * 0.22)
            for y in range(crown, crown + 2):
                cv.set(tx + dx, y, (88, 132, 64))
            length = 5 + (hash((tx, dx)) % 6)
            sway = math.sin(f / FRAMES * 2 * math.pi + dx * 0.4) * 0.8
            for y in range(crown + 2, crown + 2 + length):
                k = (y - crown - 2) / length
                cv.set(tx + dx + round(sway * k), y, mix((110, 160, 72), (86, 130, 60), k) if (dx + y) % 3 else (124, 172, 84))
            if length > 6:
                cv.set(tx + dx + round(sway), crown + 2 + length, (76, 110, 52))
    # cattails at the water's edge
    for cx in (12, 18, 23, 80, 86, 122, 128, 152):
        for y in range(8, 13):
            cv.set(cx, y, (92, 120, 58))
        cv.set(cx, 7, (110, 72, 40))
        cv.set(cx, 8, (98, 62, 34))
        cv.set(cx, 6, (130, 150, 80))
    fade_left(cv, (52, 84, 60))
    return cv


def glowing_caves(f, r0):
    cv = Canvas()
    r = random.Random(3)
    n = noise2(r, W, H, 14, 3)
    for y in range(H):
        for x in range(W):
            cv.set(x, y, mix((10, 16, 34), (24, 36, 62), n[y][x] * 0.8 + (1 - y / H) * 0.2))
    # ceiling rock and stalactites
    top = noise1(r, W, 20)
    for x in range(W):
        for y in range(int(1 + top[x] * 3)):
            cv.set(x, y, (40, 46, 60))
    for sx in range(6, W, 13):
        length = 3 + (sx * 7) % 5
        for y in range(length):
            cv.set(sx, y, (52, 58, 72))
    # glowing threads hanging, with bright tips
    for i, tx in enumerate(range(9, W, 9)):
        length = 4 + (i * 5) % 8
        for y in range(1, length):
            cv.blend(tx, y, (120, 220, 255), 0.55)
        tip = (f + i * 5) % FRAMES
        glow = 0.6 + 0.4 * math.sin(tip / FRAMES * 2 * math.pi)
        cv.set(tx, length, mix((60, 140, 200), (190, 250, 255), glow))
    # glowworms twinkling, drifting slowly
    for i in range(26):
        gx = (r.uniform(0, W) + f * 0.3 * (1 if i % 2 else -1)) % W
        gy = r.uniform(4, 15) + math.sin((f + i) / FRAMES * 2 * math.pi) * 0.8
        phase = (f + i * 7) % FRAMES
        bright = max(0.0, math.sin(phase / FRAMES * 2 * math.pi))
        cv.blend(gx, gy, (140, 240, 255), 0.35 + 0.65 * bright)
        if bright > 0.8:
            for ox, oy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                cv.blend(gx + ox, gy + oy, (90, 190, 230), 0.35)
    fade_left(cv, (14, 26, 50))
    return cv


def dry_rivers(f, r0):
    cv = Canvas()
    r = random.Random(4)
    for y in range(H):
        for x in range(W):
            cv.set(x, y, mix((246, 196, 120), (232, 150, 92), y / 8))
    # the low sun
    for y in range(H):
        for x in range(W):
            d = math.hypot(x - 118, (y - 6) * 1.1)
            if d < 4:
                cv.set(x, y, (255, 236, 170))
            elif d < 8:
                cv.blend(x, y, (255, 220, 150), (8 - d) / 8)
    # mesa far away
    far = noise1(r, W, 7)
    for x in range(W):
        top = int(6 + far[x] * 3)
        for y in range(top, 10):
            cv.set(x, y, (178, 112, 82))
    # cracked mud
    n = noise2(r, W, 6, 26, 2)
    for y in range(10, H):
        for x in range(W):
            c = mix((176, 140, 102), (150, 116, 84), n[y - 10][x])
            cv.set(x, y, c)
    for _ in range(40):
        x, y = r.uniform(0, W), r.uniform(10, H)
        for _ in range(r.randint(2, 5)):
            cv.set(x, y, (104, 78, 56))
            if r.random() < 0.6:
                x += r.choice((-1, 1))
            else:
                y = min(H - 1, max(10, y + r.choice((-1, 1))))
    # dry reeds bending in a hot wind
    for i, rx in enumerate((14, 17, 21, 66, 70, 96, 140, 144, 149)):
        bend = math.sin(f / FRAMES * 2 * math.pi + i) * 0.7
        for y in range(5, 11):
            k = (10 - y) / 5
            cv.set(rx + round(bend * k * k), y, (196, 168, 110) if y > 6 else (214, 190, 130))
    # dust drifting
    for i in range(10):
        dx = (i * 17 + f * 2) % W
        dy = 9 + (i * 3) % 5 + math.sin((f + i) * 0.7) * 0.6
        cv.blend(dx, dy, (240, 214, 170), 0.6)
    fade_left(cv, (150, 106, 70))
    return cv


def strata(f, bands, glints, fold=0.0, freq=0.0, seed=5, cracks=None):
    """Layered rock: bands (colour, thickness) bent by an optional fold, with twinkling glints."""
    cv = Canvas()
    r = random.Random(seed)
    n = noise2(r, W, H, 20, 4)
    total = sum(t for _, t in bands)
    for x in range(W):
        offset = fold * math.sin(x * freq) + fold * 0.4 * math.sin(x * freq * 2.7 + 1)
        for y in range(H):
            v = (y + offset) % total
            acc = 0
            color = bands[0][0]
            for c, t in bands:
                acc += t
                if v < acc:
                    color = c
                    break
            cv.set(x, y, shade(color, 0.95 + 0.1 * n[y][x]))
    if cracks:
        cracks(cv, r, f)
    for i in range(glints[1]):
        gx, gy = r.randrange(W), r.randrange(H)
        phase = (f + i * 5) % FRAMES
        if phase < 4:
            cv.set(gx, gy, glints[0] if phase != 1 else (255, 255, 255))
            if phase == 1:
                for ox, oy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                    cv.blend(gx + ox, gy + oy, glints[0], 0.6)
    return cv


def sedimentary(f, r0):
    cv = strata(f, [((196, 180, 140), 3), ((150, 118, 100), 2), ((90, 92, 100), 2), ((40, 40, 44), 1),
                    ((90, 92, 100), 1), ((210, 200, 172), 2), ((128, 128, 128), 3), ((176, 150, 110), 2)],
                ((255, 230, 140), 14), fold=1.2, freq=0.04, seed=5)
    fade_left(cv, (110, 96, 80))
    return cv


def metamorphic(f, r0):
    cv = strata(f, [((200, 196, 186), 2), ((86, 86, 92), 2), ((160, 156, 150), 1), ((120, 134, 118), 2),
                    ((226, 214, 206), 1), ((72, 72, 80), 2)],
                ((230, 240, 255), 24), fold=3.2, freq=0.09, seed=6)
    fade_left(cv, (80, 82, 90))
    return cv


def basement(f, r0):
    cv = Canvas()
    r = random.Random(7)
    n = noise2(r, W, H, 10, 2)
    m = noise2(r, W, H, 30, 6)
    for y in range(H):
        for x in range(W):
            v = n[y][x]
            c = (98, 90, 88) if v < 0.45 else (54, 58, 54) if v < 0.7 else (44, 62, 48)
            c = shade(c, 0.85 + 0.3 * m[y][x])
            if r.random() < 0.035:
                c = (190, 168, 160)
            elif r.random() < 0.035:
                c = (34, 30, 32)
            cv.set(x, y, c)
    for i in range(18):
        gx, gy = r.randrange(W), r.randrange(H)
        phase = (f + i * 3) % FRAMES
        if phase < 3:
            cv.set(gx, gy, (255, 255, 255) if phase == 1 else (220, 200, 210))
    fade_left(cv, (60, 58, 58))
    return cv


def mantle(f, r0):
    cv = Canvas()
    r = random.Random(8)
    n = noise2(r, W, H, 12, 3)
    for y in range(H):
        for x in range(W):
            v = n[y][x]
            c = mix((96, 110, 50), (140, 154, 78), v)
            if v > 0.72:
                c = mix((70, 100, 70), (98, 124, 94), v)
                if r.random() < 0.1:
                    c = (150, 52, 50)
            cv.set(x, y, c)
    # a kimberlite pipe with a diamond glint
    for y in range(H):
        for x in range(100, 112):
            if abs(x - 106 + math.sin(y * 0.5)) < 5:
                c = (78, 94, 100) if r.random() > 0.15 else (130, 140, 118)
                cv.set(x, y, c)
    if f % FRAMES < 4:
        cv.set(104, 9, (255, 255, 255) if f % FRAMES == 1 else (120, 240, 230))
    # a lava river at the bottom, glowing and flowing
    for x in range(W):
        surface = 12 + math.sin(x * 0.12) * 0.8
        for y in range(H):
            if y >= surface:
                t = math.sin((x - f * 1.0) * 0.35 + y * 1.3) * 0.5 + 0.5
                cv.set(x, y, mix((214, 70, 14), (255, 170, 40), t))
            elif y >= surface - 1.5:
                cv.set(x, y, (30, 24, 30))
            elif y >= surface - 4:
                cv.blend(x, y, (255, 110, 30), (y - surface + 4) / 4 * 0.45)
    fade_left(cv, (74, 70, 40))
    return cv


def brick_wall(f, palette, mortar, seed, moss=None):
    """A wall of bricks in running bond, each brick a colour of the palette, glints running along it."""
    cv = Canvas()
    r = random.Random(seed)
    colors = {}
    for y in range(H):
        row, inside = y // 4, y % 4
        offset = 0 if row % 2 == 0 else 5
        for x in range(W):
            col = (x + offset) // 10
            within = (x + offset) % 10
            if inside == 3 or within == 9:
                cv.set(x, y, mortar)
                continue
            key = (row, col)
            if key not in colors:
                colors[key] = shade(r.choice(palette), 0.9 + 0.2 * r.random())
            c = colors[key]
            if inside == 0:
                c = shade(c, 1.1)
            cv.set(x, y, shade(c, 0.95 + 0.1 * r.random()))
    if moss:
        for _ in range(26):
            mx, my = r.randrange(W), r.randrange(H)
            for _ in range(r.randint(3, 8)):
                cv.blend(mx, my, moss, 0.85)
                mx += r.choice((-1, 0, 1))
                my = min(H - 1, my + r.choice((0, 1)))
    for i in range(8):
        gx = (i * 23 + f * 3) % W
        gy = (i * 5) % H
        if (f + i * 2) % FRAMES < 3:
            cv.set(gx, gy, (255, 255, 240))
    return cv


def limestone_masonry(f, r0):
    cv = brick_wall(f, [(214, 204, 172), (200, 190, 156), (226, 218, 190), (190, 178, 146)], (130, 120, 96), 9, moss=(96, 138, 70))
    fade_left(cv, (120, 110, 84))
    return cv


def masonry(f, r0):
    cv = brick_wall(f, [(168, 164, 156), (98, 90, 88), (54, 58, 54), (156, 150, 146), (226, 214, 206), (44, 62, 48)], (40, 38, 38), 10)
    fade_left(cv, (60, 58, 56))
    return cv


def finishing(f, r0):
    cv = Canvas()
    r = random.Random(11)
    for y in range(H):
        for x in range(W):
            cv.set(x, y, mix((168, 206, 236), (214, 232, 246), y / H))
    # A roof sloping down to the right: rows of shale and phyllite tiles.
    for x in range(W):
        eave = int(2 + x * 0.09)
        for y in range(eave, H):
            depth = y - eave
            row = depth // 3
            dark, light = ((50, 52, 60), (98, 100, 110)) if (row // 2) % 2 == 0 else ((86, 100, 84), (150, 168, 146))
            c = mix(dark, light, 0.35 + 0.4 * ((x // 4 + row) % 3) / 2)
            if depth % 3 == 2:
                c = shade(dark, 0.7)
            cv.set(x, y, c)
    # A plastered gable with a mica window.
    for x in range(108, 140):
        for y in range(5, H):
            if y >= 5 + abs(x - 124) * 0.35:
                cv.set(x, y, (232, 226, 214))
    for x in range(119, 129):
        for y in range(9, 15):
            c = (58, 52, 46) if x in (119, 123, 124, 128) or y in (9, 14) else (214, 172, 104)
            cv.set(x, y, c)
    fade_left(cv, (70, 80, 96))
    return cv


SCENES = {
    "willow_swamp": willow_swamp,
    "glowing_caves": glowing_caves,
    "dry_rivers": dry_rivers,
    "sedimentary": sedimentary,
    "metamorphic": metamorphic,
    "basement": basement,
    "mantle": mantle,
    "limestone_masonry": limestone_masonry,
    "masonry": masonry,
    "finishing": finishing,
}


def framed(scene):
    """The scene inside a slot-like frame: dark top and left edge, white bottom and right, grey corners."""
    img = Image.new("RGBA", (W + 2, H + 2))
    for x in range(W + 2):
        img.putpixel((x, 0), (55, 55, 55, 255))
        img.putpixel((x, H + 1), (255, 255, 255, 255))
    for y in range(H + 2):
        img.putpixel((0, y), (55, 55, 55, 255))
        img.putpixel((W + 1, y), (255, 255, 255, 255))
    img.putpixel((W + 1, 0), (139, 139, 139, 255))
    img.putpixel((0, H + 1), (139, 139, 139, 255))
    img.paste(scene.img, (1, 1))
    return img


def main():
    for name, scene in SCENES.items():
        sheet = Image.new("RGBA", (W + 2, (H + 2) * FRAMES))
        for f in range(FRAMES):
            sheet.paste(framed(scene(f, random.Random(name))), (0, f * (H + 2)))
        sheet.save(os.path.join(OUT, name + ".png"))


if __name__ == "__main__":
    main()
