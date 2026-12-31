import unittest
from stream_report import compare_exports, compare_renders, compare_decoders, export_checks, h3_profile, moss_profile, pcm_profile, quick_edit, read_runs, size_sweep


class RenderPairTest(unittest.TestCase):
    def setUp(self):
        self.logs = [
            "Fitted decoder tiles requested",
            "Single pass DETAIL source (288, 512) output (544, 960), reduced copies false, precise audio true",
            "continuity · Clip ready. Review it before saving.",
            "v81 · Sequential (forced) · 721.01 s · min available 1220 MiB · thermal 0 · peak battery 28.4 °C",
            "Render total 721010 ms · waiting 23000 ms · complete · wall 724000 ms",
            "Backend ready 1105 ms · generation 687032 ms · encode 9087 ms",
            "4 steps · 0.00 s stalled / 542.82 s · 0 overlapping loads",
            "Fitted decoder tiles 18x14", "High precision audio filters selected",
            "Tiled audio activation selected", "Prompt encoding 5.12 s",
            "Video decode 121.89 s", "Audio decode 16.40 s",
            "544 × 960 · 240 frames · seed 42",
            "Video 10000 ms · sound 10000 ms · audio offset +0.00 ms",
            "Raw video SHA256 "+"a"*64, "Raw audio SHA256 "+"b"*64, "StreamCore check passed"]

    def test_active_settings_and_raw_output_are_separate_from_elapsed_time(self):
        trial = ["H3 direct value cast requested"] + self.logs[:10] + ["H3 direct value cast selected"] + self.logs[10:]
        trial = [s.replace("724000 ms", "721020 ms").replace("b"*64, "c"*64) for s in trial]
        result = compare_renders(self.logs, trial)
        self.assertTrue(result["identical_raw_video"])
        self.assertFalse(result["identical_raw_audio"])
        self.assertEqual({"direct_values":[None,"yes"]}, result["processing_changes"])
        self.assertEqual(23.0, result["times"]["render_wait_s"]["before"])
        self.assertEqual(-2.98, result["times"]["wall_s"]["change"])

    def test_unmatched_or_instrumented_runs_rejected(self):
        for old, new in (("seed 42","seed 43"), ("18x14","invalid"),
                         ("288, 512","256, 576"), ("4 steps","3 steps"),
                         ("544 × 960","720 × 1280"), ("v81","v79"), ("precise audio true","precise audio false"),
                         ("complete","partial"), ("b"*64,"b"*63), ("passed","failed")):
            with self.subTest(old=old), self.assertRaises(ValueError):
                compare_renders(self.logs, [s.replace(old,new) for s in self.logs])
        for flag in ("Decoder PCM check requested", "H3 direct value cast requested", "H3 row merge requested",
                     "H3 text refiner reuse requested", "Fused H3 modulation requested",
                     "Captured sample SHA256 "+"2"*64+", 1024 bytes", "Quick edit · Ready",
                     self.logs[15], "StreamCore check failed"):
            with self.subTest(flag=flag), self.assertRaises(ValueError):
                compare_renders([flag]+self.logs,self.logs)


