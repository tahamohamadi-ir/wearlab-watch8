import sys
import unittest
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from wearlab import daily as D, simulate as S  # noqa: E402


class SleepTests(unittest.TestCase):
    def test_inactivity_needs_five_quiet_minutes(self):
        a = np.array([0, 40, 40, 41, 40, 40, 40, 90, 90, 10.0])
        s = D.sustained_inactivity(a, np.ones(10, bool))
        self.assertEqual(list(np.nonzero(s)[0]), [2, 3, 4, 5, 6])

    def test_unworn_is_not_sleep(self):
        self.assertFalse(D.sustained_inactivity(np.zeros(600), np.zeros(600, bool)).any())

    def test_period_bridges_short_wake_but_not_a_long_one(self):
        s = np.zeros(1440, bool); s[600:800] = True; s[830:1000] = True; s[1100:1150] = True
        self.assertEqual(D.sleep_period(s), (600, 1000))
        self.assertIsNone(D.sleep_period(np.zeros(1440, bool)))

    def test_sri_identical_opposite_and_too_short(self):
        d = np.zeros(1440, bool); d[:480] = True
        same = np.tile(d, 8); ok = np.ones(len(same), bool)
        self.assertEqual(D.sleep_regularity_index(same, ok), 100.0)
        flip = np.concatenate([d if i % 2 else ~d for i in range(8)])
        self.assertEqual(D.sleep_regularity_index(flip, ok), -100.0)
        self.assertIsNone(D.sleep_regularity_index(np.tile(d, 3), np.ones(3 * 1440, bool)))


class HeartActivityTests(unittest.TestCase):
    def test_resting_hr_is_lowest_still_half_hour(self):
        hr = np.full(300, 70.0); hr[100:130] = 50; hr[200:230] = 40
        still = np.ones(300, bool); still[200:230] = False   # the lower stretch is not still
        self.assertEqual(D.resting_hr(hr, still), 50.0)
        self.assertIsNone(D.resting_hr(np.full(300, np.nan), still))

    def test_rise_only_without_walking(self):
        band = np.tile([50.0, 80.0], (24, 1)); m = np.arange(1440); hr = np.full(1440, 70.0); st = np.zeros(1440)
        hr[600:630] = 100; hr[900:930] = 120; st[900:930] = 110
        r = D.unexplained_rises(hr, st, band, m, np.zeros(1440, bool))
        self.assertEqual(len(r), 1); self.assertAlmostEqual(r[0]["start"], 600, delta=2); self.assertGreater(r[0]["above_bpm"], 15)

    def test_cadence_minutes_and_bouts(self):
        s = np.zeros(300); s[10:40] = 110; s[25] = 0; s[100:130] = 155
        self.assertEqual(D.active_minutes(s), dict(moderate=29, vigorous=30, who_equivalent=89))
        self.assertEqual(D.bouts(s), [(10, 40, "walk"), (100, 130, "run")])

    def test_zones_partition(self):
        self.assertEqual(D.hr_zones(np.array([60, 125, 139, 153, 167, 185.0]), 50, 190), [1, 1, 1, 1, 1])

    def test_rhythm_of_identical_days(self):
        d = np.zeros(1440); d[480:1320] = 10
        r = D.rest_activity_rhythm(np.tile(d, 8), np.ones(8 * 1440, bool))
        self.assertAlmostEqual(r["is_"], 1.0, places=6); self.assertAlmostEqual(r["ra"], 1.0, places=6)


class BaselineTests(unittest.TestCase):
    def test_learning_until_two_weeks(self):
        self.assertEqual(D.own_range([50.0] * 13)["state"], "learning")
        self.assertEqual(D.compare(None, D.own_range([50.0] * 20)), "missing")

    def test_outside_range(self):
        r = D.own_range([50, 51, 49, 52, 48] * 4)
        self.assertEqual([D.compare(v, r) for v in (50, 60, 40)], ["usual", "above", "below"])

    def test_several_signs_needs_two_nights_and_two_signals(self):
        base = lambda c, s: [c + s * x for x in (-1, 0, 1, .5, -.5)] * 4
        h, v, t = base(55, 1), base(40, 2), base(34.4, .1)
        self.assertIsNone(D.several_signs(h + [55, 70], v + [40, 20], t + [34.4, 36]))
        self.assertEqual(D.several_signs(h + [70, 70], v + [20, 20], t + [34.4, 34.4])["signals"], ["night_hr", "hrv"])

    def _false_alarm_rate(self, make, sets=200):
        r = np.random.default_rng(5)
        return np.mean([bool(D.associations({f"x{i}": list(make(r)) for i in range(6)}, {f"y{i}": list(make(r)) for i in range(4)})) for _ in range(sets)])

    def test_noise_rarely_yields_an_association(self):
        """The app must not invent patterns: nominal family rate 10 %, for white and for slowly drifting series."""
        def walk(r):
            e = r.normal(size=50); x = np.zeros(50)
            for i in range(1, 50):
                x[i] = .7 * x[i - 1] + e[i]
            return x
        self.assertLess(self._false_alarm_rate(lambda r: r.normal(size=50)), .16)
        self.assertLess(self._false_alarm_rate(walk), .16)


