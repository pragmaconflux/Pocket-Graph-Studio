"""Summarize Studio measurement exports and completed StreamDeviceCheck renders without copying prompts, IDs or log text."""
import argparse
import csv
import json
import re
import sys
from pathlib import Path

END = re.compile(r"^(serial|auto|draft|replay|parts|portrait|portrait720|continuity|shortTail) · (?:Clip ready|Motion draft ready)")
METRIC = re.compile(r"^v(\d+) · (.+?) · (\d+(?:\.\d+)?) s · min available (\d+) MiB · thermal (\d+)(?: · peak battery (\d+(?:\.\d+)?) °C)?$")
MODE = re.compile(r"(Sequential \((?:forced|previous pressure|device or headroom)\)|Prefetch · depth ([12])|Decoding cached draft|Encoding saved parts|Encoding saved frames)(?: · map budget (\d+(?:\.\d+)?) GiB)?")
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
FIELDS += "launch_mode prefetch_depth map_gib headroom_mib prefetch_reason short_mib paused_s stall_s step_s backend_ms generation_ms encode_ms width height frames audio_minus_video_ms resumed_parts second_segment_loads prompt_reuses render_total_ms render_wait_ms render_timing wall_ms packed_sampling packed_decode precise_audio".split()


FIELDS += ["source_width", "source_height", "scaling", "tiled_audio", "decoder_tiles", "ten_second_wall_goal", "fused_modulation", "fused_residual", "half_rope", "refiner_reuses", "direct_values", "row_merge", "audio_conv"]
SOURCE = re.compile(r"Source ([1-9]\d{0,3}) × ([1-9]\d{0,3}) · scaling (native|More detail|Balanced|Faster)")
SINGLE = re.compile(r"Single pass (DETAIL|BALANCED|FAST) source \(([1-9]\d{0,3}), ([1-9]\d{0,3})\) output \(([1-9]\d{0,3}), ([1-9]\d{0,3})\), reduced copies (?:true|false), precise audio (?:true|false)")
QUALITY = {"DETAIL":"More detail", "BALANCED":"Balanced", "FAST":"Faster"}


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


def ten_second_wall_goal(row):
    # Require a whole, timed generation. A partial, replay, or export-only
    # result cannot qualify based on the final attempt alone.
    if (row.get("frames") != "240" or row.get("render_timing") != "complete"
            or not row.get("wall_ms") or int(row.get("steps", 0)) == 0
            or row["run"] in {"draft", "replay", "recovery", "edit"}
            or not 9999 <= int(row["video_ms"]) <= 10001
            or abs(int(row["audio_minus_video_ms"])) > 100):
        return ""
    elapsed, wait, wall = (int(row[k]) for k in ("render_total_ms", "render_wait_ms", "wall_ms"))
    if elapsed <= 0 or not 0 <= wait <= elapsed <= wall:
        return ""
    return "within" if wall <= 900_000 else "over"


EDIT = re.compile(r"Quick edit output \(([1-9]\d{2,3}), ([1-9]\d{2,3})\) from "
                  r"\(([1-9]\d{2,3}), ([1-9]\d{2,3})\), identical raw tracks")


