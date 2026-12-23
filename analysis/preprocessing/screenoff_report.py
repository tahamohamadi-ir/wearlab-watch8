"""Display-off delivery test: coverage, lost tail, batching and battery of one or more sessions, side by side (stdlib only).

usage: python screenoff_report.py <session_dir> [...]
Coverage = distinct seconds with at least one sample / session length. Acceptance (plan M0): HR >= 95 %, tail < 5 s.
"""
import csv
import json
import sys
from pathlib import Path

STREAMS = ("HR_IBI", "EDA", "PPG", "ACC")


def analyse(d: Path) -> dict:
    m = json.loads((d / "manifest.json").read_text(encoding="utf-8"))
    cfg = json.loads((d / "metadata.json").read_text(encoding="utf-8")).get("sampling_configuration", {})
    start = int(m["start_utc"])
    length = (int(m["end_utc"]) - start) / 1e9 if m.get("end_utc") else float("nan")
    out = dict(session=d.name, length_s=round(length), background=cfg.get("background_sensor_permission"), flush_sec=cfg.get("flush_sec"), streams={})
    for s in STREAMS:
        f = d / f"{s.lower()}.csv"
        if not f.exists():
            continue
        with open(f, encoding="utf-8") as fh:
            t = sorted((int(r["utc_ns"]) - start) / 1e9 for r in csv.DictReader(fh))
        t = [x for x in t if 0 <= x <= length]
        gap = max((b - a for a, b in zip(t, t[1:])), default=0.0)
        out["streams"][s] = dict(coverage=round(100 * len({int(x) for x in t}) / length, 1), tail_s=round(length - t[-1], 1) if t else None, max_gap_s=round(gap, 1))
    ev = [json.loads(line) for line in (d / "events.jsonl").read_text(encoding="utf-8").splitlines() if line.strip()]
    waits = [int(e["detail"].split("oldest_waited_ms=")[1]) / 1000 for e in ev if e["event"] == "batch"]
    out.update(late_batches=len(waits), longest_wait_s=round(max(waits, default=0)),
               restarts=sum(e["event"] == "tracker_restart" for e in ev), flush_failed=sum(e["event"] == "flush_failed" for e in ev))
    sysf = d / "system.csv"
    if sysf.exists():
        with open(sysf, encoding="utf-8") as fh:
            rows = list(csv.DictReader(fh))
        out["display_off_pct"] = round(100 * sum(float(r["screen_interactive"]) == 0 for r in rows) / len(rows))
        out["battery_pct_per_h"] = round((float(rows[0]["battery_pct"]) - float(rows[-1]["battery_pct"])) / (length / 3600), 1)
    hr = out["streams"].get("HR_IBI")
    out["accepted"] = bool(hr and hr["coverage"] >= 95 and hr["tail_s"] < 5)
    return out


if __name__ == "__main__":
    for p in sys.argv[1:]:
        r = analyse(Path(p))
        print(json.dumps({k: v for k, v in r.items() if k != "streams"}))
        for k, v in r["streams"].items():
            print(f"    {k:7s} {v}")
