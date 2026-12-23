"""Automatic data-quality control of one session: per-stream health table + a list of concrete issues.

Every issue carries severity, plain-language message, the numbers behind it and what to do about it. The rules encode
problems actually met on the Watch8 (tracker restarts, charger, off-wrist, GPS without fix); thresholds are provisional.
"""
from __future__ import annotations

import json
from pathlib import Path

import numpy as np
import pandas as pd

NOMINAL_HZ = {"PPG": 25.0, "EDA": 1.0, "HR_IBI": 1.0, "BARO": 10.0, "LIGHT": 7.0, "SYSTEM": 0.1, "SKIN_TEMP": 1 / 60,
              "SKIN_TEMP_OD": 0.2, "LOCATION": 1.0}
MOTION = ("ACC", "GYRO", "ROTATION", "MAG")
STATUS_COL = {"EDA": "status", "HR_IBI": "hr_status", "PPG": "green_status"}
SEVERITY_ORDER = {"error": 0, "warn": 1, "info": 2}


def issue(sev: str, code: str, msg: str, action: str = "", **evidence) -> dict:
    return dict(severity=sev, code=code, message=msg, action=action, evidence=evidence)


def stream_health(name: str, df: pd.DataFrame, requested_rate: float) -> dict:
    n = len(df)
    out = dict(stream=name, samples=n)
    if n == 0:
        return {**out, "observed_hz": 0.0, "nominal_hz": NOMINAL_HZ.get(name), "missing_pct": None, "valid_pct": None, "max_gap_s": None, "status": {}}
    nominal = NOMINAL_HZ.get(name, requested_rate if name in MOTION else None)
    t = df["t_s"].to_numpy()
    win = df["window"].to_numpy() if "window" in df else np.zeros(n, int)
    same = win[1:] == win[:-1]
    dt = np.diff(t)[same]
    pos = dt[dt > 0]
    med = float(np.median(pos)) if len(pos) else 0.0
    gaps = pos[pos > 3 * med] if med else pos[:0]
    active = float(pos.sum()) if len(pos) else 0.0
    out.update(
        nominal_hz=nominal,
        observed_hz=round(float((n - len(np.unique(win))) / active), 3) if active > 0 else 0.0,
        missing_pct=round(float((gaps - med).sum() / active * 100), 1) if active > 0 and med else 0.0,
        max_gap_s=round(float(pos.max()), 2) if len(pos) else 0.0,
        valid_pct=round(float(df["valid"].mean() * 100), 1) if "valid" in df else None,
    )
    sc = STATUS_COL.get(name)
    out["status"] = {str(int(k)): int(v) for k, v in df[sc].value_counts().items()} if sc and sc in df else {}
    return out


def _events(root_bronze: Path) -> pd.DataFrame:
    f = root_bronze / "events.jsonl"
    return pd.read_json(f, lines=True) if f.exists() and f.stat().st_size else pd.DataFrame(columns=["event", "detail", "session_offset_ns"])


