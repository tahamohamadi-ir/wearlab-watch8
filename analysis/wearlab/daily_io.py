"""Reads the everyday segments written by the watch and the phone (format: common/.../daily/DailyFormat.kt) into the minute
table used by `daily.py`.

usage: python -m wearlab.daily_io demo <repo root>     writes the simulated demo and the expected results for the Kotlin tests
"""
from __future__ import annotations

import gzip
import json
import sys
from pathlib import Path

import numpy as np

from . import daily as D
from .features import hrv_features


def _f(s: str) -> float:
    return float(s) if s else float("nan")


def read_segment(path: Path) -> dict:
    opener = gzip.open if str(path).endswith((".gz", ".wlz")) else open
    out = dict(minutes=[], beats=[], events=[], totals=[], bad=0)
    with opener(path, "rt", encoding="utf-8") as fh:
        head = fh.readline().rstrip("\n").split(",")
        if head[:2] != ["#wearlab-daily", "1"]:
            raise ValueError(f"{path}: not a WearLab daily segment")
        out.update(device=head[2], app=head[3], tz_min=int(head[4]))
        for line in fh:
            line = line.rstrip("\n")
            try:
                if line[:2] == "M,":
                    c = line.split(",")
                    out["minutes"].append((int(c[1]), c[2] == "1", _f(c[3]), int(c[4]), int(c[5]), c[6] == "1", _f(c[7]), _f(c[8]), _f(c[9]), int(c[10]), _f(c[11]), int(c[12] or -1)))
                elif line[:2] == "I,":
                    _, t, x = line.split(","); out["beats"].append((int(t), np.array(x.split(), int)))
                elif line[:2] == "E,":
                    _, t, k, j = line.split(",", 3); out["events"].append(dict(utc_ms=int(t), type=k, **json.loads(j)))
                elif line[:2] == "D,":
                    _, d, k, v = line.split(","); out["totals"].append((d, k, float(v)))
                elif line:
                    out["bad"] += 1
            except (ValueError, IndexError):
                out["bad"] += 1  # e.g. a last line cut off by a reboot
    return out


def live_events(segments: list[dict]) -> list[dict]:
    """Entries of all segments in order of time, without those the wearer took back ("gone" records name them)."""
    ev = [e for s in segments for e in s["events"]]
    gone = {(e["of"], e["kind"]) for e in ev if e["type"] == "gone"}
    return sorted((e for e in ev if e["type"] != "gone" and (e["utc_ms"], e["type"]) not in gone), key=lambda e: e["utc_ms"])


