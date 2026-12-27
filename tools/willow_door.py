"""Willow door and trapdoor textures (their own design, not a recoloured oak door).

Run: python tools/willow_door.py   (overwrites willow_door_top/bottom, willow_trapdoor and the door item)
Door top: an arched window in a frame, willow branches hanging down through it (wood lattice, see-through between).
Door bottom: vertical boards with a Z brace. Trapdoor: a board frame around a window of hanging branches.
"""
import os
import random

from PIL import Image

ROOT = os.path.join(os.path.dirname(__file__), "..", "src", "main", "resources", "assets", "altum", "textures")
BLOCK = os.path.join(ROOT, "block")
ITEM = os.path.join(ROOT, "item")

# Willow planks (168, 150, 104): a greenish tan; darker grain and frame, pale highlights.
PLANK = (168, 150, 104, 255)
GRAIN = (146, 128, 86, 255)
DARK = (112, 98, 64, 255)
EDGE = (88, 76, 50, 255)
LIGHT = (186, 170, 124, 255)
TWIG = (104, 92, 58, 255)
LEAF = (118, 148, 70, 255)
LEAF_LIGHT = (148, 178, 88, 255)
CLEAR = (0, 0, 0, 0)


def boards(img, x0, y0, x1, y1, r, vertical=True):
    """Plank boards with grain, a dark seam between boards every 5 pixels."""
    for y in range(y0, y1 + 1):
        for x in range(x0, x1 + 1):
            along, across = (y, x) if vertical else (x, y)
            seam = (across - (x0 if vertical else y0)) in (5, 10)
            if seam:
                c = DARK
            else:
                c = PLANK if r.random() > 0.18 else GRAIN
                if (along * 7 + across * 3) % 11 == 0:
                    c = LIGHT
            img.putpixel((x, y), c)


def frame(img, x0, y0, x1, y1):
    for x in range(x0, x1 + 1):
        img.putpixel((x, y0), EDGE)
        img.putpixel((x, y1), EDGE)
    for y in range(y0, y1 + 1):
        img.putpixel((x0, y), EDGE)
        img.putpixel((x1, y), EDGE)


