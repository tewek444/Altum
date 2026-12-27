"""Normalize and compare StageDigest runs. No code in this directory goes into the mod jar."""
import argparse
import csv
import gzip
from collections import Counter
from pathlib import Path

from report import HERE, measured

STAGES = {5: "noise", 6: "surface"}


def read_hashes(path):
    opener = gzip.open if path.suffix == ".gz" else open
    result = {stage: {} for stage in STAGES}
    with opener(path, "rt", encoding="utf-8-sig", newline="") as stream:
        for x, z, stage, value, *_ in csv.reader(stream):
            pos = int(x), int(z)
            hashes = result[int(stage)]
            if pos in hashes:
                raise ValueError(f"{path} has duplicate {stage} at {pos}")
            hashes[pos] = int(value, 16)
    return result


def normalize(data, path):
    with path.open("wb") as stream, gzip.GzipFile(fileobj=stream, mode="wb", mtime=0) as out:
        for stage, hashes in data.items():
            for (x, z), value in sorted(hashes.items()):
                out.write(f"{x},{z},{stage},{value:x}\n".encode("ascii"))


def compare(reference, candidate, name):
    sites = measured(HERE / "alpha7-build83.csv")
    points = Counter((int(r["center_chunk_x"]) + dx, int(r["center_chunk_z"]) + dz)
                     for r in sites for dx in range(-4, 5) for dz in range(-4, 5))
    if len(points) != 4860:
        raise ValueError("Unexpected overlap between measured chunks")
    failures = 0
    for stage, label in STAGES.items():
        a = reference[stage]
        b = candidate[stage]
        common = a.keys() & b.keys()
        mismatch = {pos for pos in common if a[pos] != b[pos]}
        covered = points.keys() & common
        print(f"{name},{label},{len(a)},{len(b)},{len(common)},{len(covered)},"
              f"{len(mismatch)},{len(mismatch & covered)}")
        for pos in sorted(mismatch)[:5]:
            print(f"  {pos} {a[pos]:x} != {b[pos]:x}")
        failures += len(mismatch) + len(points.keys() - common)
    return failures


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("candidate", type=Path)
    parser.add_argument("--baseline", type=Path, default=HERE / "stages-build83.csv.gz")
    parser.add_argument("--save", type=Path, help="Also retain a compact sorted copy of the input")
    args = parser.parse_args()
    data = read_hashes(args.candidate)
    if args.save:
        normalize(data, args.save)
    print("run,stage,baseline,candidate,common,measured,mismatch,measured_mismatch")
    raise SystemExit(bool(compare(read_hashes(args.baseline), data, args.candidate.name)))