class SizeSweepTest(unittest.TestCase):
    def setUp(self):
        self.run = [" encoder c2.qti.avc.encoder", " encoded 2 KB, 4 frames at 24 fps",
                    "AVC frames 752 of 754 source 288x512 output 720x1280 verified 4 in 318 ms",
                    "StreamCore check passed"]
        self.other = self.run[:2] + [
            "AVC frames 753 of 754 source 512x288 output 1280x720 verified 4 in 307 ms", self.run[-1]]

    def test_only_four_frame_codec_results_and_ordered_indices(self):
        rows = size_sweep([self.other, self.run])
        self.assertEqual(rows, size_sweep([self.run[:-1]+self.other]))
        self.assertEqual([752, 753], [r["index"] for r in rows])
        self.assertEqual(318, rows[0]["whole_check_ms"])
        self.assertEqual(4, rows[0]["frames"])
        self.assertNotIn("ten_second_wall_goal", rows[0])
        self.assertNotIn("wall_ms", rows[0])

    def test_malformed_repeated_incomplete_or_failed_sweep(self):
        for logs in ([], [self.run[:3]], [self.run, self.run], [self.other[:-1]+self.run],
                     [self.run[1:]], [self.run+["StreamCore check failed"]], [self.run[-1:]]):
            with self.assertRaises(ValueError):
                size_sweep(logs)
        for old, new in (("288x512","320x512"), ("24 fps","30 fps"), ("754","755"), ("752","753"),
                         ("1280","1279"), ("318 ms","0 ms"), ("verified 4","verified 3"),
                         ("encoder c2","encoder =c2")):
            with self.assertRaises(ValueError):
                size_sweep([[line.replace(old, new) for line in self.run]])


