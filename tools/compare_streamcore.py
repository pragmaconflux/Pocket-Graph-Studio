"""Compare two local exports using ffmpeg-skill. No video or audio is uploaded."""
import argparse
import json
from pathlib import Path
import subprocess
import sys


def measure(tool, *args):
    result = subprocess.run([sys.executable, str(options.scripts / (tool + ".py")), *args, "--json"],
                            capture_output=True, timeout=600)
    if not result.stdout:
        raise SystemExit(result.stderr.decode(errors="replace"))
    data = json.loads(result.stdout)
    # check.py also tests platform delivery rules unrelated to this A/B measurement.
    if result.returncode and not data.get("checks"):
        raise SystemExit(data.get("error", result.stderr))
    return data


def inspect(path):
    meta = measure("probe", str(path.resolve(strict=True)))
    video, audio = meta.get("video"), meta.get("audio")
    if not video or not audio:
        raise SystemExit("Both clips need picture and audio")
    if any(track.get(k) is None for track in (video, audio) for k in ("duration", "start_time")):
        raise SystemExit("Track timing unavailable")
    return dict(width=video["width"], height=video["height"], fps=video["fps"],
                duration=video["duration"], audio_duration=audio["duration"],
                start_offset_ms=round(1000 * (audio["start_time"] - video["start_time"]), 2),
                duration_gap_ms=round(1000 * (audio["duration"] - video["duration"]), 2))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("sequential", type=Path)
    parser.add_argument("automatic", type=Path)
    parser.add_argument("--scripts", type=Path, default=Path.home() / ".agents/skills/ffmpeg-skill/scripts")
    options = parser.parse_args()
    a, b = inspect(options.sequential), inspect(options.automatic)
    if any(a[k] != b[k] for k in ("width", "height", "fps")) or abs(a["duration"] - b["duration"]) > .001:
        raise SystemExit("Match frame dimensions, frame rate and video duration before comparing")
    report = measure("check", str(options.automatic.resolve()), "--compare", str(options.sequential.resolve()),
                     "--expect-changed", "none", "--expect-audio-changed", "none")
    wanted = {"similarity", "change_scope", "audio_change_scope", "audio"}
    rows = {r["check"]: [r["status"], r["value"]] for r in report["checks"] if r["check"] in wanted}
    print(json.dumps(dict(sequential=a, automatic=b, measurements=rows), indent=2))
    if rows.keys() != wanted or any(r[0] != "PASS" for r in rows.values()) or any(
            abs(d[k]) > 150 for d in (a, b) for k in ("duration_gap_ms", "start_offset_ms")):
        raise SystemExit("Review differences, missing checks, silence or track timing above 150 ms")