def read_runs(lines, *, include_edits=False):
    row = None
    pending_source = None
    for line in report_lines(lines):
        line = line.strip()
        end = END.match(line)
        if line.startswith("Pocket Graph Studio "):
            pending_source = None
            row = {"run": "studio"}
        elif line.startswith("Single pass "):
            pending_source = SINGLE.fullmatch(line)
        elif include_edits and (m := EDIT.fullmatch(line)):
            pending_source = None
            row = {"run": "edit", "source_width": m[3], "source_height": m[4]}
        elif line.startswith("544 x 960 continuity test") or "StreamCore check failed" in line:
            pending_source = None
        elif end:
            row = {"run": end[1]}
            if end[1] not in ("continuity", "replay"):
                pending_source = None
        elif row is not None:
            if line == "Previous run":
                row = None
            elif row["run"] == "studio" and (m := re.fullmatch(r"Render path (serial|auto|draft|parts|replay|recovery)", line)):
                row["run"] = m[1]
            elif m := SOURCE.fullmatch(line):
                row.update(source_width=m[1], source_height=m[2], scaling=m[3])
            elif m := SIZE.search(line):
                row.update(width=m[1], height=m[2], frames=m[3])
                if pending_source and (pending_source[4], pending_source[5]) == (m[1], m[2]):
                    row.update(source_width=pending_source[2], source_height=pending_source[3],
                               scaling=QUALITY[pending_source[1]])
                pending_source = None
            elif m := METRIC.match(line):
                if "seconds" in row:
                    row = None
                    continue
                if mode := MODE.fullmatch(m[2]):
                    row.update(launch_mode=mode[1].split(" · ")[0], prefetch_depth=mode[2] or "0",
                               map_gib=mode[3] or "")
                row.update(arch=m[1], seconds=m[3], min_available_mib=m[4],
                           peak_thermal=m[5], peak_battery_c=m[6] or "")
            elif m := re.fullmatch(r"Render total (\d+) ms · waiting (\d+) ms · (partial|complete)(?: · wall (\d+) ms)?", line):
                row.update(render_total_ms=m[1], render_wait_ms=m[2], render_timing=m[3], wall_ms=m[4] or "")
            elif m := re.fullmatch(r"Fitted decoder tiles (18x14|14x18|20x12|12x20|22x11|11x22|24x10)", line):
                row["decoder_tiles"] = m[1]
            elif line == "H3 text refiner staged 1 reused 3 bypassed 0":
                row["refiner_reuses"] = "3"
            elif line == "H3 direct value cast selected":
                row["direct_values"] = "yes"
            elif line == "H3 row merge selected":
                row["row_merge"] = "yes"
            elif line == "H3 split-half rotations selected":
                row["half_rope"] = "yes"
            elif line == "Fused H3 modulation selected":
                row["fused_modulation"] = "yes"
            elif line == "Fused H3 residual selected":
                row["fused_residual"] = "yes"
            elif line == "Reduced copies selected for sampling":
                row["packed_sampling"] = "yes"
            elif line == "Reduced copies selected for video decode":
                row["packed_decode"] = "yes"
            elif line == "High precision audio filters selected":
                row["precise_audio"] = "yes"
            elif line == "Full precision sound output selected":
                row["audio_conv"] = "yes"
            elif line == "Full precision sound output partial":
                row["audio_conv"] = "partial"
            elif line == "Tiled audio activation selected":
                row["tiled_audio"] = "yes"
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
            elif line == "Saved frames used, skipped prompt encoding and decoding":
                row.update(steps="0", overlaps="0", conditioning_skipped="yes")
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
                    row['ten_second_wall_goal'] = ten_second_wall_goal(row)
                    yield row
                row = None


def quick_edit(lines):
    """Only the independent decoder/export timing of a successful resize."""
    lines = [s.strip() for s in lines]
    runs = list(read_runs(lines, include_edits=True))
    markers = [(i, m) for i, line in enumerate(lines) if (m := EDIT.fullmatch(line))]
    if (len(runs) != 2 or len(markers) != 1 or lines.count("StreamCore check passed") != 1
            or any("StreamCore check failed" in s for s in lines)):
        raise ValueError("Expected a successful generation and one verified edit")
    initial, edit = runs
    index, marker = markers[0]
    if (initial["run"] != "continuity" or not initial.get("ten_second_wall_goal")
            or initial.get("steps") != "4" or initial.get("conditioning_skipped")
            or initial.get("resumed_parts") or edit["run"] != "edit"
            or edit.get("conditioning_skipped") != "yes" or edit.get("steps") != "0"
            or "0 diffusion steps" not in lines[index:]
            or "prompt_s" in edit or edit.get("render_timing") != "complete"):
        raise ValueError("Quick edit must skip both the prompt and sampling")
    if edit.get("launch_mode") == "Encoding saved frames" or "Retained frame resize requested" in lines:
        if (edit.get("launch_mode") != "Encoding saved frames"
                or "Saved frames used, skipped prompt encoding and decoding" not in lines[index:]
                or not edit.get("encode_ms") or any(k in edit for k in
                    ("video_decode_s", "audio_decode_s", "generation_ms", "backend_ms"))):
            raise ValueError("Expected export only from retained video and sound")
    expected = (marker[1], marker[2])
    if ((initial.get("source_width"), initial.get("source_height")) != (marker[3], marker[4])
            or (edit.get("width"), edit.get("height")) != expected
            or (initial.get("width"), initial.get("height")) == expected
            or int(marker[3]) > int(marker[1]) or int(marker[4]) > int(marker[2])
            or not initial.get("scaling") or initial["arch"] != edit["arch"]):
        raise ValueError("Unexpected source or destination")
    required = ("frames", "video_ms", "audio_ms")
    decoder = ("decoder_tiles", "precise_audio", "tiled_audio")
    if edit.get("launch_mode") != "Encoding saved frames":
        required += decoder
    elif any(edit.get(k) for k in decoder):
        raise ValueError("Unexpected decoder in export-only edit")
    for key in required:
        if initial.get(key) != edit.get(key):
            raise ValueError("Resize changed " + key)
    seeds = [s.rsplit(" ", 1)[-1] for s in lines if SIZE.search(s)]
    if len(seeds) != 2 or seeds[0] != seeds[1]:
        raise ValueError("Expected the same seed on both clips")
    elapsed = int(edit.get("render_total_ms") or 0)
    if (not 0 <= int(edit.get("render_wait_ms") or 0) <= elapsed <= int(edit.get("wall_ms") or 0)
            or elapsed == 0 or not edit.get("audio_offset_ms") or abs(float(edit["audio_offset_ms"])) > 100):
        raise ValueError("Incomplete edit timing")
    files = [i for i,s in enumerate(lines) if re.fullmatch(
        r"Edited clip check-edit-" + "x".join(expected) + r"\.mp4 [1-9]\d*",s)]
    if len(files) != 1 or not index < files[0] < lines.index("StreamCore check passed"):
        raise ValueError("Missing edited file")
    edit["scaling"] = initial["scaling"]
    return edit


