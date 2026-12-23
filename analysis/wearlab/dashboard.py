"""WearLab Viewer: a local, read-only dashboard over the Bronze/Silver/Gold data. No dependencies, no network, no write access.

usage: python -m wearlab.dashboard <data_root> [--port 8765] [--open]
Serves http://127.0.0.1:<port> only (never the LAN): the data are health and location recordings.
"""
from __future__ import annotations

import argparse
import json
import math
import re
import threading
import webbrowser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

import numpy as np
import pandas as pd

from . import FEATURE_SET
from .qc import session_qc
from .study import phases as study_phases
from .session_io import Session

WEB = Path(__file__).with_name("web")
SID = re.compile(r"^[A-Za-z0-9_\-]+$")


def clean(o):
    """JSON-safe: NaN/inf -> null, numpy -> python."""
    if isinstance(o, dict):
        return {k: clean(v) for k, v in o.items()}
    if isinstance(o, (list, tuple)):
        return [clean(v) for v in o]
    if isinstance(o, (np.integer,)):
        return int(o)
    if isinstance(o, (float, np.floating)):
        return None if not math.isfinite(o) else float(o)
    if isinstance(o, (np.bool_,)):
        return bool(o)
    return o


def decimate(t: np.ndarray, v: np.ndarray, max_points: int) -> tuple[np.ndarray, np.ndarray]:
    """Min/max bucket decimation: keeps every peak (a plain stride would erase the artefacts we are looking for)."""
    n = len(t)
    if n <= max_points:
        return t, v
    buckets = max(1, max_points // 2)
    edges = np.linspace(0, n, buckets + 1).astype(int)
    keep = []
    for a, b in zip(edges[:-1], edges[1:]):
        if b <= a:
            continue
        seg = v[a:b]
        if np.isnan(seg).all():
            keep.append(a)
            continue
        i, j = a + int(np.nanargmin(seg)), a + int(np.nanargmax(seg))
        keep.extend(sorted({i, j}))
    idx = np.array(keep)
    return t[idx], v[idx]


class Data:
    def __init__(self, root: Path):
        self.root = root
        self.gold = pd.read_parquet(root / "gold" / f"features_{FEATURE_SET}.parquet")
        self.manifest = json.loads((root / "gold" / "feature_manifest.json").read_text())
        self._qc: dict[str, dict] = {}
        self._lock = threading.Lock()

    # ---- locating files
    def bronze(self, sid: str) -> Path:
        return next((self.root / "bronze").rglob(f"{sid}/_bronze.json")).parent

    def silver(self, sid: str) -> Path:
        return self.root / "silver" / sid

    def windows(self, sid: str) -> pd.DataFrame:
        return self.gold[self.gold["session_id"] == sid].reset_index(drop=True)

    def known(self, sid: str) -> bool:
        return bool(SID.match(sid)) and (self.gold["session_id"] == sid).any()

    def qc(self, sid: str) -> dict:
        with self._lock:
            if sid not in self._qc:
                self._qc[sid] = session_qc(self.bronze(sid), self.silver(sid), self.windows(sid))
            return self._qc[sid]

    # ---- API payloads
    def overview(self) -> dict:
        rows = []
        for sid, w in self.gold.groupby("session_id", sort=False):
            q = self.qc(sid)
            sev = pd.Series([i["severity"] for i in q["issues"]]).value_counts().to_dict()
            rows.append(dict(
                id=sid, participant=w["participant_id"].iloc[0], start_utc_ns=int(w["utc_start_ns"].min()),
                local_hour=float(w["local_hour"].iloc[0]), windows=len(w), duration_s=q["duration_s"], status=q["status"],
                errors=int(sev.get("error", 0)), warnings=int(sev.get("warn", 0)), info=int(sev.get("info", 0)),
                yields=q["yields"], battery=q["battery"], study=bool(w["phase_type"].notna().any()) if "phase_type" in w else False,
                top_issue=q["issues"][0]["message"] if q["issues"] else None))
        rows.sort(key=lambda r: r["start_utc_ns"], reverse=True)
        tot = sum(r["duration_s"] for r in rows)
        return clean(dict(sessions=rows, totals=dict(sessions=len(rows), hours=tot / 3600,
                          with_errors=sum(1 for r in rows if r["errors"]), feature_set=self.manifest["feature_set"],
                          window_s=self.manifest["window_s"], thresholds=self.manifest["thresholds"])))

    def session(self, sid: str) -> dict:
        w = self.windows(sid)
        q = self.qc(sid)
        s = Session(self.bronze(sid), json.loads((self.bronze(sid) / "manifest.json").read_text()), {}, pd.DataFrame())
        ev_f = self.bronze(sid) / "events.jsonl"
        s.events = pd.read_json(ev_f, lines=True) if ev_f.exists() and ev_f.stat().st_size else pd.DataFrame()
        ph = study_phases(s)
        mk = s.events[s.events["event"] == "marker"] if len(s.events) else s.events
        cols = ["t_start_s", "t_end_s", "phase", "phase_type", "usable_motion", "usable_ppg", "usable_hrv", "usable_eda", "on_body",
                "acc_dyn_sd", "ppg_sqi", "pulse_rate_bpm", "hr_device_median_bpm", "hr_mean_bpm", "rmssd_ms", "sdnn_ms", "scl_median_uS",
                "scr_count", "skin_temp_mean_c", "motion_contamination", "battery_pct", "acc_coverage", "ppg_coverage", "eda_valid_ratio", "hr_valid_ratio"]
        study_cols = [c for c in w.columns if c.startswith(("stroop_", "cpt_", "ema_"))]
        return clean(dict(
            id=sid, qc=q, windows=w[[c for c in cols if c in w]].to_dict("records"),
            phases=ph.to_dict("records"), markers=[m / 1e9 for m in mk["session_offset_ns"]] if len(mk) else [],
            study={c: w[c].iloc[0] for c in study_cols} if len(w) and study_cols else {},
            streams=sorted(p.stem for p in self.silver(sid).glob("*.parquet") if p.stem != "windows"),
            start_utc_ns=int(w["utc_start_ns"].min()), local_hour=float(w["local_hour"].iloc[0])))

    def series(self, sid: str, stream: str, col: str, valid: bool, t0: float, t1: float, max_points: int) -> dict:
        f = self.silver(sid) / f"{stream}.parquet"
        if not f.exists():
            return dict(t=[], v=[])
        d = pd.read_parquet(f)
        if col == "mag" and stream in ("ACC", "GYRO"):
            v = np.sqrt(d["x"] ** 2 + d["y"] ** 2 + d["z"] ** 2).to_numpy()
        elif col in d:
            v = d[col].to_numpy(dtype=float)
        else:
            return dict(t=[], v=[])
        if valid:
            mask_col = "ibi_valid" if col == "ibi_ms" and "ibi_valid" in d else "valid"
            if mask_col in d:
                v = np.where(d[mask_col].to_numpy(), v, np.nan)
        t = d["t_s"].to_numpy()
        m = (t >= t0) & (t <= t1)
        t, v = t[m], v[m]
        # A line must not be drawn across missing data: report how large a time step counts as a gap. It scales with the
        # decimation bucket, otherwise a zoomed-out view would break every line.
        raw_dt = np.diff(t)
        med = float(np.median(raw_dt[raw_dt > 0])) if (raw_dt > 0).any() else 0.0
        span = float(t[-1] - t[0]) if len(t) > 1 else 0.0
        gap = max(4 * med, 4 * span / max(max_points // 2, 1)) if len(t) > 1 else 1.0
        t, v = decimate(t, v, max_points)
        return clean(dict(t=np.round(t, 3).tolist(), v=v.tolist(), gap=gap))


def make_handler(data: Data):
    class H(BaseHTTPRequestHandler):
        def log_message(self, *a):  # quiet
            pass

        def _send(self, code: int, body: bytes, ctype: str):
            self.send_response(code)
            self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(body)

        def _json(self, obj, code=200):
            self._send(code, json.dumps(obj, allow_nan=False).encode(), "application/json")

        def do_GET(self):
            # A web page whose name is pointed at 127.0.0.1 (DNS rebinding) must not be able to read health data.
            if (self.headers.get("Host") or "").rsplit(":", 1)[0] not in ("127.0.0.1", "localhost"):
                return self._json({"error": "local access only"}, 403)
            u = urlparse(self.path)
            parts = [p for p in u.path.split("/") if p]
            q = parse_qs(u.query)
            try:
                if not parts:
                    return self._send(200, (WEB / "index.html").read_bytes(), "text/html; charset=utf-8")
                if parts == ["api", "overview"]:
                    return self._json(data.overview())
                if len(parts) == 3 and parts[:2] == ["api", "session"]:
                    if not data.known(parts[2]):
                        return self._json({"error": "unknown session"}, 404)
                    return self._json(data.session(parts[2]))
                if len(parts) == 5 and parts[:2] == ["api", "series"]:
                    sid, stream, col = parts[2:]
                    if not data.known(sid) or not SID.match(stream) or not SID.match(col):
                        return self._json({"error": "bad request"}, 400)
                    g = lambda k, d: float(q.get(k, [d])[0])
                    return self._json(data.series(sid, stream, col, q.get("valid", ["1"])[0] == "1", g("t0", -1e12), g("t1", 1e12), int(g("max", 1600))))
                return self._json({"error": "not found"}, 404)
            except Exception as e:  # never leak a stack trace to the page, but say what failed
                return self._json({"error": f"{type(e).__name__}: {e}"}, 500)

    return H


def serve(root: Path, port: int = 8765, open_browser: bool = False) -> ThreadingHTTPServer:
    data = Data(root)
    srv = ThreadingHTTPServer(("127.0.0.1", port), make_handler(data))  # loopback only
    if open_browser:
        webbrowser.open(f"http://127.0.0.1:{srv.server_address[1]}")
    return srv


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("root")
    ap.add_argument("--port", type=int, default=8765)
    ap.add_argument("--open", action="store_true")
    a = ap.parse_args(argv)
    srv = serve(Path(a.root), a.port, a.open)
    print(f"WearLab Viewer on http://127.0.0.1:{srv.server_address[1]}  (data: {a.root})  Ctrl+C to stop")
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
