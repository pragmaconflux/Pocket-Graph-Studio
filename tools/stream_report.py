"""Summarize Studio measurement exports and completed StreamDeviceCheck renders without copying prompts, IDs or log text."""
import argparse
import csv
import re
import sys
from pathlib import Path

END = re.compile(r"^(serial|auto|draft|replay|parts|portrait|portrait720|shortTail) · (?:Clip ready|Motion draft ready)")
METRIC = re.compile(r"^v(\d+) · (.+?) · (\d+(?:\.\d+)?) s · min available (\d+) MiB · thermal (\d+)(?: · peak battery (\d+(?:\.\d+)?) °C)?$")
MODE = re.compile(r"(Sequential \((?:forced|previous pressure|device or headroom)\)|Prefetch · depth ([12])|Decoding cached draft|Encoding saved parts)(?: · map budget (\d+(?:\.\d+)?) GiB)?")
LAUNCH = re.compile(r"Launch headroom (-?\d+) MiB(?: · prefetch (ready|cooling needed|unsupported chip|unknown map size|short by (\d+) MiB|off by request|off after prior memory or heat pressure))?")
WAIT = re.compile(r"Time paused between parts (\d+) s")
COUNTS = re.compile(r"^(\d+) steps · (\d+(?:\.\d+)?) s stalled / (\d+(?:\.\d+)?) s · (\d+) overlapping loads$")
PHASE = re.compile(r"^Native execution (\d+(?:\.\d+)?) s · weight loading (\d+(?:\.\d+)?) s")
TIMING = re.compile(r"Backend ready (\d+) ms(?: · generation (\d+) ms)?(?: · encode (\d+) ms)?")
SIZE = re.compile(r"(?:^| · )([1-9]\d{0,4}) × ([1-9]\d{0,4}) · ([1-9]\d{0,5}) frames · seed \d+$")
TRACKS = re.compile(r"^Video (\d{1,12}) ms · sound (\d{1,12}) ms(?: · audio offset ([+-]?\d+(?:\.\d+)?) ms)?$")
DECODE = re.compile(r"^(Prompt encoding|Video decode|Audio decode) (\d+\.\d+) s$")
LABELS = {"Prompt encoding": "prompt_s", "Video decode": "video_decode_s", "Audio decode": "audio_decode_s"}
FIELDS = "run arch seconds min_available_mib peak_thermal peak_battery_c steps overlaps execution_s weights_s video_ms audio_ms conditioning_skipped prompt_s video_decode_s audio_decode_s audio_offset_ms".split()
FIELDS += "launch_mode prefetch_depth map_gib headroom_mib prefetch_reason short_mib paused_s stall_s step_s backend_ms generation_ms encode_ms width height frames audio_minus_video_ms resumed_parts second_segment_loads prompt_reuses".split()


def report_lines(lines):
    # Studio writes track durations before timings. Delay just that line until the
    # current report ends, keeping the previous comparison out of its counters.
    export = False
    tracks = None
    for raw in lines:
        line = raw.strip()
        heading = line.startswith("Pocket Graph Studio ")
        if heading or END.match(line) or line == "Previous run":
            if tracks:
                yield tracks
            tracks = None
            export = heading
        if export and TRACKS.fullmatch(line):
            tracks = line
        else:
            yield line
    if tracks:
        yield tracks


def read_runs(lines):
    row = None
    for line in report_lines(lines):
        line = line.strip()
        end = END.match(line)
        if line.startswith("Pocket Graph Studio "):
            row = {"run": "studio"}
        elif end:
            row = {"run": end[1]}
        elif row is not None:
            if line == "Previous run":
                row = None
            elif row["run"] == "studio" and (m := re.fullmatch(r"Render path (serial|auto|draft|parts|replay|recovery)", line)):
                row["run"] = m[1]
            elif m := SIZE.search(line):
                row.update(width=m[1], height=m[2], frames=m[3])
            elif m := METRIC.match(line):
                if "seconds" in row:
                    row = None
                    continue
                if mode := MODE.fullmatch(m[2]):
                    row.update(launch_mode=mode[1].split(" · ")[0], prefetch_depth=mode[2] or "0",
                               map_gib=mode[3] or "")
                row.update(arch=m[1], seconds=m[3], min_available_mib=m[4],
                           peak_thermal=m[5], peak_battery_c=m[6] or "")
            elif m := LAUNCH.fullmatch(line):
                row.update(headroom_mib=m[1], prefetch_reason=m[2] or "", short_mib=m[3] or "")
            elif m := re.fullmatch(r"Reused saved parts ([1-9]|10)", line):
                row["resumed_parts"] = m[1]
            elif m := re.fullmatch(r"Reused prompt ([1-9]) times?", line):
                row["prompt_reuses"] = m[1]
            elif m := re.fullmatch(r"Second-segment loads (\d{1,9})", line):
                row["second_segment_loads"] = m[1]
            elif m := WAIT.fullmatch(line):
                row["paused_s"] = m[1]
            elif m := re.fullmatch(r"Encode (\d+) ms", line):
                row["encode_ms"] = m[1]
            elif m := TIMING.fullmatch(line):
                row.update(backend_ms=m[1], generation_ms=m[2] or "", encode_ms=m[3] or "")
            elif m := COUNTS.match(line):
                row.update(steps=m[1], overlaps=m[4], stall_s=m[2], step_s=m[3])
            elif line == "Latent replay" or line.startswith("Latent replay · "):
                row.setdefault("steps", "0")
                row.setdefault("overlaps", "0")
                if "skipped prompt encoding" in line:
                    row["conditioning_skipped"] = "yes"
            elif m := DECODE.match(line):
                row[LABELS[m[1]]] = m[2]
            elif m := PHASE.match(line):
                row.update(execution_s=m[1], weights_s=m[2])
            elif m := TRACKS.match(line):
                if "seconds" in row:
                    row.update(video_ms=m[1], audio_ms=m[2], audio_offset_ms=m[3] or "")
                    row["audio_minus_video_ms"] = str(int(m[2]) - int(m[1]))
                    yield row
                row = None


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("logs", type=Path, nargs="+")
    args = parser.parse_args()
    out = csv.DictWriter(sys.stdout, FIELDS, lineterminator="\n")
    out.writeheader()
    for path in args.logs:
        with path.open(encoding="utf-8-sig") as f:
            rows = list(read_runs(f))
        if not rows:
            sys.exit("No completed render in " + path.name)
        out.writerows(rows)


if __name__ == "__main__":
    main()