# Actual phone codecs, synthetic input. Never assign an inference time or
# count these as passing the full ten-second generation target.
SYNTHETIC = re.compile(
    r"Synthetic export (DETAIL|BALANCED|FAST) source (\d{3,4}) x (\d{3,4}) output (\d{3,4}) x (\d{3,4}) "
    r"240 frames, resize and encode (\d+) ms, with audio and trim (\d+) ms, (\d+) bytes, (Video .*)")
EXPORT_FIELDS = ("run", "scaling", "source_width", "source_height", "width", "height", "frames",
                 "resize_encode_ms", "export_ms", "bytes", "video_ms", "audio_ms", "audio_offset_ms")


# This diagnostic runs no inference and measures neither ten-second export
# time nor audio. Its duration includes creating, decoding and checking a file.
SWEEP_FIELDS = ("index", "source_width", "source_height", "width", "height",
                "encoder", "frames", "fps", "endpoint_checks", "whole_check_ms")
SWEEP_LINE = re.compile(r"AVC frames (\d+) of (\d+) source (\d+)x(\d+) output (\d+)x(\d+) verified 4 in (\d+) ms")


def size_sweep(logs):
    grid = range(384, 1345, 32)
    sizes = [(w, h) for w in grid for h in grid if w*h <= 768*1344] + [(720, 1280), (1280, 720)]
    results = {}
    for log in logs:
        lines = [line.strip() for line in log if line.strip()]
        if (not lines or lines[-1] != "StreamCore check passed" or
                lines.count("StreamCore check passed") != 1 or
                any("StreamCore check failed" in line for line in lines)):
            raise ValueError("Expected one completed size sweep per log")
        previous = None
        count = 0
        for n, line in enumerate(lines):
            if not line.startswith("AVC frames "):
                continue
            sample = SWEEP_LINE.fullmatch(line)
            if not sample or n < 2:
                raise ValueError("Invalid frame verification")
            encoder = re.fullmatch(r"encoder ([a-zA-Z][a-zA-Z0-9._-]*)", lines[n-2])
            if not encoder or not re.fullmatch(r"encoded \d+ KB, 4 frames at 24 fps", lines[n-1]):
                raise ValueError("Missing AVC encoder or frame rate")
            idx, total, sw, sh, w, h, ms = map(int, sample.groups())
            if (total != len(sizes) or idx >= total or (w, h) != sizes[idx] or idx in results or
                    (previous is not None and idx != previous+1) or ms < 1 or
                    min(sw, sh) < 160 or sw > w or sh > h or sw % 32 or sh % 32 or sw*sh > 288*512):
                raise ValueError("Unexpected AVC index, dimensions or time")
            previous = idx
            count += 1
            results[idx] = dict(zip(SWEEP_FIELDS, (idx, sw, sh, w, h, encoder[1], 4, 24, 2, ms)))
        if not 1 <= count <= 256:
            raise ValueError("Expected 1 to 256 frame checks per sweep")
    if not results:
        raise ValueError("No verified frames")
    return [results[i] for i in sorted(results)]


