"""Check structure pieces, including starts in the surrounding proto chunks."""
import collections
import csv
import hashlib
import json
from pathlib import Path
import struct
import sys
import zlib

from report import HERE, SITES

sys.path.append(str(HERE.parents[1] / "tools"))
from compare_chunks import read_nbt


def manifest(world):
    regions = collections.defaultdict(set)
    for _, _, cx, cz, _ in SITES:
        for x in range(int(cx) - 15, int(cx) + 16):
            for z in range(int(cz) - 15, int(cz) + 16):
                regions[world / "region" / f"r.{x >> 5}.{z >> 5}.mca"].add((x, z))
    pieces = {}
    seen = 0
    for path, points in regions.items():
        data = path.read_bytes()
        for x, z in points:
            pos = struct.unpack_from(">I", data, ((z & 31) * 32 + (x & 31)) * 4)[0]
            if not pos:
                raise ValueError(f"No data for requested chunk {x}, {z}")
            offset = (pos >> 8) * 4096
            size, fmt = struct.unpack_from(">IB", data, offset)
            if fmt != 2:
                raise ValueError(f"Expected zlib data at {x}, {z}")
            raw = zlib.decompress(data[offset + 5:offset + 4 + size])
            at = raw.find(b"\x0a\x00\x0astructures")
            if at < 0:
                raise ValueError(f"No structures tag at {x}, {z}")
            starts = read_nbt(raw[at:])["starts"]
            seen += 1
            for kind, start in starts.items():
                if start.get("id") == "INVALID":
                    continue
                children = start["Children"]
                canonical = json.dumps(children, sort_keys=True, default=bytes.hex, separators=(",", ":")).encode()
                pieces[x, z, kind] = len(children), hashlib.sha256(canonical).hexdigest()
    print("Inspected", seen, "chunks,", len(pieces), "starts,", sum(s for s, _ in pieces.values()), "pieces")
    return pieces


if __name__ == "__main__":
    entries = manifest(Path(sys.argv[1]))
    with Path(sys.argv[2]).open("w", encoding="utf-8", newline="") as stream:
        writer = csv.writer(stream, lineterminator="\n")
        writer.writerow("x z structure pieces sha256".split())
        for key in sorted(entries):
            writer.writerow([*key, *entries[key]])
