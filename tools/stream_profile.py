"""Measure a running Studio session through adb. No installs, settings changes or logcat."""
import argparse
import csv
from pathlib import Path
import re
import shutil
import subprocess
import time

PACKAGE = "app.pocketgraph.studio"
BACKEND = "libstable_diffusion_core.so"


def match(text, pattern):
    m = re.search(pattern, text, re.MULTILINE)
    return int(m[1]) if m else None


def sample(ps, memory, battery, thermal):
    result = {}
    parents = set()
    rows = []
    for line in ps.splitlines():
        fields = line.split(maxsplit=3)
        if len(fields) != 4 or not all(i.isdecimal() for i in fields[:3]):
            continue
        pid, parent, rss = map(int, fields[:3])
        name = fields[3].split()[0].split("/")[-1]
        if name == PACKAGE or name.startswith(PACKAGE + ":"):
            parents.add(pid)
        rows.append((pid, parent, rss, name))
    app = [rss for pid, _, rss, _ in rows if pid in parents]
    native = [rss for _, parent, rss, name in rows if parent in parents and name == BACKEND]
    result["app_rss_kib"] = sum(app) if app else None
    result["backend_rss_kib"] = sum(native) if native else None
    result["system_available_kib"] = match(memory, r"^MemAvailable:\s*(\d+)")
    result["battery_tenths_c"] = match(battery, r"^\s*temperature:\s*(-?\d+)")
    result["thermal_status"] = match(thermal, r"^\s*Thermal Status:\s*(\d+)")
    return result


def self_test():
    ps = f"PID PPID RSS ARGS\n101 1 100 {PACKAGE}\n102 101 250 /data/lib/{BACKEND} --model private\n103 1 500 {BACKEND}\n"
    row = sample(ps, "MemAvailable:  1500 kB", "  temperature: 381", "Thermal Status: 2")
    assert list(row.values()) == [100, 250, 1500, 381, 2]
    assert all(v is None for v in sample("", "", "", "").values())
    print("Passed process ownership, RSS, temperature, thermal and missing-data checks")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--self-test", action="store_true")
    parser.add_argument("--adb", default=shutil.which("adb") or str(
        Path.home() / "AppData/Local/PocketGraph/sdk/platform-tools/adb.exe"))
    parser.add_argument("--serial")
    parser.add_argument("--seconds", type=int, default=600)
    parser.add_argument("--out", type=Path, default=Path("stream-profile.csv"))
    args = parser.parse_args()
    if args.self_test:
        self_test()
        raise SystemExit
    if not 1 <= args.seconds <= 14400:
        parser.error("Choose 1 to 14400 seconds")
    prefix = [args.adb] + (["-s", args.serial] if args.serial else [])

    def shell(*command):
        return subprocess.check_output(prefix + ["shell", *command], text=True, timeout=15, errors="replace")

    print("Sampling", shell("getprop", "ro.product.model").strip())
    with args.out.open("x", newline="", encoding="utf8") as output:
        start = time.monotonic()
        writer = None
        while time.monotonic() - start < args.seconds:
            tick = time.monotonic()
            row = sample(shell("ps", "-A", "-o", "PID,PPID,RSS,ARGS"),
                         shell("cat", "/proc/meminfo"), shell("dumpsys", "battery"),
                         shell("dumpsys", "thermalservice"))
            if writer is None:
                writer = csv.DictWriter(output, ["elapsed_s", *row])
                writer.writeheader()
            writer.writerow({"elapsed_s": round(tick - start, 2), **row})
            output.flush()
            time.sleep(max(0, min(tick + 3, start + args.seconds) - time.monotonic()))