class QuickEditTest(unittest.TestCase):
    def setUp(self):
        self.lines = [
            "Single pass DETAIL source (384, 384) output (384, 384), reduced copies false, precise audio true",
            "continuity · Clip ready. Review it before saving.",
            "v81 · Sequential (forced) · 721.01 s · min available 1320 MiB · thermal 1",
            "Render total 721010 ms · waiting 0 ms · complete · wall 721010 ms",
            "4 steps · 0.00 s stalled / 534.08 s · 0 overlapping loads",
            "Fitted decoder tiles 24x10", "High precision audio filters selected",
            "384 × 384 · 240 frames · seed 42", "Video 10000 ms · sound 10000 ms · audio offset +0.00 ms",
            "Test clip check-continuity-384x384-detail-precise-fit-scene.mp4 2456789",
            "Quick edit output (640, 640) from (384, 384), identical raw tracks",
            "v81 · Decoding cached draft · 157.10 s · min available 1455 MiB · thermal 1",
            "Render total 157100 ms · waiting 0 ms · complete · wall 157100 ms", "0 diffusion steps",
            "Latent replay · skipped prompt encoding", "Fitted decoder tiles 24x10",
            "High precision audio filters selected", "640 × 640 · 240 frames · seed 42",
            "Video 10000 ms · sound 10000 ms · audio offset +0.00 ms",
            "Edited clip check-edit-640x640.mp4 5678000", "StreamCore check passed"]

    def test_retained_frame_edit_requires_export_with_no_decoder_work(self):
        marker = "Retained frame resize requested"
        replay = "Saved frames used, skipped prompt encoding and decoding"
        retained = [marker] + self.lines[:11] + [
            self.lines[11].replace("Decoding cached draft", "Encoding saved frames"),
            self.lines[12], "Encode 5000 ms", "0 diffusion steps", replay] + self.lines[17:]
        entry = quick_edit(retained)
        self.assertEqual("Encoding saved frames", entry["launch_mode"])
        self.assertEqual("5000", entry["encode_ms"])
        self.assertFalse(entry["ten_second_wall_goal"])
        self.assertEqual(1, len(list(read_runs(retained))))
        for invalid in ([marker]+self.lines, [s for s in retained if s!=replay],
                        [s for s in retained if s!="Encode 5000 ms"],
                        retained[:17]+["Video decode 91.00 s"]+retained[17:],
                        retained[:17]+["Audio decode 12.00 s"]+retained[17:]):
            with self.assertRaises(ValueError):
                quick_edit(invalid)

    def test_separate_resize_report_cannot_count_toward_generation_speed(self):
        generation, = read_runs(self.lines)
        self.assertEqual("721010", generation["wall_ms"])
        self.assertEqual("within", generation["ten_second_wall_goal"])
        edit = quick_edit(self.lines)
        self.assertEqual("edit", edit["run"])
        self.assertEqual("157100", edit["wall_ms"])
        self.assertEqual("More detail", edit["scaling"])
        self.assertEqual("384", edit["source_width"])
        self.assertEqual("640", edit["width"])
        self.assertEqual("", edit["ten_second_wall_goal"])

    def test_pcm_measurements_require_a_verified_source_and_ten_seconds(self):
        request = "Decoder PCM check requested"
        digest = "Raw audio SHA256 " + "1"*64
        reading = "Decoder PCM presence 0.210000 pct upper 0.110000 pct peak 1.200000 overloads 1 checked in 45 ms"
        def run(rows):
            return pcm_profile([request]+self.lines[:9]+rows+[self.lines[-1]])
        ok = run([digest, reading])
        self.assertEqual("0.210000",ok["presence_pct"])
        self.assertEqual("45",ok["probe_ms"])
        self.assertNotIn("SHA256",str(ok))
        for bad in [[digest],[reading],[reading,digest],[digest,reading,reading],
                    [digest,reading.replace("0.210000","100.000000")],
                    [digest,reading.replace("overloads 1","overloads 999999")],
                    [digest,reading.replace("45 ms","721011 ms")],
                    [digest,reading,"StreamCore check failed"]]:
            with self.assertRaises(ValueError):
                run(bad)

    def test_fresh_run_npu_profile_by_stage(self):
        profile = [
            "NPU time by op for this launch (matmuls by weight size, attention by its keys)",
            "DiT: 90.00 s on the NPU in 385 ops, 534.1 s with the rest of it",
            "63.00 s   192x    9234 M cycles  928-1800 MHz  MUL_MAT 8192:1024 private",
            "18.00 s   192x    2300 M cycles  FLASH_ATTN_EXT private",
            "9.00 s      1x     481 M cycles  1 other kinds",
            "audio decode: 6.01 s on the NPU in 12 ops",
            "3.00 s  6x  900 M cycles  MUL_MAT",
            "3.00 s  6x  900 M cycles  private/path"]
        def parse(rows):
            return h3_profile(self.lines[:9]+rows+[self.lines[9],self.lines[-1]])
        measured = parse(profile)
        self.assertEqual([70,20,10], [r["measured_share_pct"] for r in measured[:3]])
        self.assertEqual(["sampling"]*3+["sound"]*2, [r["phase"] for r in measured])
        self.assertEqual(["MUL_MAT","FLASH_ATTN_EXT","OTHER","MUL_MAT","OTHER"],
                         [r["operation"] for r in measured])
        self.assertNotIn("private", str(measured))
        for rows in (profile[:-1], profile[1:], profile*2, profile+profile[5:],
                     profile+["StreamCore check failed"], profile[:2]+profile[3:],
                     profile[:2]+[profile[2].replace("63.00","62.9")]+profile[3:],
                     profile[:2]+[profile[2].replace("63.00","62.00")]+profile[3:]):
            with self.assertRaises(ValueError):
                parse(rows)
        with self.assertRaises(ValueError):
            h3_profile(self.lines[:9]+profile)

    def test_h3_rounded_zero_text_before_decode(self):
        rows = [
            "NPU time by op for this launch (matmuls by weight size, attention by its keys)",
            "DiT: 1.10 s on the NPU in 2 ops",
            "1.10 s  2x  1000 M cycles  CONT",
            "text encoder: 0.00 s on the NPU in 1 ops, 5.3 s with the rest of it",
            "0.00 s  1x  0 M cycles  MUL_MAT 256:256 hmx-tiled",
            "decode: 2.12 s on the NPU in 3 ops",
            "2.12 s  3x  1300 M cycles  CONT"]
        def parse(data):
            return h3_profile(self.lines[:9]+data+[self.lines[9],self.lines[-1]])
        profile = parse(rows)
        self.assertEqual(["sampling","text","picture"], [r["phase"] for r in profile])
        self.assertEqual([100, None, 100], [r["measured_share_pct"] for r in profile])
        self.assertEqual(1, profile[1]["calls"])
        for i, replacement in [(3,rows[3].replace("1 ops","2 ops")),
                               (4,rows[4].replace("0.00","0.01")),
                               (4,""), (1,rows[1].replace("1.10","0.00"))]:
            with self.assertRaises(ValueError):
                parse(rows[:i]+[replacement]+rows[i+1:])

    def test_reject_incomplete_or_mismatched_replay(self):
        for i, replacement in [(10,"Quick edit output (640, 640) from (320, 320), identical raw tracks"),
              (11,""), (12,self.lines[12].replace("complete","partial")), (13,""),
              (13,self.lines[4]), (14,"Latent replay"), (15,"Fitted decoder tiles 18x14"),
              (17,self.lines[17].replace("42","56")), (18,self.lines[18].replace("10000","9000")),
              (19,"Edited clip check-edit-800x800.mp4 1000"), (20,"StreamCore check failed")]:
            with self.subTest(line=i, replacement=replacement), self.assertRaises(ValueError):
                quick_edit(self.lines[:i]+[replacement]+self.lines[i+1:])


