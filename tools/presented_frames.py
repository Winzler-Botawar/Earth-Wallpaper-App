"""Measure unique SurfaceFlinger presentation timestamps on the active Earth SurfaceView."""
import argparse
import shlex
import statistics
import subprocess
import time

parser = argparse.ArgumentParser()
parser.add_argument("--adb", default="adb")
parser.add_argument("--serial", required=True)
parser.add_argument("--package", required=True)
parser.add_argument("--seconds", type=int, default=10)
args = parser.parse_args()
if args.seconds < 1:
    parser.error("--seconds must be positive")

def shell(command):
    return subprocess.check_output(
        [args.adb, "-s", args.serial, "shell", command], encoding="utf-8", errors="replace"
    )

def timestamps(layer):
    values = set()
    for line in shell("dumpsys SurfaceFlinger --latency " + shlex.quote(layer)).splitlines():
        row = line.split()
        if len(row) == 3 and row[1].isdigit():
            stamp = int(row[1])
            if 0 < stamp < 2**63 - 1:
                values.add(stamp)
    return values

layers = [line for line in shell("dumpsys SurfaceFlinger --list").splitlines()
          if args.package in line and "SurfaceView" in line]
for layer in sorted(layers, key=lambda name: "(BLAST)" not in name):
    initial = timestamps(layer)
    if len(initial) > 1:
        break
else:
    raise SystemExit("No active SurfaceView with frame timestamps")

start = max(initial)
seen = {start}
for _ in range(args.seconds):
    time.sleep(1)
    seen.update(stamp for stamp in timestamps(layer) if stamp > start)
ordered = sorted(seen)
dt = sorted((later - earlier) / 1_000_000 for earlier, later in zip(ordered, ordered[1:]))
if not dt:
    raise SystemExit("No new frames were presented")
print(f"{len(dt)} frames / {sum(dt)/1000:.2f} s, {1000/statistics.mean(dt):.1f} FPS, "
      f"P95 {dt[int(.95*len(dt))]:.1f} ms")