def session_qc(bronze_dir: Path, silver_dir: Path, windows: pd.DataFrame) -> dict:
    manifest = json.loads((bronze_dir / "manifest.json").read_text()) if (bronze_dir / "manifest.json").exists() else {}
    meta = json.loads((bronze_dir / "metadata.json").read_text()) if (bronze_dir / "metadata.json").exists() else {}
    bz = json.loads((bronze_dir / "_bronze.json").read_text())
    ev = _events(bronze_dir)
    req = float(meta.get("sampling_configuration", {}).get("requested_rate_hz", 50))
    streams = {p.stem: pd.read_parquet(p) for p in silver_dir.glob("*.parquet") if p.stem != "windows"}
    health = [stream_health(n, d, req) for n, d in sorted(streams.items())]
    H = {h["stream"]: h for h in health}
    issues: list[dict] = []
    nwin = max(len(windows), 1)

    # --- integrity
    if bz.get("problems"):
        issues.append(issue("error", "INTEGRITY", "Files differ from the watch's own manifest.", "Re-transfer the session; do not analyse this copy.", problems=bz["problems"]))
    if manifest.get("status") not in (None, "COMPLETED"):
        issues.append(issue("error", "STATUS", f"Session ended as {manifest.get('status')}.", "Use only the data before the interruption; check events.jsonl.", status=manifest.get("status")))
    for k, v in (manifest.get("streams") or {}).items():
        if v.get("overflow_dropped"):
            issues.append(issue("error", "OVERFLOW", f"{k}: {v['overflow_dropped']} samples were dropped in the app buffer.", "Lower the sample rate or report this as an app bug.", stream=k))
        if v.get("error"):
            issues.append(issue("warn", "SENSOR_ERROR", f"{k}: {v['error']}", "Check sensor permissions / Developer mode.", stream=k))

    # --- per-stream completeness
    for n, h in H.items():
        if n in ("OFFBODY", "STEPS", "SYSTEM", "SKIN_TEMP", "SKIN_TEMP_OD"):
            continue
        if h["samples"] == 0:
            issues.append(issue("warn", "NO_DATA", f"{n}: no samples" + (" (GPS needs a sky view; indoors it never gets a fix)." if n == "LOCATION" else "."),
                                "Record outdoors." if n == "LOCATION" else "Check availability on the Sensors screen.", stream=n))
        elif (h["missing_pct"] or 0) > 10:
            sev = "error" if h["missing_pct"] > 30 else "warn"
            issues.append(issue(sev, "MISSING", f"{n}: {h['missing_pct']}% of the recording time has no samples (longest gap {h['max_gap_s']} s).",
                                "See the tracker-restart finding, if any." if n in ("PPG", "HR_IBI", "EDA") else "", stream=n, missing_pct=h["missing_pct"]))
    for n, lo, label in (("EDA", 80, "EDA"), ("HR_IBI", 50, "heart rate"), ("PPG", 90, "PPG")):
        h = H.get(n)
        if h and h["samples"] and h["valid_pct"] is not None and h["valid_pct"] < lo:
            issues.append(issue("warn", "LOW_VALID", f"Only {h['valid_pct']}% of {label} samples carry a valid device status (need >= {lo}%).",
                                "Tighten the strap, keep the arm still, wait for the sensor to settle.", stream=n, status=h["status"]))

    # --- tracker restarts. App versions before 0.6 restarted a tracker after 10-15 s of silence, although with the display
    # off the SDK simply delivers in batches: the restart itself discarded the waiting data.
    silent = ev[ev["event"] == "tracker_silent"] if len(ev) else ev
    if len(silent):
        who = sorted({str(d).split()[0] for d in silent["detail"]})
        old = _version(meta.get("research_app_version")) < (0, 6)
        issues.append(issue("warn", "TRACKER_STALL",
                            f"{', '.join(who)} restarted {len(silent)} times" + (" by the app itself (bug before v0.6), which discarded batched data." if old else " after a long silence."),
                            "Not recoverable; record again with app v0.6 or later." if old else "Check Health Platform Developer mode and the background sensor permission.",
                            stalls=len(silent), app_bug=old))

    # --- context: charger / off-wrist / battery
    sysd = streams.get("SYSTEM")
    if sysd is not None and len(sysd):
        ch = float((sysd["charging"] == 1).mean() * 100)
        if ch > 0:
            issues.append(issue("error" if ch > 50 else "warn", "CHARGING", f"The watch was on the charger {ch:.0f}% of the session.",
                                "Physiology on a charger is not a wrist signal; exclude these windows.", charging_pct=ch))
        b0, b1 = float(sysd["battery_pct"].iloc[0]), float(sysd["battery_pct"].iloc[-1])
        hours = (sysd["t_s"].iloc[-1] - sysd["t_s"].iloc[0]) / 3600
        if hours > 0.05 and ch == 0 and (b0 - b1) / hours > 15:
            issues.append(issue("warn", "BATTERY", f"Battery fell {b0:.0f}% -> {b1:.0f}% ({(b0 - b1) / hours:.0f}%/h).", "Shorten sessions or use periodic windows.", drain_pct_per_h=(b0 - b1) / hours))
    if "on_body" in windows and windows["on_body"].notna().any():
        off = float((windows["on_body"] == 0).mean() * 100)
        if off > 0:
            issues.append(issue("error" if off > 50 else "warn", "OFF_BODY", f"The off-body detector reports 'not worn' for {off:.0f}% of windows.", "Wear the watch snug on the wrist.", off_body_pct=off))

    # --- movement
    if "acc_dyn_sd" in windows:
        mv = float((windows["acc_dyn_sd"] > 1.0).mean() * 100)
        if mv > 30:
            issues.append(issue("warn", "MOTION", f"The wrist moved too much for physiology in {mv:.0f}% of windows (acc sd > 1 m/s2).", "Rest the forearm on the table.", moving_pct=mv))

    # --- clock
    sync = ev[ev["event"] == "clock_sync"] if len(ev) else ev
    if len(sync) >= 3:
        off_ms = np.array([int(str(d).split("=")[1]) / 1e6 for d in sync["detail"] if "=" in str(d)])
        if len(off_ms) and np.ptp(off_ms) > 50:
            issues.append(issue("warn", "CLOCK", f"UTC-minus-monotonic moved by {np.ptp(off_ms):.0f} ms during the session (wall clock adjusted).", "Use the monotonic timestamps for ordering.", range_ms=float(np.ptp(off_ms))))

    # --- usable yield
    yields = {k: float(windows[c].mean() * 100) for k, c in (("motion", "usable_motion"), ("PPG", "usable_ppg"), ("HRV", "usable_hrv"), ("EDA", "usable_eda")) if c in windows}
    if "HR_IBI" in H and yields.get("HRV", 100) < 30:
        issues.append(issue("info", "HRV_YIELD", f"Only {yields['HRV']:.0f}% of windows allow HRV.", "HRV needs >= 20 valid beats per window: stay still with the screen on.", **yields))
    issues.sort(key=lambda i: SEVERITY_ORDER[i["severity"]])
    return dict(health=health, issues=issues, yields=yields, status=manifest.get("status"), battery=_battery(sysd),
                duration_s=float(max((d["t_s"].max() for d in streams.values() if len(d)), default=0) - min((d["t_s"].min() for n, d in streams.items() if len(d) and n not in ("OFFBODY", "STEPS")), default=0)))


def _version(v) -> tuple[int, ...]:
    try:
        return tuple(int(x) for x in str(v).split(".")[:2])
    except ValueError:
        return (0, 0)


def _battery(sysd):
    if sysd is None or not len(sysd):
        return None
    return dict(start=float(sysd["battery_pct"].iloc[0]), end=float(sysd["battery_pct"].iloc[-1]), temp_c=float(sysd["battery_temp_c"].mean()))