class MossProfiles(unittest.TestCase):
    def setUp(self):
        self.lines = ["MOSS operation profile requested", "512 px · cold / warm",
                      "Run 1 · 11.2 s · local only", "Run 2 · 9.6 s · private",
                      "MOSS sampling 1 OTHER 100 us", "MOSS sampling 1 MUL_MAT 900 us",
                      "MOSS sampling 2 FLASH_ATTN_EXT 50 us", "StreamCore check passed"]

    def test_per_image_measurements_and_ranking(self):
        rows = moss_profile(self.lines)
        self.assertEqual(["MUL_MAT", "OTHER", "FLASH_ATTN_EXT"], [r["operation"] for r in rows])
        self.assertEqual([90, 10, 100], [r["measured_share_pct"] for r in rows])
        self.assertNotIn("private", str(rows))
        full = self.lines[:]
        full[1] = "1024 px · cold / warm / changed prompt"
        full[4:4] = ["Run 3 · 38.4 s · private", "MOSS sampling 3 ADD 15 us"]
        self.assertEqual(1024, moss_profile(full)[-1]["size"])

    def test_missing_duplicate_and_invalid_counters_do_not_report(self):
        for bad in (self.lines[:-1], self.lines[1:], self.lines[:-2]+self.lines[-1:],
                    self.lines+self.lines, self.lines+["StreamCore check failed"]):
            with self.assertRaises(ValueError):
                moss_profile(bad)
        for op in ("MUL_MAT", "UNKNOWN/path", "=A1", "name", "SECRET CODE"):
            with self.assertRaises(ValueError):
                moss_profile(self.lines[:-1]+[f"MOSS sampling 1 {op} 50 us", self.lines[-1]])