def hanging_branches(img, x0, y0, x1, y1, r, arch=False):
    """A window: see-through, with willow twigs hanging from the top edge, leaves along them."""
    width = x1 - x0 + 1
    for y in range(y0, y1 + 1):
        for x in range(x0, x1 + 1):
            img.putpixel((x, y), CLEAR)
    if arch:
        # Rounded top of the window (wood fills the corners), outlined.
        for (dx, dy) in ((0, 0), (1, 0), (2, 0), (0, 1), (1, 1), (0, 2)):
            img.putpixel((x0 + dx, y0 + dy), PLANK)
            img.putpixel((x1 - dx, y0 + dy), PLANK)
        for (dx, dy) in ((3, 0), (2, 1), (1, 2), (0, 3)):
            img.putpixel((x0 + dx, y0 + dy - 1 if dy == 0 else y0 + dy - 1), DARK)
            img.putpixel((x1 - dx, y0 + dy - 1 if dy == 0 else y0 + dy - 1), DARK)
    starts = [x0 + 1 + i * 2 for i in range(max(1, (width - 1) // 2))]
    for sx in starts:
        x = sx
        length = r.randint(y1 - y0 - 2, y1 - y0)
        for i in range(length + 1):
            y = y0 + i
            if y > y1:
                break
            if x0 <= x <= x1:
                img.putpixel((x, y), TWIG)
                # Narrow leaves, two pixels long, alternating on either side of the twig.
                if i >= 2 and i % 3 == 2:
                    side = x - 1 if (i // 3) % 2 == 0 else x + 1
                    for k in (0, 1):
                        if x0 <= side <= x1 and y + k <= y1:
                            img.putpixel((side, y + k), LEAF_LIGHT if k == 0 else LEAF)
            # Twigs droop with a slight sway.
            if i > 2 and r.random() < 0.25:
                x += r.choice((-1, 1))
                x = max(x0, min(x1, x))


def door_top():
    r = random.Random(4101)
    img = Image.new("RGBA", (16, 16), CLEAR)
    # Door leaf is 3 pixels thick in the model; the texture covers the full face.
    boards(img, 0, 0, 15, 15, r)
    frame(img, 0, 0, 15, 15)
    # Arched window, a rail under it.
    hanging_branches(img, 3, 2, 12, 11, r, arch=True)
    frame_color = DARK
    for x in range(2, 14):
        img.putpixel((x, 1), frame_color)
        img.putpixel((x, 12), frame_color)
    for y in range(1, 13):
        img.putpixel((2, y), frame_color)
        img.putpixel((13, y), frame_color)
    for x in range(1, 15):
        img.putpixel((x, 14), LIGHT if x % 3 else GRAIN)
    return img


def door_bottom():
    r = random.Random(4102)
    img = Image.new("RGBA", (16, 16), CLEAR)
    boards(img, 0, 0, 15, 15, r)
    frame(img, 0, 0, 15, 15)
    # Z brace: two rails and a diagonal, each a dark line with a pale edge above it.
    for x in range(1, 15):
        img.putpixel((x, 2), LIGHT)
        img.putpixel((x, 3), EDGE)
        img.putpixel((x, 12), LIGHT)
        img.putpixel((x, 13), EDGE)
    for y in range(4, 12):
        x = 2 + int((y - 4) * 11 / 7)
        img.putpixel((x, y), EDGE)
        if x + 1 <= 14:
            img.putpixel((x + 1, y), LIGHT)
    # Wooden pegs at the ends of the rails.
    for (x, y) in ((2, 3), (13, 3), (2, 13), (13, 13)):
        img.putpixel((x, y), (70, 60, 40, 255))
    return img


def trapdoor():
    r = random.Random(4103)
    img = Image.new("RGBA", (16, 16), CLEAR)
    boards(img, 0, 0, 15, 15, r, vertical=False)
    frame(img, 0, 0, 15, 15)
    hanging_branches(img, 3, 3, 12, 12, r)
    for i in range(2, 14):
        img.putpixel((i, 2), DARK)
        img.putpixel((i, 13), DARK)
        img.putpixel((2, i), DARK)
        img.putpixel((13, i), DARK)
    return img


def door_item(top, bottom):
    """The inventory icon, drawn within the bounds of the vanilla ones (x 3..12, y 2..15) rather than squeezed from the
    door: the arched window with hanging willow twigs above, the Z-braced boards below, hinges on the left."""
    r = random.Random("willow door item")
    img = Image.new("RGBA", (16, 16), CLEAR)
    boards(img, 3, 2, 12, 15, r)
    frame(img, 3, 2, 12, 15)
    # Window: rows 4-7, rounded top corners, twigs hanging from the top.
    for y in range(4, 8):
        for x in range(5, 11):
            if y == 4 and x in (5, 10):
                continue
            img.putpixel((x, y), (54, 62, 48, 255))
    for x in range(6, 10):
        img.putpixel((x, 4), TWIG)
    for x, length in ((6, 3), (8, 2), (9, 3)):
        for y in range(5, 5 + length):
            img.putpixel((x, y), LEAF_LIGHT if y % 2 else LEAF)
    for x in range(4, 12):
        img.putpixel((x, 8), EDGE)
    # Z brace on the lower boards.
    for x in range(4, 12):
        img.putpixel((x, 10), DARK)
        img.putpixel((x, 14), DARK)
    for i in range(3):
        img.putpixel((6 + 2 * i, 13 - i), DARK)
        img.putpixel((7 + 2 * i, 13 - i), DARK)
    # Hinges and handle.
    for y in (4, 13):
        img.putpixel((3, y), (70, 70, 74, 255))
        img.putpixel((4, y), (96, 96, 100, 255))
    img.putpixel((11, 11), (70, 70, 74, 255))
    return img


def main():
    top = door_top()
    bottom = door_bottom()
    top.save(os.path.join(BLOCK, "willow_door_top.png"))
    bottom.save(os.path.join(BLOCK, "willow_door_bottom.png"))
    trapdoor().save(os.path.join(BLOCK, "willow_trapdoor.png"))
    door_item(top, bottom).save(os.path.join(ITEM, "willow_door.png"))
    print("wrote willow door, trapdoor and door item")


if __name__ == "__main__":
    main()
