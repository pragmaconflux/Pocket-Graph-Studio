import unittest

from stream_joins import measure


class JoinsTest(unittest.TestCase):
    def test_absolute_boundaries_and_stereo(self):
        samples = [0, -8192]*74667 + [0, 16384]*73333 + [0, 8192]*32000
        report = measure(samples, 32000, 2, [56,111], 24)
        a,b = report["joins"]
        self.assertEqual(2.333344, a["time_s"])
        self.assertAlmostEqual(6.02, a["change_db"], delta=.01)
        self.assertEqual(-2.5, a["sample_jump_dbfs"])
        self.assertEqual(4.625, b["time_s"])
        self.assertAlmostEqual(-6.02, b["change_db"], delta=.01)

    def test_silence_and_clipped_window(self):
        report = measure([0]*1001, 1000, 1, [24], 24)
        self.assertEqual(0, report["joins"][0]["change_db"])
        self.assertEqual(-120, report["joins"][0]["sample_jump_dbfs"])

    def test_invalid_boundaries(self):
        for cuts in ([0],[4,4],[8,3],[24]):
            with self.assertRaises(ValueError):
                measure([1]*32000, 32000, 1, cuts, 24)


if __name__ == "__main__":
    unittest.main()
