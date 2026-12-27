"""Terrain statistics of height samples made with /altum sample (any world: ours, vanilla, a datapack).

Usage: python tools/terrain_stats.py <sample.bin> [<sample.bin> ...] [--png <dir>]

For each sample: land share, land height above the sea (percentiles and a histogram), local relief (highest minus
lowest ground in windows of 1 and 4 km), slopes between neighbouring samples, and with --png a shaded relief map
(the same colours per height above the sea for every world, so maps of different worlds compare directly).
"""
import struct
import sys
import zlib

import numpy as np


def load(path):
    with open(path, "rb") as f:
        head = f.read(36)
        magic, version, cx, cz, radius, step, sea, min_y, side = struct.unpack(">4s8i", head)
        assert magic == b"EWHS", path
        h = np.frombuffer(f.read(), dtype=">i2").astype(np.float64).reshape(side, side)
    return dict(name=path.replace("\\", "/").split("/")[-1][:-4], cx=cx, cz=cz, radius=radius, step=step, sea=sea, h=h)


def window_relief(h, land, k):
    """Highest minus lowest ground in non-overlapping windows of k x k samples that are mostly land."""
    n = (h.shape[0] // k) * k
    hh = h[:n, :n].reshape(n // k, k, n // k, k)
    ll = land[:n, :n].reshape(n // k, k, n // k, k)
    share = ll.mean(axis=(1, 3))
    rel = hh.max(axis=(1, 3)) - hh.min(axis=(1, 3))
    return rel[share > 0.9]


def stats(s):
    h, sea, step = s["h"], s["sea"], s["step"]
    land = h >= sea
    e = h[land] - sea
    out = ["== %s: centre %d %d, radius %d, step %d, sea %d" % (s["name"], s["cx"], s["cz"], s["radius"], step, sea)]
    out.append("land %.1f%%" % (100 * land.mean()))
    q = np.percentile(e, [10, 25, 50, 75, 90, 99])
    out.append("height above sea: p10 %.0f  p25 %.0f  p50 %.0f  p75 %.0f  p90 %.0f  p99 %.0f  max %.0f" % (*q, e.max()))
    bins = [0, 5, 15, 30, 60, 100, 150, 200, 300, 400, 600, 800, 1000, 2000]
    hist, _ = np.histogram(e, bins=bins)
    out.append("histogram: " + "  ".join("%d-%d %.1f%%" % (bins[i], bins[i + 1], 100 * hist[i] / len(e)) for i in range(len(hist)) if hist[i]))
    for km in (1, 4):
        k = max(2, int(round(km * 1000 / step)))
        rel = window_relief(h, land, k)
        if len(rel):
            r = np.percentile(rel, [10, 50, 90])
            out.append("relief in %d km windows: p10 %.0f  p50 %.0f  p90 %.0f  (%d windows)" % (km, *r, len(rel)))
    # Slopes over about 16 blocks whatever the step (over 1-2 blocks whole-block heights only give 0 or 45 degrees).
    k = max(1, 16 // step)
    hs, ls = h[::k, ::k], land[::k, ::k]
    span = step * k
    gx = np.abs(np.diff(hs, axis=1)) / span
    gz = np.abs(np.diff(hs, axis=0)) / span
    g = np.concatenate([gx[ls[:, 1:] & ls[:, :-1]], gz[ls[1:, :] & ls[:-1, :]]])
    out.append("slope over %d blocks: flat (<3 deg) %.1f%%  gentle (3-15) %.1f%%  steep (15-35) %.1f%%  cliffs (>35) %.1f%%" % (
        span, 100 * (g < 0.05).mean(), 100 * ((g >= 0.05) & (g < 0.27)).mean(), 100 * ((g >= 0.27) & (g < 0.7)).mean(), 100 * (g >= 0.7).mean()))
    if step <= 4:
        # Steps: a jump between neighbours on otherwise gentle ground (the slope over 16 blocks around is low).
        k = max(1, 16 // step)
        jump = np.abs(np.diff(h, axis=1))
        around = np.abs(h[:, 2 * k:] - h[:, :-2 * k]) / (2 * k * step)
        jump = jump[:, k:k + around.shape[1]]
        mask = land[:, k:k + around.shape[1]]
        steps = (jump >= 5) & (around < 0.35) & mask
        out.append("steps (>=5 blocks between neighbours on gentle ground): %.3f%% of land" % (100 * steps.sum() / max(1, mask.sum())))
    return "\n".join(out)


def colour(e):
    """Height above the sea -> colour: water blue, lowland green, hills olive, mountains brown, high grey, snow white."""
    stops = [(-200, (10, 30, 90)), (-1, (60, 110, 180)), (0, (70, 140, 70)), (60, (120, 170, 80)), (150, (190, 180, 100)),
             (300, (150, 110, 70)), (500, (130, 120, 115)), (800, (200, 200, 200)), (1200, (255, 255, 255))]
    xs = np.array([p[0] for p in stops], dtype=np.float64)
    rgb = np.stack([np.interp(e, xs, [p[1][c] for p in stops]) for c in range(3)], axis=-1)
    return rgb


def png(s, path):
    h, sea, step = s["h"], s["sea"], s["step"]
    e = h - sea
    rgb = colour(e)
    # Hill shading from the north-west, scaled by the true slope.
    dx = np.gradient(h, axis=1) / step
    dz = np.gradient(h, axis=0) / step
    shade = np.clip(0.75 + 0.9 * (-dx - dz) / np.sqrt(2) / (1 + np.hypot(dx, dz)), 0.35, 1.25)
    shade[e < 0] = 1
    img = np.clip(rgb * shade[..., None], 0, 255).astype(np.uint8)
    hgt, wid = img.shape[:2]
    raw = b"".join(b"\x00" + img[y].tobytes() for y in range(hgt))
    def chunk(t, d):
        c = struct.pack(">I", len(d)) + t + d
        return c + struct.pack(">I", zlib.crc32(t + d) & 0xFFFFFFFF)
    data = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", wid, hgt, 8, 2, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(raw, 6)) + chunk(b"IEND", b"")
    with open(path, "wb") as f:
        f.write(data)


if __name__ == "__main__":
    args = sys.argv[1:]
    out_dir = None
    if "--png" in args:
        i = args.index("--png")
        out_dir = args[i + 1]
        args = args[:i] + args[i + 2:]
    for p in args:
        s = load(p)
        print(stats(s))
        if out_dir:
            png(s, "%s/%s.png" % (out_dir, s["name"]))
        print()