def export_checks(lines):
    rows, seen = [], set()
    passed = False
    for line in lines:
        line = line.strip()
        if line == "StreamCore check passed":
            passed = True
        if "StreamCore check failed" in line:
            raise ValueError("Device check failed")
        if not line.startswith("Synthetic export "):
            continue
        m = SYNTHETIC.fullmatch(line)
        if passed or not m or not (tracks := TRACKS.fullmatch(m[9])):
            raise ValueError("Invalid synthetic export row")
        sw, sh, w, h, encode, export, size = map(int, m.groups()[1:8])
        if ((m[1], w, h) in seen or min(sw, sh) < 160 or sw % 32 or sh % 32 or
                sw > w or sh > h or not 0 < encode <= export or size < 1 or
                tracks[1] != "10000" or abs(int(tracks[2]) - 10000) > 100 or
                tracks[3] is None or abs(float(tracks[3])) > 100):
            raise ValueError("Repeated size, invalid timing, or incomplete export")
        seen.add((m[1], w, h))
        rows.append(dict(zip(EXPORT_FIELDS, ("synthetic", QUALITY[m[1]], sw, sh, w, h, 240,
                                             encode, export, size, *tracks.groups()))))
    if not rows or not passed:
        raise ValueError("No completed synthetic export check")
    return rows


def compare_exports(before, after):
    """Match two synthetic sweeps exactly. Never combine them with inference."""
    def sweep(lines):
        lines = [line.strip() for line in lines]
        if lines.count("StreamCore check passed") != 1:
            raise ValueError("Expected a single successful export check")
        rows = export_checks(lines)
        marked = []
        for line in lines[:lines.index("StreamCore check passed")]:
            if line.startswith("Sharper resize "):
                match = re.fullmatch(r"Sharper resize direct RGB (\d+)x(\d+)", line)
                if not match:
                    raise ValueError("Unknown or fallback resize path")
                marked.append(tuple(map(int, match.groups())))
        expected = [(r["width"], r["height"]) for r in rows
                    if (r["width"],r["height"]) != (r["source_width"],r["source_height"])]
        if marked and marked != expected:
            raise ValueError("Direct resize markers do not cover the scaled exports")
        return rows, set(marked)

    a, old = sweep(before)
    b, new = sweep(after)
    fields = ("scaling", "source_width", "source_height", "width", "height", "frames")
    if len(a) != len(b):
        raise ValueError("Different export counts")
    result = []
    for base, trial in zip(a, b):
        if any(base[k] != trial[k] for k in fields):
            raise ValueError("Expected the same source, output, order and quality")
        dims = trial["width"], trial["height"]
        no_scale = dims == (trial["source_width"], trial["source_height"])
        def path(markers):
            return "native size" if no_scale else ("direct" if dims in markers else "unmarked")
        result.append(dict({k: base[k] for k in fields},
            before_path=path(old), after_path=path(new),
            before_encode_ms=base["resize_encode_ms"], after_encode_ms=trial["resize_encode_ms"],
            before_export_ms=base["export_ms"], after_export_ms=trial["export_ms"],
            change_ms=trial["export_ms"]-base["export_ms"],
            change_pct=round(100*(trial["export_ms"]/base["export_ms"] - 1), 2)))
    return result


