"""Validate complete SiteBenchmark runs against the original seed-42 manifest."""
from pathlib import Path
import csv
from statistics import median, mean

HERE = Path(__file__).resolve().parent
SITES = [row.split(";") for row in (HERE.parent / "sites-seed42.tsv").read_text(encoding="utf-8").splitlines()
         if row and not row.startswith("#")]


def measured(path):
    with path.open(encoding="utf-8-sig", newline="") as stream:
        rows = list(csv.DictReader(stream))
    if len(rows) != len(SITES) or len(rows) != 62:
        raise ValueError(f"{path.name} has {len(rows)} rows, expected 62")
    for n, (row, site) in enumerate(zip(rows, SITES), 1):
        keys = "label biome center_chunk_x center_chunk_z warmup".split()
        if [row[k] for k in keys] != site or int(row["run"]) != n or row["generator"] != "AltumChunkGenerator":
            raise ValueError(f"Different sites, generator or order in {path.name} row {n}")
        if (row["radius_chunks"], row["chunks"], row["threads"]) != ("4", "81", "16"):
            raise ValueError(f"Non-comparable parameters in {path.name} row {n}")
        if abs(float(row["chunks_per_second"]) * float(row["seconds"]) - 81) > 0.1:
            raise ValueError(f"Missing chunks or invalid timing in {path.name} row {n}")
    return [r for r in rows if r["warmup"] == "0"]


def summary(path, baseline):
    rows = measured(path)
    speeds = [float(row["chunks_per_second"]) for row in rows]
    seconds = sum(float(r["seconds"]) for r in rows)
    chunks = sum(int(r["chunks"]) for r in rows)
    cpu = mean(float(r["cpu_ms_per_chunk"]) for r in rows)
    structures = sum(r["structures"] != ref["structures"] for r, ref in zip(rows, baseline))
    return [path.stem, chunks, f"{seconds:.4f}", f"{chunks / seconds:.1f}", f"{median(speeds):.1f}",
            f"{min(speeds):.1f}", f"{max(speeds):.1f}", f"{cpu:.2f}", f"{cpu * chunks / (seconds * 1000):.2f}", structures]


if __name__ == "__main__":
    reference = measured(HERE / "alpha7-build83.csv")
    results = [summary(path, reference) for path in sorted(HERE.glob("alpha*.csv"))]
    with (HERE / "summary.csv").open("w", encoding="utf-8", newline="") as file:
        writer = csv.writer(file, lineterminator="\n")
        writer.writerow("run chunks seconds chunks_per_second median minimum maximum cpu_ms_per_chunk busy_cores changed_structure_sites".split())
        for row in results:
            print(*row)
            writer.writerow(row)
