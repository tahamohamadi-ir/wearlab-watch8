"""Simulated weeks for the design prototype and the tests. The effects are planted, so the analysis can be checked against
them. Never mixed with recorded data: every export carries simulated=true.

usage: python -m wearlab.simulate <out.json>
"""
from __future__ import annotations

import json
import sys

import numpy as np

from . import daily as D

N = 57            # days; the last one is "today" and ends at NOW
NOW = 18 * 60 + 40
OFF = (31, 32, 33)  # nights with raised heart rate + skin temperature and lowered HRV


def simulate(n: int = N, seed: int = 11) -> dict:
    r = np.random.default_rng(seed)
    T = n * D.DAY
    hr, steps, angle, worn = np.full(T, np.nan), np.zeros(T), np.zeros(T), np.ones(T, bool)
    truth, ibi, skin, mood = [], [], [], []
    for d in range(n):
        weekend = d % 7 in (5, 6)
        bed = int(r.normal(15 + 35 * weekend, 22)); dur = int(r.normal(442 + 25 * weekend, 34))
        if d == n - 1:
            bed, dur = 18, 402
        wake = bed + dur; o = d * D.DAY; off = d in OFF
        a = max(o + bed, 0); b = min(o + wake, T)
        m = np.arange(D.DAY)
        base = 66 + r.normal(0, 3.2) * (d < n - 1) + 7 * np.sin((m - 9 * 60) / D.DAY * 2 * np.pi)
        base[max(bed, 0):wake] = 55 - 4 * np.sin(np.linspace(0, np.pi, wake - max(bed, 0))) + (7 if off else 0)
        noise = np.convolve(r.normal(0, 4.6, D.DAY + 14), np.ones(15) / 15 ** .5 / 1.6, "valid")
        x = base + noise + r.normal(0, 1.2)
        ang = np.cumsum(r.normal(0, 16, D.DAY)) % 120 - 60
        k = m[max(bed, 0):wake]
        ang[k] = np.repeat(r.uniform(-60, 60, 40), 40)[: len(k)]
        s = np.where(r.random(D.DAY) < .13, r.integers(8, 55, D.DAY), 0.); s[: wake] = 0; s[23 * 60:] *= .3
        walks = [(8 * 60 + 20 + int(r.integers(-15, 15)), int(r.integers(14, 28)), 108)] + ([(17 * 60 + int(r.integers(-30, 40)), int(r.integers(16, 40)), 112)] if r.random() < .55 else [])
        if d == n - 1:
            walks = [(8 * 60 + 18, 26, 110), (17 * 60, 38, 158)]
        elif d % 4 == 1:
            walks.append((18 * 60 + int(r.integers(0, 40)), int(r.integers(26, 42)), 156))
        for st, ln, cad in walks:
            s[st:st + ln] = r.normal(cad, 5, ln)
            x[st:st + ln] += (26 if cad < 130 else 98) * np.sin(np.linspace(.25, 2.9, ln)) ** .5
            x[st + ln: st + ln + 12] += np.linspace(14, 0, 12) * (1 if cad < 130 else 2)
        if d == n - 1:
            x[14 * 60 + 48: 15 * 60 + 22] += 24; s[14 * 60: 15 * 60 + 40] = 0
        hr[o:o + D.DAY], steps[o:o + D.DAY], angle[o:o + D.DAY] = x, s, ang
        c = 12 * 60 + 35 + int(r.integers(-20, 20)); worn[o + c: o + c + int(r.integers(35, 60))] = False
        rm = np.exp(r.normal(np.log(41), .09)) * (.72 if off else 1)
        segs = []
        for _ in range(12):
            e = r.normal(0, rm / np.sqrt(2), 330); segs.append(1050 + e)
        ibi.append(segs); skin.append(float(r.normal(34.4, .16) + (.75 if off else 0)))
        short = (dur - 442) / 34
        mood.append(dict(focus=int(np.clip(round(6 + .95 * short + r.normal(0, 1.15)), 0, 10)), stress=int(np.clip(round(4 + r.normal(0, 1.5) + 2 * off), 0, 10)),
                         mood=int(np.clip(round(6.3 + .5 * short + r.normal(0, 1)), 0, 10)), fatigue=int(np.clip(round(4 - .9 * short + r.normal(0, 1)), 0, 10))))
        truth.append((bed, wake))
    hr[~worn] = np.nan; steps[~worn] = 0
    end = (n - 1) * D.DAY + NOW
    hr[end:] = np.nan; worn[end:] = False; steps[end:] = 0
    return dict(hr=hr, steps=steps, angle=angle, worn=worn, ibi=ibi, skin=skin, mood=mood, truth=truth, n=n)


