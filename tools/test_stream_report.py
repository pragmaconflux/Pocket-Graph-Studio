import unittest
from stream_report import read_runs


class ReplayReport(unittest.TestCase):
    def row(self, *markers):
        return next(read_runs([
            "replay · Clip ready. Review it before saving.",
            "v81 · Decoding cached draft · 28.13 s · min available 3781 MiB · thermal 1",
            *markers,
            "Video 916 ms · sound 992 ms"
        ]))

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