class ReplayReport(unittest.TestCase):
    def test_decoder_comparison_requires_matching_sample_and_real_replay(self):
        header = "Single pass DETAIL source (288, 512) output (720, 1280), reduced copies false, precise audio "
        tracks = ["Video decode 115.10 s", "720 × 1280 · 240 frames · seed 42",
                  "Video 10000 ms · sound 10000 ms"]
        done = ["Raw video SHA256 " + "c" * 64, "Raw audio SHA256 " + "a" * 64, "StreamCore check passed"]
        a = [header + "false", "continuity · Clip ready.",
             "v81 · Sequential (forced) · 790.25 s · min available 1500 MiB · thermal 2",
             "4 steps · 0.00 s stalled / 540.45 s · 0 overlapping loads", "Audio decode 100.00 s",
             "Fitted decoder tiles 18x14",
             *tracks, "Captured sample SHA256 " + "b" * 64 + ", 120000 bytes", *done]
        b = ["Decoder replay, no new sampling · SHA256 " + "b" * 64, header + "true", "replay · Clip ready.",
             "v81 · Sequential (forced) · 195.25 s · min available 1510 MiB · thermal 2",
             "0 diffusion steps", "Latent replay · skipped prompt encoding", "Audio decode 72.57 s",
             *tracks, *done]
        report = compare_decoders(a, b)
        self.assertTrue(report["identical_raw_audio"] and report["identical_raw_video"])
        self.assertEqual(-27.43, report["audio_decode_s"]["change"])
        self.assertEqual("18x14", report["original_fitted_tiles"])
        self.assertIsNone(report["replay_fitted_tiles"])
        self.assertFalse(report["both_replays"])
        split = b[:6] + ["High precision audio filters selected"] + b[6:]
        tiled = split[:7] + ["Tiled audio activation selected"] + split[7:]
        paired = compare_decoders(split, tiled, both_replays=True)
        self.assertTrue(paired["both_replays"] and paired["identical_raw_audio"])
        self.assertEqual(("precision-split", "precision-tiled"),
                         (paired["original_audio"], paired["replay_audio"]))
        full = tiled[:6] + ["Full precision sound output selected"] + tiled[6:]
        self.assertEqual("precision-tiled-output", compare_decoders(tiled, full, both_replays=True)["replay_audio"])
        for invalid in [split[:6]+["Full precision sound output selected"]+split[6:],
                        tiled[:6]+["Full precision sound output partial"]+tiled[6:]]:
            with self.assertRaises(ValueError):
                compare_decoders(tiled, invalid, both_replays=True)
        self.assertEqual("standard", compare_decoders(b, split, both_replays=True)["original_audio"])
        with self.assertRaises(ValueError):
            compare_decoders(split, tiled)
        for invalid in (a, b[:6] + ["Tiled audio activation selected"] + b[6:],
                        [b[0].replace("b" * 64, "a" * 64), *b[1:]]):
            with self.assertRaises(ValueError):
                compare_decoders(invalid, tiled, both_replays=True)
        b[-2] = "Raw audio SHA256 " + "f" * 64
        self.assertFalse(compare_decoders(a, b)["identical_raw_audio"])
        for bad in (b[1:], b[:-1], b + [done[1]], b[:5] + b[6:], b + ["StreamCore check failed"],
                    [b[0].replace("b" * 64, "a" * 64), *b[1:]]):
            with self.assertRaises(ValueError):
                compare_decoders(a, bad)

    def test_export_pair_requires_matched_sizes_and_complete_markers(self):
        line = ("Synthetic export DETAIL source 288 x 512 output 720 x 1280 240 frames, "
                "resize and encode 8705 ms, with audio and trim 9510 ms, 157112 bytes, "
                "Video 10000 ms \u00b7 sound 10000 ms \u00b7 audio offset +0.00 ms")
        mark = "Sharper resize direct RGB 720x1280"
        passed = "StreamCore check passed"
        base = [line, passed]
        trial = [mark, line.replace("8705", "4705").replace("9510", "5510"), passed]
        row, = compare_exports(base, trial)
        self.assertEqual(("unmarked", "direct", -4000),
                         (row["before_path"], row["after_path"], row["change_ms"]))
        self.assertNotIn("ten_second_wall_goal", row)
        other = line.replace("720", "768")
        for bad in ([line], [line, passed, passed], [mark, mark, line, passed],
                    [line.replace("288", "256"), passed], [other, passed],
                    [line, other, passed], [mark.replace("720","768"), line, passed]):
            with self.assertRaises(ValueError):
                compare_exports(base, bad)
        with self.assertRaises(ValueError):
            compare_exports([line, other, passed], [mark,line,other,passed])

    def test_export_time_cannot_be_mistaken_for_generation(self):
        line = ("Synthetic export DETAIL source 288 x 512 output 720 x 1280 240 frames, "
                "resize and encode 8705 ms, with audio and trim 9510 ms, 157112 bytes, "
                "Video 10000 ms · sound 10000 ms · audio offset +0.00 ms")
        passed = "StreamCore check passed"
        self.assertEqual([], list(read_runs([line, passed])))
        row, = export_checks([line, passed])
        self.assertEqual((288, 720, 9510), (row["source_width"], row["width"], row["export_ms"]))
        self.assertNotIn("ten_second_wall_goal", row)
        for bad in ([line], [line, line, passed], [line, "StreamCore check failed", passed],
                    [line.replace("10000 ms", "6000 ms"), passed], [line.replace("9510", "813"), passed]):
            with self.assertRaises(ValueError):
                export_checks(bad)

    def row(self, *markers):
        return next(read_runs([
            "replay · Clip ready. Review it before saving.",
            "v81 · Decoding cached draft · 28.13 s · min available 3781 MiB · thermal 1",
            *markers,
            "Video 916 ms · sound 992 ms"
        ]))

    def test_scaled_resolution_is_distinct_from_output(self):
        row = self.row("Source 224 × 384 · scaling Faster", "544 × 960 · 240 frames · seed 42")
        self.assertEqual(("224", "384", "Faster", "544", "960"),
                         tuple(row[k] for k in ("source_width","source_height","scaling","width","height")))
        header = "Single pass BALANCED source (256, 448) output (544, 960), reduced copies false, precise audio false"
        result = ["continuity · Clip ready. Review it before saving.",
                  "v81 · Sequential (forced) · 822.68 s · min available 1500 MiB · thermal 3",
                  "544 × 960 · 240 frames · seed 42", "Video 10000 ms · sound 10000 ms"]
        first, second = read_runs([header, *result, *result])
        self.assertEqual("Balanced", first["scaling"])
        self.assertEqual("256", first["source_width"])
        self.assertNotIn("scaling", second)
        self.assertNotIn("scaling", next(read_runs([header,"StreamCore check failed",*result])))

    def test_goal_requires_full_clip_and_wall_time_including_pauses(self):
        def parse(wall="900000", status="complete", frames=240, run="continuity", sound=10000):
            return next(read_runs([
                run + " · Clip ready.",
                "v81 · Sequential (forced) · 321.77 s · min available 1500 MiB · thermal 2",
                f"Render total 800000 ms · waiting 125000 ms · {status} · wall {wall} ms",
                "4 steps · 0.00 s stalled / 291.3 s · 0 overlapping loads",
                "High precision audio filters selected", "Tiled audio activation selected",
                f"720 × 1280 · {frames} frames · seed 42",
                f"Video 10000 ms · sound {sound} ms"
            ]))
        self.assertEqual("within", parse()["ten_second_wall_goal"])
        self.assertEqual("yes", parse()["tiled_audio"])
        self.assertEqual("over", parse(wall="900001")["ten_second_wall_goal"])
        for row in (parse(status="partial"), parse(frames=239), parse(wall="700000"),
                    parse(run="replay"), parse(sound=7100), self.row()):
            self.assertEqual("", row["ten_second_wall_goal"])
        self.assertNotIn("tiled_audio", self.row())

    def test_timing_across_resumes(self):
        row = self.row("Render total 3777940 ms · waiting 685000 ms · complete · wall 3977940 ms",
                       "High precision audio filters selected", "Reduced copies selected for video decode")
        self.assertEqual(("3777940", "685000", "complete", "3977940", "yes", "yes"),
            tuple(row[k] for k in ("render_total_ms", "render_wait_ms", "render_timing", "wall_ms",
                                   "precise_audio", "packed_decode")))
        self.assertEqual("28.13", row["seconds"])
        self.assertEqual("partial", self.row("Render total 987 ms · waiting 0 ms · partial")["render_timing"])

    def test_signed_offsets_and_old_logs(self):
        self.assertEqual("", self.row()["audio_offset_ms"])
        self.assertEqual("-2.50", self.row("Video 916 ms · sound 992 ms · audio offset -2.50 ms")["audio_offset_ms"])

    def test_reuse_and_actual_lookahead_are_independent_of_depth(self):
        row = self.row("Reused saved parts 2", "Second-segment loads 12")
        self.assertEqual(("2", "12"), (row["resumed_parts"], row["second_segment_loads"]))
        old = self.row("Reused saved parts 11", "Second-segment loads unknown")
        self.assertNotIn("resumed_parts", old)
        self.assertNotIn("second_segment_loads", old)
        baseline = list(read_runs(["Pocket Graph Studio 1.0.0-rc1",
            "Video 1791 ms · sound 1856 ms",
            "v81 · Sequential (forced) · 25.02 s · min available 1234 MiB · thermal 1",
            "Reused saved parts 1", "Previous run", "Reused saved parts 2", "Second-segment loads 12"]))
        self.assertEqual("1", baseline[0]["resumed_parts"])
        self.assertNotIn("second_segment_loads", baseline[0])

    def test_full_size_and_short_tail_runs(self):
        for name in ("shortTail", "portrait"):
            row, = read_runs([
                name + " · Clip ready. Review it before saving.",
                "v81 · Sequential (forced) · 125.10 s · min available 1172 MiB · thermal 1",
                "Reused prompt 1 time", "Time paused between parts 12 s",
                "Video 2500 ms · sound 2500 ms"])
            self.assertEqual((name, "1", "12"), (row["run"], row["prompt_reuses"], row["paused_s"]))
            self.assertNotIn("resumed_parts", row)

    def test_no_counters_unknown(self):
        self.assertNotIn("steps", self.row("No native step counters"))

    def test_shape_and_signed_duration_gap_omit_private_fields(self):
        for prefix in ("", "private model · Text · "):
            row = self.row(prefix + "384 × 640 · 43 frames · seed 939393",
                           "Video 1791 ms · sound 1780 ms · audio offset +0.00 ms")
            self.assertEqual(("384", "640", "43", "-11", "+0.00"),
                             tuple(row[k] for k in "width height frames audio_minus_video_ms audio_offset_ms".split()))
            self.assertNotIn("939393", str(row))
            self.assertNotIn("private", str(row))
        self.assertEqual("76", self.row()["audio_minus_video_ms"])
        self.assertNotIn("width", self.row("0 × 384 · 11 frames · seed 9"))

    def test_decode_timings_are_optional(self):
        row = self.row("Audio decode 0.00 s", "Video decode 3.25 s", "Prompt encoding malformed")
        self.assertEqual("0.00", row["audio_decode_s"])
        self.assertEqual("3.25", row["video_decode_s"])
        self.assertNotIn("prompt_s", row)

    def test_launch_pause_and_timing(self):
        row = self.row("Launch headroom 4353 MiB · prefetch short by 255 MiB",
                       "Time paused between parts 18 s",
                       "Backend ready 995 ms · generation 24486 ms · encode 2314 ms",
                       "4 steps · 0.01 s stalled / 77.0 s · 2 overlapping loads")
        self.assertEqual(("4353", "255", "18", "995", "24486", "2314", "0.01", "77.0"),
                         tuple(row[k] for k in "headroom_mib short_mib paused_s backend_ms generation_ms encode_ms stall_s step_s".split()))
        self.assertEqual("0", row["prefetch_depth"])

    def test_avoid_copying_untrusted_labels_and_mixed_baselines(self):
        prefix = ["auto · Clip ready.", "v81 · =sensitive · 2.50 s · min available 88 MiB · thermal 1"]
        tracks = ["Video 100 ms · sound 128 ms"]
        row = next(read_runs(prefix + ["Launch headroom 512 MiB · prefetch =sensitive"] + tracks))
        self.assertNotIn("sensitive", str(row))
        self.assertEqual([], list(read_runs(prefix + ["Previous run"] + tracks)))
        self.assertEqual([], list(read_runs(prefix + prefix[1:] + tracks)))

    def test_prefetch_depth(self):
        row = next(read_runs(["auto · Clip ready.",
                              "v81 · Prefetch · depth 2 · map budget 4.5 GiB · 2.50 s · min available 88 MiB · thermal 1",
                              "Video 100 ms · sound 128 ms"]))
        self.assertEqual(("Prefetch", "2", "4.5"), (row["launch_mode"], row["prefetch_depth"], row["map_gib"]))

    def test_studio_reports_keep_their_own_durations(self):
        heading = "Pocket Graph Studio 1.0.0-rc1"
        tracks = "Video 1791 ms · sound 1856 ms · audio offset +0.00 ms"
        metrics = "v81 · Encoding saved parts · 1.53 s · min available 4176 MiB · thermal 0"
        rows = list(read_runs([heading, "Render path recovery", "private user data", tracks,
                               metrics, "Encode 1456 ms", "Previous run", metrics,
                               heading, tracks, metrics, heading, "Render path auto", metrics]))
        self.assertEqual(["recovery", "studio"], [r["run"] for r in rows])
        self.assertEqual("1456", rows[0]["encode_ms"])
        self.assertNotIn("encode_ms", rows[1])
        self.assertNotIn("private", str(rows))
        self.assertEqual("+0.00", rows[1]["audio_offset_ms"])
        self.assertEqual([], list(read_runs([heading, tracks, "Previous run", metrics])))

    def test_fused_ops_require_independent_device_confirmation(self):
        self.assertNotIn("refiner_reuses", self.row("H3 text refiner reuse requested"))
        self.assertNotIn("refiner_reuses", self.row("H3 text refiner staged 1 reused 2 bypassed 1"))
        self.assertEqual("3", self.row("H3 text refiner staged 1 reused 3 bypassed 0")["refiner_reuses"])
        for field, description in [("direct_values","H3 direct value cast"), ("row_merge","H3 row merge")]:
            self.assertNotIn(field, self.row(description+" requested"))
            self.assertEqual("yes", self.row(description+" selected")[field])
        self.assertNotIn("half_rope", self.row("H3 split-half rotations requested"))
        self.assertEqual("yes", self.row("H3 split-half rotations selected")["half_rope"])
        row = self.row("Fused H3 modulation requested", "Fused H3 residual selected")
        self.assertNotIn("fused_modulation", row)
        self.assertEqual("yes", row["fused_residual"])
        row = self.row("Fused H3 modulation selected", "Fused H3 residual selected")
        self.assertEqual(("yes","yes"), (row["fused_modulation"], row["fused_residual"]))

    def test_saved_replay(self):
        row = next(read_runs(["Pocket Graph Studio 1.0.0-rc1", "Render path replay",
                              "Video 916 ms · sound 992 ms",
                              "v81 · Decoding cached draft · 28.13 s · min available 3781 MiB · thermal 1",
                              "Latent replay · skipped prompt encoding"]))
        self.assertEqual(("replay", "yes"), (row["run"], row["conditioning_skipped"]))

    def test_old_replay(self):
        row = self.row("Latent replay")
        self.assertEqual("0", row["steps"])
        self.assertNotIn("conditioning_skipped", row)

    def test_new_replay(self):
        row = self.row("Latent replay · skipped prompt encoding")
        self.assertEqual("0", row["overlaps"])
        self.assertEqual("yes", row["conditioning_skipped"])
        self.assertNotIn("execution_s", row)

    def test_observed_counts_take_priority(self):
        row = self.row("2 steps · 0.00 s stalled / 9.4 s · 1 overlapping loads", "Latent replay")
        self.assertEqual(("2", "1"), (row["steps"], row["overlaps"]))


if __name__ == "__main__":
    unittest.main()