class ConfoundTests(unittest.TestCase):
    def test_a_bystander_is_not_reported_next_to_the_real_driver(self):
        """Rates over 100 data sets, not one lucky seed: the driver is found, the confounded bystander nearly never."""
        driver = bystander = 0
        for k in range(100):
            r = np.random.default_rng(k); sleep = r.normal(size=90)
            bedtime = .8 * sleep + .6 * r.normal(size=90)      # moves with sleep, does nothing itself
            focus = sleep + .6 * r.normal(size=90)
            got = [a["x"] for a in D.associations(dict(sleep=list(sleep), bedtime=list(bedtime)), dict(focus=list(focus)))]
            driver += "sleep" in got; bystander += "bedtime" in got
        self.assertGreaterEqual(driver, 98)
        self.assertLessEqual(bystander, 8)


class PlantedTruthTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.s = S.simulate(); cls.a = S.analyse(cls.s)

    def test_sleep_recovered_within_twenty_minutes(self):
        err = [abs(x["start"] - t[0]) + abs(x["end"] - t[1]) for x, t in zip(self.a["sleep"], self.s["truth"]) if x]
        self.assertGreater(len(err), 50); self.assertLess(np.median(err), 20)

    def test_planted_effects_are_found(self):
        pairs = {(r["x"], r["y"]): r["rho"] for r in self.a["together"]}
        self.assertGreater(pairs.get(("sleep_min", "focus"), 0), .4)
        self.assertTrue(set(self.a["several_signs_days"]) & {32, 33})
        self.assertEqual(len(self.a["today"]["rises"]), 1)
        self.assertAlmostEqual(self.a["today"]["rises"][0]["start"], 14 * 60 + 48, delta=6)

    def test_rise_is_still_found_when_the_day_is_sampled_one_minute_in_ten(self):
        hr = np.full(1440, np.nan); hr[600::10] = 70.; hr[900:940:10] = 100.
        band = np.tile([55., 80.], (24, 1)); m = np.arange(1440); st = np.zeros(1440)
        r = D.unexplained_rises(hr, st, band, m, np.zeros(1440, bool))
        self.assertEqual([(x["start"], x["minutes"], x["above_bpm"]) for x in r], [(900, 31, 20.0)])
        st[905] = 90  # a walk in between explains it
        self.assertEqual(D.unexplained_rises(hr, st, band, m, np.zeros(1440, bool)), [])

    def test_segment_reader_merges_partial_rows_and_survives_a_torn_line(self):
        import tempfile
        from wearlab import daily_io as IO
        with tempfile.TemporaryDirectory() as d:
            f = Path(d) / "a.csv"
            f.write_text("#wearlab-daily,1,x,0.7.0,210\nM,1000,1,60.0,10,5,0,1.0,,,0,,80\nM,1000,1,90.0,20,7,0,,2.0,,0,,80\nI,60000000,800 810\nM,1001,1,6", encoding="utf-8")
            g = IO.read_segment(f); t = IO.table([g])
        self.assertEqual(g["bad"], 1); i = (1000 + 210) % 1440
        self.assertEqual((t["hr"][i], t["steps"][i], t["angle"][i], t["move"][i]), (80.0, 12.0, 1.0, 2.0))

    def test_export_is_marked_simulated(self):
        self.assertTrue(self.a["simulated"])


class ChanceRises(unittest.TestCase):
    def test_a_little_above_the_range_is_not_a_rise(self):
        m = np.arange(1440); hr = np.full(1440, 65.0); band = np.tile([60.0, 70.0], (24, 1)); none = np.zeros(1440, bool)
        hr[600:640] = 73.0
        self.assertEqual(D.unexplained_rises(hr, np.zeros(1440), band, m, none), [])
        hr[600:640] = 76.0
        self.assertEqual(len(D.unexplained_rises(hr, np.zeros(1440), band, m, none)), 1)


class TakenBack(unittest.TestCase):
    def test_gone_entries_are_left_out_whatever_the_order(self):
        import tempfile
        from pathlib import Path
        from wearlab.daily_io import live_events, read_segment
        with tempfile.TemporaryDirectory() as t:
            a, b = Path(t, "a.csv"), Path(t, "b.csv")
            a.write_text('#wearlab-daily,1,phone,app,210\nE,900,gone,{"of":100,"kind":"log"}\n', encoding="utf-8")
            b.write_text('#wearlab-daily,1,watch,app,210\nE,200,log,{"kind":"med","name":"x, y"}\nE,100,log,{"kind":"note","text":"z"}\nE,100,mood,{"focus":4}\n', encoding="utf-8")
            got = live_events([read_segment(a), read_segment(b)])
        self.assertEqual([(e["utc_ms"], e["type"]) for e in got], [(100, "mood"), (200, "log")])
        self.assertEqual(got[1]["name"], "x, y")


if __name__ == "__main__":
    unittest.main()
