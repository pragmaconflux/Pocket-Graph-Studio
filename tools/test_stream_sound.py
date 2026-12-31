import unittest
from stream_sound import analyze, HOP


class SoundReview(unittest.TestCase):
    def setUp(self):
        self.on = [3000, -3000] * HOP
        self.off = [0, 0] * HOP

    def test_active_edges_even_with_opposite_phase_stereo(self):
        r = analyze(self.on*20)
        self.assertTrue(r["active_start"] and r["active_end"])
        self.assertEqual([0,200,[]],[r["first_active_ms"],r["end_active_ms"],r["short_gaps"]])

    def test_silence_does_not_trigger_a_gap(self):
        r = analyze(self.off*20)
        self.assertFalse(r["active_start"] or r["active_end"])
        self.assertIsNone(r["first_active_ms"])
        self.assertEqual([], r["short_gaps"])

    def test_bounded_quiet_window_and_soft_dip(self):
        quiet = [6,-6] * HOP
        r = analyze(self.off*2 + self.on*5 + self.off*3 + quiet + self.on*6 + self.off*3)
        self.assertEqual(1, len(r["short_gaps"]))
        event = r["short_gaps"][0]
        self.assertEqual((70,40,30), (event["start_ms"],event["duration_ms"],event["digital_silence_ms"]))
        self.assertEqual((20,170),(r["first_active_ms"],r["end_active_ms"]))

    def test_long_pause_and_incomplete_input(self):
        self.assertEqual([],analyze(self.on*10+self.off*9+self.on*10)["short_gaps"])
        self.assertRaises(ValueError, analyze, self.on*20+[0])
        self.assertRaises(ValueError, analyze, self.on*19)

    def test_active_channel_prevents_gap(self):
        self.assertEqual([],analyze(self.on*10+[0,1900]*HOP+self.on*10)["short_gaps"])


if __name__ == "__main__":
    unittest.main()
