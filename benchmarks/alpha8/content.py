"""Inventory blocks, biome cells and structure starts in the measured FULL chunks on disk."""
import argparse
import collections
import csv
import struct
import sys
import zlib
from pathlib import Path

import numpy as np

from report import HERE, measured

sys.path.append(str(HERE.parents[1] / "tools"))
from compare_chunks import read_nbt


def read_chunk(stream, x, z):
    stream.seek(4 * ((x & 31) + (z & 31) * 32))
    slot, = struct.unpack(">I", stream.read(4))
    if not slot:
        raise ValueError(f"Missing chunk ({x}, {z})")
    stream.seek((slot >> 8) * 4096)
    size, fmt = struct.unpack(">IB", stream.read(5))
    if fmt != 2:
        raise ValueError(f"Expected the benchmark's zlib region format at ({x}, {z})")
    data = read_nbt(zlib.decompress(stream.read(size - 1)))
    if (data["xPos"], data["zPos"]) != (x, z) or data["Status"].split(":")[-1] != "full":
        raise ValueError(f"Missing FULL data for ({x}, {z})")
    return data


def accumulate(container, counter, size, min_bits):
    names = [entry if isinstance(entry, str) else entry["Name"] for entry in container["palette"]]
    if len(names) == 1:
        counter[names[0]] += size
        return
    bits = max(min_bits, (len(names) - 1).bit_length())
    shifts = np.arange(64 // bits, dtype=np.uint64) * bits
    packed = np.asarray(container["data"], dtype=np.int64).view(np.uint64)
    ids = ((packed[:, None] >> shifts) & ((1 << bits) - 1)).reshape(-1)[:size]
    if ids.size != size or ids.max() >= len(names):
        raise ValueError("Invalid palette indices")
    for idx, count in enumerate(np.bincount(ids.astype(np.int32))):
        if count:
            counter[names[idx]] += int(count)


def inventory(world):
    sites = measured(HERE / "alpha7-build83.csv")
    regions = collections.defaultdict(list)
    for site in sites:
        for dx in range(-4, 5):
            for dz in range(-4, 5):
                x = int(site["center_chunk_x"]) + dx
                z = int(site["center_chunk_z"]) + dz
                regions[world / "region" / f"r.{x >> 5}.{z >> 5}.mca"].append((x, z))
    result = {k: collections.Counter() for k in ("block", "biome", "structure")}
    chunks = 0
    for region, positions in regions.items():
        with region.open("rb") as stream:
            for x, z in positions:
                chunk = read_chunk(stream, x, z)
                chunks += 1
                for name, start in chunk["structures"]["starts"].items():
                    if start["id"] != "INVALID":
                        result["structure"][name] += 1
                for section in chunk["sections"]:
                    if "block_states" in section:
                        accumulate(section["block_states"], result["block"], 4096, 4)
                    if "biomes" in section:
                        accumulate(section["biomes"], result["biome"], 64, 1)
    if chunks != 4860:
        raise ValueError(f"Found {chunks} chunks")
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("world", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    counts = inventory(args.world)
    with args.output.open("w", encoding="utf-8", newline="") as stream:
        writer = csv.writer(stream, lineterminator="\n")
        writer.writerow(["type", "id", "count"])
        for category, entries in counts.items():
            print(category, len(entries), sum(entries.values()))
            writer.writerows((category, key, value) for key, value in sorted(entries.items()))