def compare_renders(before, after):
    """Compare two fresh runs. Confirm the prompt and model separately."""
    def record(lines):
        lines = [s.strip() for s in lines if s.strip()]
        if (not lines or lines[-1] != "StreamCore check passed" or
                lines.count("StreamCore check passed") != 1 or
                any("StreamCore check failed" in s or "exclude from paired timing" in s or
                    s.startswith(("Captured sample SHA256", "Quick edit", "Decoder replay,",
                                  "Decoder PCM", H3_HEADER)) for s in lines)):
            raise ValueError("Use successful full renders without captures, edits or profiling")
        results = list(read_runs(lines, include_edits=True))
        declarations = [s for s in lines if s.startswith("Single pass ")]
        if len(results) != 1 or len(declarations) != 1:
            raise ValueError("Expected one single-pass result")
        row = results[0]
        plan = SINGLE.fullmatch(declarations[0])
        if (not plan or row["run"] != "continuity" or row.get("steps") != "4" or
                row.get("resumed_parts") or row.get("conditioning_skipped") or
                not row.get("ten_second_wall_goal") or
                any(row.get(k) != plan[i] for i,k in enumerate(
                    ("source_width","source_height","width","height"), 2))):
            raise ValueError("Expected a fresh 10-second, four-step generation at the declared size")

        def one(pattern):
            hits = [m for s in lines if (m := re.fullmatch(pattern, s))]
            if len(hits) != 1:
                raise ValueError("Missing or repeated seed or track digest")
            return hits[0][1]

        row["seed"] = one(row["width"] + " × " + row["height"] + r" · 240 frames · seed ([1-9]\d*)")
        for key in ("video","audio"):
            row[key] = one("Raw " + key + " SHA256 ([0-9a-f]{64})")
        for request, key in (("H3 direct value cast", "direct_values"), ("H3 row merge", "row_merge"),
                             ("H3 split-half rotations", "half_rope"), ("Full precision sound output", "audio_conv"),
                             ("Fused H3 modulation", "fused_modulation"), ("Fused H3 modulation", "fused_residual")):
            if (request+" requested" in lines) != (row.get(key) == "yes"):
                raise ValueError("Inconsistent trial marker for " + key)
        if (("H3 text refiner reuse requested" in lines) != (row.get("refiner_reuses") == "3") or
                ("Fitted decoder tiles requested" in lines) != bool(row.get("decoder_tiles")) or
                ("reduced copies true" in plan[0]) != (row.get("packed_sampling") == "yes") or
                ("precise audio true" in plan[0]) != (row.get("precise_audio") == "yes") or
                row.get("audio_conv") == "partial" or
                (row.get("audio_conv") and not row.get("tiled_audio"))):
            raise ValueError("Unconfirmed processing settings")
        return row

    a, b = record(before), record(after)
    match = ("arch", "seed", "width", "height", "source_width", "source_height",
             "frames", "video_ms", "audio_ms", "scaling", "steps")
    for key in match:
        if not a.get(key) or a[key] != b.get(key):
            raise ValueError("Mismatched " + key)
    timing = {}
    for key in ("wall_ms", "render_wait_ms", "prompt_s", "step_s",
                "video_decode_s", "audio_decode_s", "encode_ms"):
        if key not in a or key not in b:
            raise ValueError("Missing " + key)
        unit = 1000 if key.endswith("_ms") else 1
        first, second = float(a[key])/unit, float(b[key])/unit
        timing[key.replace("_ms","_s")] = dict(before=first, after=second, change=round(second-first, 3))
    settings = ("decoder_tiles", "precise_audio", "tiled_audio", "audio_conv", "packed_sampling",
                "packed_decode", "fused_modulation", "fused_residual", "direct_values", "row_merge",
                "half_rope", "refiner_reuses", "launch_mode", "prefetch_depth", "map_gib")
    return dict(times=timing, matched={k:a[k] for k in match},
                identical_raw_video=a["video"]==b["video"], identical_raw_audio=a["audio"]==b["audio"],
                processing_changes={k:[a.get(k), b.get(k)] for k in settings if a.get(k)!=b.get(k)},
                conditions=[{k:r.get(k) for k in ("min_available_mib","peak_thermal","peak_battery_c")}
                            for r in (a,b)])


