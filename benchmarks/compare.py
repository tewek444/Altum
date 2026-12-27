"""Compare runs made with the same sites. Python 3.9+."""
import csv
from pathlib import Path
from statistics import median

root = Path(__file__).parent
files = [root / "results-seed42.csv", root / "alpha6/alpha5-repeat.csv",
         root / "alpha6/alpha6-check.csv", root / "alpha6/alpha6-build76.csv"]


def load(path):
    with path.open(encoding="utf-8-sig", newline="") as stream:
        return [r for r in csv.DictReader(stream) if r["warmup"] == "0"]


def keys(rows):
    return [tuple(r[k] for k in ("label", "biome", "center_chunk_x", "center_chunk_z",
                                  "radius_chunks", "chunks", "generator", "threads")) for r in rows]


def rates(rows):
    return [float(r["chunks_per_second"]) for r in rows]


baseline = load(files[0])
assert len(baseline) == 60 and all(r["chunks"] == "81" for r in baseline)
print("| Прогон | Секунды | Всего, ч/с | Медиана, ч/с | Минимум, ч/с | CPU мс/чанк | Ускорение по времени |")
print("|---|---:|---:|---:|---:|---:|---:|")
original = sum(float(r["seconds"]) for r in baseline)
for path in files:
    data = load(path)
    assert keys(data) == keys(baseline), path
    seconds = sum(float(r["seconds"]) for r in data)
    cpu = sum(float(r["cpu_ms_per_chunk"]) for r in data) / len(data)
    speeds = rates(data)
    print(f"| {path.stem} | {seconds:.2f} | {4860/seconds:.1f} | {median(speeds):.1f} | "
          f"{min(speeds):.1f} | {cpu:.1f} | {original/seconds:.2f}× |")
print("\n| Участки | Alpha5 | Alpha6 build.76 | Отношение медиан |")
print("|---|---:|---:|---:|")
for name in dict.fromkeys(r["label"] for r in baseline):
    old, new = (median(rates(r for r in group if r["label"] == name)) for group in (baseline, data))
    print(f"| {name} | {old:.1f} | {new:.1f} | {new/old:.2f}× |")