def analyse(s: dict) -> dict:
    """The full everyday analysis of a minute table; returns plain JSON types."""
    n, hr, steps = s["n"], s["hr"], s["steps"]
    still = D.sustained_inactivity(s["angle"], s["worn"])
    asleep = np.zeros(len(hr), bool); sleep = []
    for d in range(n):
        lo = max(0, d * D.DAY - 720); p = D.sleep_period(still[lo: d * D.DAY + 720])
        if p:
            a, b = p[0] + lo, p[1] + lo; asleep[a:b] = True
            sleep.append(dict(start=a - d * D.DAY, end=b - d * D.DAY, minutes=int(still[a:b].sum())))
        else:
            sleep.append(None)
    day, minute = np.arange(len(hr)) // D.DAY, np.arange(len(hr)) % D.DAY
    rest, nhr, acts, wk = [], [], [], []
    for d in range(n):
        i = slice(d * D.DAY, (d + 1) * D.DAY); z = asleep[i] & np.isfinite(hr[i])
        rest.append(D.resting_hr(hr[i], still[i])); nhr.append(float(np.mean(hr[i][z])) if z.sum() > 120 else None)
        acts.append(dict(steps=int(steps[i].sum()), **D.active_minutes(steps[i])))
    hmax = 190.0; load = []
    for d in range(n):
        i = d * D.DAY; tot = 0.
        for a, b, kind in D.bouts(steps[i:i + D.DAY]):
            seg = hr[i + a:i + b]; t = D.trimp(seg, rest[d] or 55, hmax); tot += t
            wk.append(dict(day=d, start=a, minutes=b - a, kind=kind, hr_mean=round(float(np.nanmean(seg))), hr_max=round(float(np.nanmax(seg))), load=round(t), zones=D.hr_zones(seg, rest[d] or 55, hmax),
                           hr=[None if not np.isfinite(v) else round(float(v)) for v in seg]))
        load.append(round(tot, 1))
    hrv = [D.night_hrv(x) for x in s["ibi"]]
    dur = [x and x["minutes"] for x in sleep]; T = n - 1
    band = D.hourly_band(hr, day, minute, T, steps)
    i = slice(T * D.DAY, n * D.DAY); night_h = D.sleeping_hours(hr, day, minute, T, steps, asleep); waking = band.copy(); waking[night_h] = np.nan
    met = dict(rest_hr=rest, night_hr=nhr, hrv=hrv, skin_temp=s["skin"], sleep_min=dur, steps=[a["steps"] for a in acts])
    judged = {}
    for k, v in met.items():
        r = D.own_range(v[:-1]); judged[k] = dict(value=v[-1], state=D.compare(v[-1], r), **{("range_" + a): b for a, b in r.items()})
    x = dict(sleep_min=dur, hrv=hrv, night_hr=nhr, steps_prev=[None] + met["steps"][:-1], skin_temp=s["skin"], bedtime=[z and z["start"] for z in sleep])
    y = {k: [m[k] for m in s["mood"]] for k in ("focus", "stress", "mood", "fatigue")}
    past = slice(0, T * D.DAY)
    # tapestry: hourly deviation from the own hourly median, last 42 days
    med = np.array([np.nanmedian(hr[(minute // 60 == h) & np.isfinite(hr) & (day < T)]) for h in range(24)])
    tap = [[None if not np.isfinite(hr[d * D.DAY + h * 60:][:60]).sum() >= 3 else round(float(np.nanmean(hr[d * D.DAY + h * 60:][:60]) - med[h]), 1) for h in range(24)] for d in range(n - 42, n)]
    q = lambda v, k=1: None if v is None or not np.isfinite(v) else round(float(v), k)
    flag = [d for d in range(20, n) if D.several_signs(nhr[:d + 1], hrv[:d + 1], s["skin"][:d + 1])]
    return dict(simulated=True, now=NOW, days=n, today=dict(hr=[q(np.nanmean(hr[i][m:m + 5]) if np.isfinite(hr[i][m:m + 5]).any() else np.nan, 0) for m in range(0, D.DAY, 5)],
                steps_h=[int(steps[i][h * 60:h * 60 + 60].sum()) for h in range(24)], band=[[q(a), q(b)] for a, b in band],
                sleeping_hours=night_h, rises=D.unexplained_rises(hr[i], steps[i], waking, minute[i], asleep[i]), unworn=[[int(a), int(b)] for a, b in D._runs(~s["worn"][i]) if a < NOW],
                coverage=round(100 * float(np.isfinite(hr[i][:NOW]).mean()))),
                sleep=sleep, metrics={k: [q(v) for v in z] for k, z in met.items()}, judged={k: {a: (q(b, 2) if isinstance(b, float) else b) for a, b in z.items()} for k, z in judged.items()},
                activity=acts, workouts=wk[-14:], load=load, load7=q(np.mean(load[-7:])), load28=q(np.mean(load[-28:])), hrv_trend=D.hrv_trend(hrv),
                sri=q(D.sleep_regularity_index(asleep[(n - 15) * D.DAY:T * D.DAY], s["worn"][(n - 15) * D.DAY:T * D.DAY])), rhythm=D.rest_activity_rhythm(steps[past], s["worn"][past]),
                mood=s["mood"], together=D.associations(x, y), tapestry=tap, several_signs_days=flag)


if __name__ == "__main__":
    out = analyse(simulate())
    open(sys.argv[1], "w", encoding="utf-8").write(json.dumps(out, separators=(",", ":"), default=float))
    print({k: out[k] for k in ("sri", "rhythm", "hrv_trend", "together", "several_signs_days", "load7", "load28")}, out["today"]["rises"], out["judged"])