def compare_decoders(original, replay, *, both_replays=False):
    """Require the same sampled tensor before comparing decoder work, never render speed."""
    def record(lines, expected):
        rows = list(read_runs(lines))
        if (len(rows) != 1 or rows[0]["run"] != expected or
                lines.count("StreamCore check passed") != 1 or
                any("StreamCore check failed" in line for line in lines)):
            raise ValueError("Expected one successful " + expected + " run")
        row = rows[0]
        if expected == "replay":
            if row.get("conditioning_skipped") != "yes" or row.get("steps") != "0":
                raise ValueError("The decoder replay must skip sampling and prompt encoding")
            marker = r"Decoder replay, no new sampling · SHA256 ([0-9a-f]{64})"
        else:
            if int(row.get("steps", "0")) <= 0 or "conditioning_skipped" in row:
                raise ValueError("The original must include sampling")
            marker = r"Captured sample SHA256 ([0-9a-f]{64}), [1-9]\d* bytes"

        def digest(pattern):
            matches = [m[1] for line in lines if (m := re.fullmatch(pattern, line))]
            if len(matches) != 1:
                raise ValueError("Missing or repeated comparison hash")
            return matches[0]

        return (row, digest(marker), digest(r"Raw video SHA256 ([0-9a-f]{64})"),
                digest(r"Raw audio SHA256 ([0-9a-f]{64})"))

    a, a_key, av, aa = record(original, "replay" if both_replays else "continuity")
    b, b_key, bv, ba = record(replay, "replay")
    if a_key != b_key:
        raise ValueError("Different sampled tensors")
    for key in ("source_width", "source_height", "frames", "width", "height", "video_ms", "audio_ms"):
        if not a.get(key) or a[key] != b.get(key):
            raise ValueError("Missing or different " + key)
    def times(key):
        if not a.get(key) or not b.get(key):
            raise ValueError("Missing " + key)
        first, second = float(a[key]), float(b[key])
        return dict(original=first, replay=second, change=round(second-first, 2))
    def audio_mode(row):
        if row.get("audio_conv"):
            if (row["audio_conv"] != "yes" or row.get("precise_audio") != "yes" or
                    row.get("tiled_audio") != "yes"):
                raise ValueError("Incomplete final audio convolution")
            return "precision-tiled-output"
        if row.get("precise_audio") == "yes":
            return "precision-tiled" if row.get("tiled_audio") == "yes" else "precision-split"
        if row.get("tiled_audio") == "yes":
            raise ValueError("Tiled audio without precision marker")
        return "standard"

    return dict(same_sample=True, both_replays=both_replays,
                original_audio=audio_mode(a), replay_audio=audio_mode(b),
                identical_raw_video=av == bv, identical_raw_audio=aa == ba,
                original_fitted_tiles=a.get("decoder_tiles"), replay_fitted_tiles=b.get("decoder_tiles"),
                audio_decode_s=times("audio_decode_s"), video_decode_s=times("video_decode_s"))


MOSS_FIELDS = ["image", "size", "operation", "microseconds", "measured_share_pct"]


def moss_profile(lines):
    """Completed MOSS diagnostic series only. Never return unparsed log contents."""
    times = {}
    images = []
    requested = passed = False
    size = None
    for raw in lines:
        line = raw.strip()
        if "StreamCore check failed" in line:
            raise ValueError("MOSS run failed")
        if passed and line.startswith(("MOSS ", "StreamCore check", "Run ")):
            raise ValueError("Only one MOSS run per input is supported")
        if line == "MOSS operation profile requested":
            if requested:
                raise ValueError("Duplicate profile")
            requested = True
        elif line == "StreamCore check passed":
            passed = True
        elif line in ("512 px · cold / warm", "1024 px · cold / warm / changed prompt"):
            if size is not None:
                raise ValueError("Duplicate series")
            size = int(line.split()[0])
        elif m := re.match(r"Run ([1-3]) · \d+(?:\.\d+)? s · ", line):
            images.append(int(m[1]))
        elif line.startswith("MOSS sampling "):
            m = re.fullmatch(r"MOSS sampling ([1-3]) ([A-Z][A-Z_0-9]{0,47}) ([1-9]\d{0,11}) us", line)
            if not m or not requested:
                raise ValueError("Invalid MOSS operation")
            ops = times.setdefault(int(m[1]), {})
            if m[2] in ops:
                raise ValueError("Duplicate MOSS operation")
            ops[m[2]] = int(m[3])
    expected = [1, 2, 3] if size == 1024 else [1, 2]
    if not size or not passed or not requested or images != expected or sorted(times) != expected:
        raise ValueError("Incomplete MOSS profile")
    return [dict(image=i, size=size, operation=op, microseconds=us,
                 measured_share_pct=round(100 * us / sum(times[i].values()), 3))
            for i in expected
            for op, us in sorted(times[i].items(), key=lambda pair: (-pair[1], pair[0]))]