def table(segments: list[dict], tz_min: int | None = None) -> dict:
    """Merges segments (partial rows of one minute are combined) into whole local days."""
    tz = segments[-1]["tz_min"] if tz_min is None else tz_min
    rows: dict[int, list] = {}
    for s in segments:
        for r in s["minutes"]:
            o = rows.get(r[0])
            if o is None:
                rows[r[0]] = list(r); continue
            n = o[3] + r[3]
            hr = r[2] if np.isnan(o[2]) else o[2] if np.isnan(r[2]) else (o[2] * o[3] + r[2] * r[3]) / max(1, n)
            rows[r[0]] = [r[0], o[1] and r[1], hr, n, o[4] + r[4], o[5] or r[5]] + [b if isinstance(a, float) and np.isnan(a) else a for a, b in zip(o[6:], r[6:])]
    first = (min(rows) + tz) // D.DAY; n = (max(rows) + tz) // D.DAY - first + 1; T = n * D.DAY
    hr, angle, move, skin = (np.full(T, np.nan) for _ in range(4)); steps = np.zeros(T); worn = np.zeros(T, bool)
    for m, r in rows.items():
        i = m + tz - first * D.DAY
        worn[i], hr[i], steps[i], angle[i], move[i], skin[i] = r[1], r[2], r[4], r[6], r[7], r[10]
    buckets: dict[int, list] = {}
    for s in segments:
        for t, x in s["beats"]:
            buckets.setdefault((t // 60000 + tz - first * D.DAY) // 5, []).append(x)
    return dict(n=int(n), first_day=int(first), hr=hr, steps=steps, worn=worn, angle=angle, move=move, skin_min=skin, buckets=buckets)


def nights(t: dict) -> dict:
    """Skin temperature and beat segments of each night, from the sleep window found by `daily.sleep_period`."""
    still = D.sustained_inactivity(t["angle"], t["worn"], within=t["move"]); skin, ibi = [], []
    for d in range(t["n"]):
        lo = max(0, d * D.DAY - 720); p = D.sleep_period(still[lo: d * D.DAY + 720])
        z = t["skin_min"][p[0] + lo:p[1] + lo] if p else np.array([])
        skin.append(float(np.nanmean(z)) if np.isfinite(z).sum() > 60 else None)
        ibi.append([np.concatenate(t["buckets"][b]) for b in range((p[0] + lo) // 5, (p[1] + lo - 1) // 5 + 1) if b in t["buckets"]] if p else [])
    return dict(skin=skin, ibi=ibi)


def demo(root: Path) -> None:
    from .simulate import NOW, analyse, simulate
    s = simulate(); end = (s["n"] - 1) * D.DAY + NOW
    lines = ["#wearlab-daily,1,demo,simulated,0"]
    f = lambda v, k: "" if not np.isfinite(v) else f"{v:.{k}f}"
    temp = np.full(len(s["hr"]), np.nan)
    for d, (a, b) in enumerate(s["truth"]):
        temp[max(0, d * D.DAY + a):d * D.DAY + b] = s["skin"][d]
    for i in range(end):
        lines.append(f"M,{i},{int(s['worn'][i])},{f(s['hr'][i], 1)},{int(np.isfinite(s['hr'][i])) * 60},{int(s['steps'][i])},0,{f(s['angle'][i], 1)},,,0,{f(temp[i], 2)},")
    for d, segs in enumerate(s["ibi"]):
        t0 = (d * D.DAY + s["truth"][d][0]) // 5 * 5 + 60
        for k, x in enumerate(segs):
            lines.append(f"I,{(t0 + 25 * k) * 60000 + 2000}," + " ".join(str(int(round(v))) for v in x[:270]))
        lines.append(f"E,{(d * D.DAY + 630) * 60000},mood," + json.dumps(s["mood"][d], separators=(",", ":")))
    # not ".gz": the Android build would unpack and rename it
    asset = root / "phone-gateway/src/main/assets/demo.wlz"; asset.parent.mkdir(parents=True, exist_ok=True)
    asset.write_bytes(gzip.compress(("\n".join(lines) + "\n").encode(), 9, mtime=0))
    t = table([read_segment(asset)])
    out = analyse(dict(t, mood=s["mood"], **nights(t)))
    q = {f"rmssd_{k}": hrv_features(np.array(x), min_beats=20)["rmssd_ms"] for k, x in {"clean": s["ibi"][0][0][:200].round(), "artefacts": np.where(np.arange(200) % 23 == 5, 1600, s["ibi"][1][0][:200].round())}.items()}
    x = {"clean": [int(v) for v in s["ibi"][0][0][:200].round()], "artefacts": [int(v) for v in np.where(np.arange(200) % 23 == 5, 1600, s["ibi"][1][0][:200].round())]}
    exp = {k: out[k] for k in ("sleep", "metrics", "judged", "activity", "load", "hrv_trend", "sri", "together", "several_signs_days", "tapestry")}
    exp.update(rises=out["today"]["rises"], sleeping_hours=out["today"]["sleeping_hours"], band=out["today"]["band"], workouts=[{k: w[k] for k in ("day", "start", "minutes", "kind", "hr_mean", "hr_max", "load", "zones")} for w in out["workouts"]], rmssd=q, ibi=x)
    (root / "common/src/test/resources/expected.json").write_text(json.dumps(exp, separators=(",", ":"), default=float), encoding="utf-8")
    print(asset.stat().st_size, "bytes;", len(lines), "lines;", out["together"], out["several_signs_days"], out["today"]["rises"])


if __name__ == "__main__":
    if sys.argv[1] == "demo":
        demo(Path(sys.argv[2]))
