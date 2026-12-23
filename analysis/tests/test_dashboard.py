import json
import sys
import tempfile
import threading
import unittest
import urllib.error
import urllib.request
from pathlib import Path

import numpy as np
import pandas as pd

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
sys.path.insert(0, str(Path(__file__).resolve().parent))
from wearlab import dashboard, pipeline  # noqa: E402
from test_pipeline import make_session  # noqa: E402


def codes(q):
    return {i["code"] for i in q["issues"]}


def lake(mutate=None, events=None, **kw):
    tmp = Path(tempfile.mkdtemp())
    d = make_session(tmp, **kw)
    if mutate:
        mutate(d)
    if events:
        with open(d / "events.jsonl", "a") as f:
            for e in events:
                f.write("\n" + json.dumps(e))
    pipeline.run([str(d)], tmp / "out", window_s=30.0, verify=False)
    return tmp / "out", d.name


class QcTests(unittest.TestCase):
    def qc(self, **kw):
        root, sid = lake(**kw)
        return dashboard.Data(root).qc(sid)

    def test_clean_session_has_no_errors(self):
        q = self.qc()
        self.assertFalse([i for i in q["issues"] if i["severity"] == "error"], q["issues"])
        self.assertEqual(q["status"], "COMPLETED")

    def test_charger_is_reported_as_error_with_advice(self):
        def charge(d):
            s = pd.read_csv(d / "system.csv"); s["charging"] = 1.0; s.to_csv(d / "system.csv", index=False)
        q = self.qc(mutate=charge)
        i = next(i for i in q["issues"] if i["code"] == "CHARGING")
        self.assertEqual(i["severity"], "error")
        self.assertIn("exclude", i["action"])

    def test_off_body(self):
        self.assertIn("OFF_BODY", codes(self.qc(worn=False)))

    def test_restarts_of_old_app_versions_are_reported_as_app_bug(self):
        ev = [{"utc_ns": 0, "monotonic_ns": 0, "session_offset_ns": 10**10, "event": "tracker_silent", "detail": "HR_IBI no data for 15s"}]
        q = self.qc(events=ev)
        i = next(i for i in q["issues"] if i["code"] == "TRACKER_STALL")
        self.assertTrue(i["evidence"]["app_bug"])
        self.assertIn("v0.6", i["action"])

    def test_vigorous_motion_flagged(self):
        self.assertIn("MOTION", codes(self.qc(still=False)))

    def test_large_gap_is_reported_as_missing_data(self):
        def cut(d):
            e = pd.read_csv(d / "eda.csv"); e = e[(e.session_offset_ns < 15e9) | (e.session_offset_ns > 45e9)]; e.to_csv(d / "eda.csv", index=False)
        q = self.qc(mutate=cut)
        self.assertTrue(any(i["code"] == "MISSING" and i["evidence"]["stream"] == "EDA" for i in q["issues"]), q["issues"])

    def test_errors_sort_before_warnings(self):
        def charge(d):
            s = pd.read_csv(d / "system.csv"); s["charging"] = 1.0; s.to_csv(d / "system.csv", index=False)
        q = self.qc(mutate=charge, still=False)
        sev = [i["severity"] for i in q["issues"]]
        self.assertEqual(sev, sorted(sev, key={"error": 0, "warn": 1, "info": 2}.get))


class DecimateTests(unittest.TestCase):
    def test_spike_survives_decimation(self):
        t = np.arange(100_000.0); v = np.zeros(100_000); v[54_321] = 9.0; v[77_777] = -7.0
        dt, dv = dashboard.decimate(t, v, 1000)
        self.assertLessEqual(len(dt), 1100)
        self.assertEqual(dv.max(), 9.0); self.assertEqual(dv.min(), -7.0)
        self.assertTrue(np.all(np.diff(dt) > 0))

    def test_short_series_untouched(self):
        t, v = np.arange(10.0), np.arange(10.0)
        self.assertEqual(len(dashboard.decimate(t, v, 1000)[0]), 10)

    def test_clean_removes_nan(self):
        self.assertEqual(json.dumps(dashboard.clean({"a": float("nan"), "b": np.float64(1.5), "c": [float("inf")]}), allow_nan=False),
                         '{"a": null, "b": 1.5, "c": [null]}')


class ServerTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.root, cls.sid = lake()
        cls.srv = dashboard.serve(cls.root, port=0)
        cls.port = cls.srv.server_address[1]
        threading.Thread(target=cls.srv.serve_forever, daemon=True).start()

    @classmethod
    def tearDownClass(cls):
        cls.srv.shutdown(); cls.srv.server_close()

    def test_other_host_names_are_refused(self):
        r = urllib.request.Request(f"http://127.0.0.1:{self.port}/api/overview", headers={"Host": "evil.example:8765"})
        with self.assertRaises(urllib.error.HTTPError) as e:
            urllib.request.urlopen(r, timeout=10)
        self.assertEqual(e.exception.code, 403)

    def get(self, path):
        with urllib.request.urlopen(f"http://127.0.0.1:{self.port}{path}", timeout=10) as r:
            return r.status, r.read()

    def test_loopback_only(self):
        self.assertEqual(self.srv.server_address[0], "127.0.0.1")

    def test_index_and_overview(self):
        st, body = self.get("/")
        self.assertEqual(st, 200); self.assertIn(b"WearLab Viewer", body)
        o = json.loads(self.get("/api/overview")[1])
        self.assertEqual(o["totals"]["sessions"], 1)
        self.assertEqual(o["sessions"][0]["id"], self.sid)

    def test_session_payload_has_findings_health_and_windows(self):
        s = json.loads(self.get(f"/api/session/{self.sid}")[1])
        self.assertIn("issues", s["qc"]); self.assertTrue(s["qc"]["health"]); self.assertEqual(len(s["windows"]), 2)
        self.assertIn("ACC", s["streams"])

    def test_series_zoom_returns_only_requested_range(self):
        r = json.loads(self.get(f"/api/series/{self.sid}/ACC/mag?valid=0&t0=10&t1=20&max=500")[1])
        self.assertTrue(r["t"]); self.assertGreaterEqual(min(r["t"]), 9.9); self.assertLessEqual(max(r["t"]), 20.1)
        self.assertAlmostEqual(float(np.median(r["v"])), 9.81, delta=0.1)

    def test_invalid_hr_samples_are_masked_not_plotted(self):
        r = json.loads(self.get(f"/api/series/{self.sid}/HR_IBI/hr?valid=1&max=500")[1])
        self.assertTrue(any(v is not None for v in r["v"]))

    def test_unknown_session_and_traversal_are_rejected(self):
        for p in ("/api/session/nope", "/api/session/..%2f..%2fetc", f"/api/series/{self.sid}/..%2fACC/mag"):
            with self.assertRaises(urllib.error.HTTPError) as cm:
                self.get(p)
            self.assertIn(cm.exception.code, (400, 404))
            cm.exception.close()


if __name__ == "__main__":
    unittest.main()


class GapTests(unittest.TestCase):
    def test_series_reports_gap_threshold_so_lines_break_at_missing_data(self):
        def cut(d):
            e = pd.read_csv(d / "eda.csv"); e = e[(e.session_offset_ns < 15e9) | (e.session_offset_ns > 45e9)]; e.to_csv(d / "eda.csv", index=False)
        root, sid = lake(mutate=cut)
        r = dashboard.Data(root).series(sid, "EDA", "skin_conductance_uS", True, -1e9, 1e9, 1600)
        t = np.array(r["t"])
        self.assertTrue((np.diff(t) > r["gap"]).any())      # the 30 s hole exceeds the gap threshold
        self.assertLess(r["gap"], 10)                        # but ordinary 1 s steps do not
        self.assertTrue((np.diff(t)[np.diff(t) < r["gap"]] <= r["gap"]).all())