H3_FIELDS = ["phase", "rank", "operation", "calls", "seconds", "measured_share_pct"]
H3_HEADER = "NPU time by op for this launch (matmuls by weight size, attention by its keys)"
H3_SECTION = re.compile(r"(DiT|text encoder|decode|audio decode): (\d{1,6}\.\d\d) s on the NPU in "
                        r"([1-9]\d{0,8}) ops(?:, \d{1,6}\.\d s with the rest of it)?")
H3_OP = re.compile(r"(\d{1,6}\.\d\d) s +([1-9]\d{0,8})x +\d+ M cycles(?: +\d+-\d+ MHz)? +(.+)")


def h3_profile(lines):
    """Read the rounded OpTotals rows. Never copy kernel names, dimensions or prompts."""
    lines = [s.strip() for s in lines]
    runs = list(read_runs(lines))
    if (len(runs) != 1 or runs[0]["run"] != "continuity" or not runs[0].get("ten_second_wall_goal")
            or runs[0].get("steps") != "4" or runs[0].get("resumed_parts")
            or lines.count(H3_HEADER) != 1 or lines.count("StreamCore check passed") != 1
            or any("StreamCore check failed" in s for s in lines)):
        raise ValueError("Need one completed, profiled single-pass generation")
    headings = {"DiT":"sampling", "text encoder":"text", "decode":"picture", "audio decode":"sound"}
    result = []
    seen = set()
    i = lines.index(H3_HEADER) + 1
    end = lines.index("StreamCore check passed")
    while i < end and (section := H3_SECTION.fullmatch(lines[i])):
        stage = headings[section[1]]
        total = int(section[2].replace(".", ""))
        count = int(section[3])
        # A phase running on CPU can include a tiny NPU setup operation.
        # Its hundredth-second display rounds down to zero. Keep the call
        # count and leave percentages undefined for those measured rows.
        if stage in seen or (not total and stage == "sampling"):
            raise ValueError("Invalid NPU phase")
        seen.add(stage)
        i += 1
        used = calls = n = 0
        while i < end and (op := H3_OP.fullmatch(lines[i])):
            n += 1
            if n > (11 if stage == "sampling" else 3):
                raise ValueError("Too many operation summaries")
            i += 1
            elapsed = int(op[1].replace(".", ""))
            used += elapsed
            calls += int(op[2])
            family = op[3].split()[0]
            if not re.fullmatch(r"[A-Z][A-Z_0-9]{0,47}", family):
                family = "OTHER"
            result.append(dict(phase=stage, rank=n, operation=family, calls=int(op[2]),
                               seconds=op[1],
                               measured_share_pct=round(100 * elapsed / total, 2) if total else None))
        # Total and individual entries were rounded separately to 0.01 s.
        if calls != count or (not total and used) or 2 * abs(used - total) > n + 1:
            raise ValueError("NPU row totals disagree")
    if ("sampling" not in seen or any(H3_SECTION.fullmatch(s) or H3_OP.fullmatch(s)
                                     for s in lines[i:])):
        raise ValueError("Incomplete H3 profile")
    return result


PCM_FIELDS = ["presence_pct", "upper_pct", "peak", "overloads", "probe_ms"]


def pcm_profile(lines):
    """Only the decoder's verified stereo PCM. No input identifiers leave the log."""
    lines = [s.strip() for s in lines]
    headers = [i for i,s in enumerate(lines) if s == "Decoder PCM check requested"]
    samples = [i for i,s in enumerate(lines) if s.startswith("Decoder PCM presence ")]
    hashes = [i for i,s in enumerate(lines) if re.fullmatch(r"Raw audio SHA256 [0-9a-f]{64}",s)]
    completed = [i for i,s in enumerate(lines) if s == "StreamCore check passed"]
    rows = list(read_runs(lines))
    if (any(len(v) != 1 for v in (headers,samples,hashes,completed)) or
            not headers[0] < hashes[0] < samples[0] < completed[0] or
            any("StreamCore check failed" in s for s in lines) or len(rows) != 1 or
            rows[0].get("run") not in {"continuity","replay"} or rows[0].get("frames") != "240" or
            rows[0].get("video_ms") != "10000" or rows[0].get("audio_ms") != "10000"):
        raise ValueError("Need a completed ten-second PCM probe")
    match = re.fullmatch(r"Decoder PCM presence (\d{1,3}\.\d{6}) pct upper (\d{1,3}\.\d{6}) pct "
                         r"peak (\d{1,39}\.\d{6}) overloads (\d{1,6}) checked in (\d{1,8}) ms", lines[samples[0]])
    if (not match or float(match[1])+float(match[2])>100.000001 or int(match[4])>640000 or
            int(match[5]) > int(rows[0].get("wall_ms") or 0)):
        raise ValueError("Invalid PCM measurements")
    return dict(zip(PCM_FIELDS,match.groups()))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("logs", type=Path, nargs="+")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--quick-edit", action="store_true", help="Verified resize only, excluding initial generation")
    mode.add_argument("--pcm-profile", action="store_true", help="Ten-second decoder sound levels before AAC")
    mode.add_argument("--h3-profile", action="store_true", help="Single-pass H3 accelerator timings by phase")
    mode.add_argument("--moss-profile", action="store_true", help="Per-image NPU sampling operations only")
    mode.add_argument("--size-sweep", action="store_true", help="Verified four-frame AVC codec checks only")
    mode.add_argument("--synthetic", action="store_true", help="Codec and trim checks with synthetic frames only")
    mode.add_argument("--export-pair", action="store_true", help="Compare two matched synthetic export sweeps")
    mode.add_argument("--render-pair", action="store_true", help="Compare two complete 10-second renders")
    mode.add_argument("--decoder-pair", action="store_true",
                        help="Compare decoder times and raw outputs of a capture and its replay")
    mode.add_argument("--replay-pair", action="store_true",
                        help="Compare two decoder-only runs of the same captured scene")
    args = parser.parse_args()
    if args.size_sweep:
        try:
            checks = size_sweep(p.read_text(encoding="utf-8-sig").splitlines() for p in args.logs)
        except ValueError as exc:
            parser.error(str(exc))
        out = csv.DictWriter(sys.stdout, SWEEP_FIELDS, lineterminator="\n")
        out.writeheader()
        out.writerows(checks)
        return
    if args.export_pair:
        if len(args.logs) != 2:
            parser.error("Supply exactly two synthetic export logs")
        try:
            rows = compare_exports(*(p.read_text(encoding="utf-8-sig").splitlines() for p in args.logs))
        except ValueError as exc:
            parser.error(str(exc))
        out = csv.DictWriter(sys.stdout, list(rows[0]), lineterminator="\n")
        out.writeheader()
        out.writerows(rows)
        return
    if args.render_pair:
        if len(args.logs) != 2:
            parser.error("Supply the original generation followed by one new generation")
        try:
            print(json.dumps(compare_renders(*(p.read_text(encoding="utf-8-sig").splitlines()
                                               for p in args.logs)), indent=2))
        except ValueError as exc:
            parser.error(str(exc))
        return
    if args.decoder_pair or args.replay_pair:
        if len(args.logs) != 2:
            parser.error("Supply two replay logs" if args.replay_pair else
                         "Supply the original capture followed by one replay")
        try:
            print(json.dumps(compare_decoders(*(p.read_text(encoding="utf-8-sig").splitlines()
                                                for p in args.logs), both_replays=args.replay_pair), indent=2))
        except ValueError as exc:
            parser.error(str(exc))
        return
    columns = (PCM_FIELDS if args.pcm_profile else H3_FIELDS if args.h3_profile else MOSS_FIELDS if args.moss_profile
               else EXPORT_FIELDS if args.synthetic else FIELDS)
    out = csv.DictWriter(sys.stdout, columns, lineterminator="\n")
    out.writeheader()
    for path in args.logs:
        with path.open(encoding="utf-8-sig") as f:
            try:
                if args.quick_edit:
                    rows = [quick_edit(f)]
                elif args.pcm_profile:
                    rows = [pcm_profile(f)]
                elif args.h3_profile:
                    rows = h3_profile(f)
                elif args.moss_profile:
                    rows = moss_profile(f)
                else:
                    rows = export_checks(f) if args.synthetic else list(read_runs(f))
            except ValueError as exc:
                parser.error(str(exc))
        if not rows:
            sys.exit("No completed render in " + path.name)
        out.writerows(rows)


if __name__ == "__main__":
    main()
