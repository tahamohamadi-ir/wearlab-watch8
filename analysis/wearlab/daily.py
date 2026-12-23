"""Everyday analysis: minute records -> sleep, heart, activity, regularity, own-baseline comparisons and associations.

Reference implementation for the phone app (the Kotlin port is tested against the same vectors). Rules:
  * every output is a published, transparent quantity or a plain comparison with the wearer's own past - no composite score;
  * missing data gives None / "learning", never a guess and never 0;
  * associations say "goes together", never "causes", and are only reported with enough days and after FDR correction.

Minute table columns: t (minutes since local midnight of day 0), worn (bool), hr, steps, angle (forearm z-angle, deg).
Not medical: nothing here detects or excludes a disease.
"""
from __future__ import annotations

import math
import warnings

import numpy as np
from scipy import stats

from .features import hrv_features

DAY = 1440
MIN_NIGHTS_RANGE = 14     # own range is shown from two weeks on; before that the app says "learning"
RANGE_DAYS = 28


# ------------------------------------------------------------------------------------------------ sleep window

def sustained_inactivity(angle: np.ndarray, worn: np.ndarray, deg: float = 5.0, minutes: int = 5, within: np.ndarray | None = None) -> np.ndarray:
    """van Hees et al. 2015 (GGIR defaults): no z-angle change above 5 degrees for at least 5 minutes. `within` = largest change
    between 5-s epochs inside each minute, so an arm that moves and returns also counts as movement."""
    move = np.abs(np.diff(angle, prepend=angle[:1])) > deg
    if within is not None:
        move |= np.nan_to_num(within) > deg
    move |= ~worn | ~np.isfinite(angle)
    out = np.zeros(len(angle), bool)
    start = 0
    for i in np.append(np.nonzero(move)[0], len(angle)):
        if i - start >= minutes:
            out[start:i] = True
        start = i + 1
    return out


def _runs(mask: np.ndarray) -> list[tuple[int, int]]:
    d = np.diff(np.concatenate([[0], mask.astype(int), [0]]))
    return list(zip(np.nonzero(d == 1)[0], np.nonzero(d == -1)[0]))


def sleep_period(still: np.ndarray, min_block: int = 30, bridge: int = 60) -> tuple[int, int] | None:
    """Main sleep of one noon-to-noon day, after the last steps of HDCZA (van Hees 2018): keep still blocks > 30 min,
    bridge gaps < 60 min, take the longest. Indices into `still`; None when nothing qualifies."""
    blocks = [r for r in _runs(still) if r[1] - r[0] > min_block]
    if not blocks:
        return None
    merged = [list(blocks[0])]
    for a, b in blocks[1:]:
        if a - merged[-1][1] < bridge:
            merged[-1][1] = b
        else:
            merged.append([a, b])
    a, b = max(merged, key=lambda r: r[1] - r[0])
    return (int(a), int(b)) if b - a >= 120 else None


def sleep_regularity_index(asleep: np.ndarray, valid: np.ndarray, min_pairs_h: float = 120) -> float | None:
    """SRI: how often the state (asleep / awake) is the same 24 h apart, scaled so that 100 = identical days and
    0 = random. Needs 120 h of valid pairs (Windred et al. 2024)."""
    a, b = asleep[:-DAY], asleep[DAY:]
    ok = valid[:-DAY] & valid[DAY:]
    if ok.sum() < min_pairs_h * 60:
        return None
    return float(200.0 * np.mean(a[ok] == b[ok]) - 100.0)


# ------------------------------------------------------------------------------------------------ heart

def resting_hr(hr: np.ndarray, still: np.ndarray, width: int = 30) -> float | None:
    """Lowest 30-minute mean of still, valid minutes (at least 80 % of the window present)."""
    ok = still & np.isfinite(hr)
    if ok.sum() < width:
        return None
    k = np.ones(width)
    n = np.convolve(ok, k, "valid")
    s = np.convolve(np.where(ok, hr, 0.0), k, "valid")
    good = n >= 0.8 * width
    return float((s[good] / n[good]).min()) if good.any() else None


def night_hrv(ibi_segments: list[np.ndarray]) -> float | None:
    """Median RMSSD over 5-minute segments of the night; at least 6 usable segments (30 min)."""
    r = [hrv_features(x, min_beats=100)["rmssd_ms"] for x in ibi_segments]
    r = [x for x in r if math.isfinite(x)]
    return float(np.median(r)) if len(r) >= 6 else None


def hourly_band(hr: np.ndarray, day: np.ndarray, minute: np.ndarray, today: int, steps: np.ndarray) -> np.ndarray:
    """Own usual heart rate by hour: 10th-90th percentile over the previous 28 days, without walking minutes.
    Returns (24, 2) with NaN where an hour has fewer than 7 days of data."""
    m = (day < today) & (day >= today - RANGE_DAYS) & np.isfinite(hr) & (steps < 60)
    out = np.full((24, 2), np.nan)
    for h in range(24):
        k = m & (minute // 60 == h)
        if len(np.unique(day[k])) >= 7:
            out[h] = np.percentile(hr[k], [10, 90])
    return out


def sleeping_hours(hr: np.ndarray, day: np.ndarray, minute: np.ndarray, today: int, steps: np.ndarray, asleep: np.ndarray) -> list[int]:
    """Hours whose usual range comes mostly from sleep. It says nothing about being awake then, so a late evening is not a "rise"."""
    m = (day < today) & (day >= today - RANGE_DAYS) & np.isfinite(hr) & (steps < 60)
    return [h for h in range(24) if (k := m & (minute // 60 == h)).any() and asleep[k].mean() > 0.5]


def unexplained_rises(hr: np.ndarray, steps: np.ndarray, band: np.ndarray, minute: np.ndarray, asleep: np.ndarray,
                      min_len: int = 10, cooldown: int = 30, bridge: int = 12, min_above: float = 5.0) -> list[dict]:
    """Stretches >= 10 min above the own usual range with no walking during or in the 30 min before. By day the watch measures
    about one minute in ten, so unmeasured gaps of up to `bridge` minutes between two raised readings are joined.
    One minute in ten lies above a 90th percentile by definition, so the mean must exceed it by `min_above` bpm: without that,
    an ordinary simulated day gave two to three alarms. The app asks what was going on; it does not call this stress."""
    recent = np.convolve(steps >= 60, np.ones(cooldown + 1), "full")[: len(steps)] > 0
    hi = band[minute // 60, 1]
    smooth = np.array([np.nanmean(hr[max(0, i - 2): i + 3]) if np.isfinite(hr[max(0, i - 2): i + 3]).any() else np.nan for i in range(len(hr))])
    m = (smooth > hi) & ~recent & ~asleep & np.isfinite(hr)
    free = ~np.isfinite(hr) & ~recent & ~asleep
    for a, b in _runs(~m):
        if 0 < a and b < len(m) and b - a <= bridge and free[a:b].all():
            m[a:b] = True
    out = [dict(start=int(minute[a]), minutes=int(b - a), above_bpm=float(np.nanmean(hr[a:b] - hi[a:b]))) for a, b in _runs(m) if b - a >= min_len]
    return [dict(r, above_bpm=round(r["above_bpm"], 1)) for r in out if r["above_bpm"] >= min_above]


# ------------------------------------------------------------------------------------------------ activity

def active_minutes(steps: np.ndarray) -> dict:
    """Cadence thresholds for adults: >= 100 steps/min moderate, >= 130 vigorous (Tudor-Locke et al.). Vigorous
    minutes count double towards the WHO 150 min/week."""
    mod, vig = int(((steps >= 100) & (steps < 130)).sum()), int((steps >= 130).sum())
    return dict(moderate=mod, vigorous=vig, who_equivalent=mod + 2 * vig)


def bouts(steps: np.ndarray, min_len: int = 10) -> list[tuple[int, int, str]]:
    """Walks and runs: cadence >= 60 for >= 10 min, pauses up to 2 min bridged."""
    m = steps >= 60
    for a, b in _runs(~m):
        if 0 < a and b < len(m) and b - a <= 2:
            m = m.copy(); m[a:b] = True
    return [(int(a), int(b), "run" if np.median(steps[a:b]) >= 140 else "walk") for a, b in _runs(m) if b - a >= min_len]


def hr_zones(hr: np.ndarray, rest: float, hr_max: float) -> list[int]:
    """Minutes in five zones of heart-rate reserve (Karvonen): 50/60/70/80/90 %."""
    r = (hr[np.isfinite(hr)] - rest) / (hr_max - rest)
    return [int(((r >= lo) & (r < hi)).sum()) for lo, hi in ((.5, .6), (.6, .7), (.7, .8), (.8, .9), (.9, 9))]


def trimp(hr: np.ndarray, rest: float, hr_max: float) -> float:
    """Banister training impulse per minute. The sex-specific exponent is not used (1.8 = midpoint), so compare it with your own values only."""
    r = np.clip((hr[np.isfinite(hr)] - rest) / (hr_max - rest), 0, 1)
    return float(np.sum(r * 0.75 * np.exp(1.8 * r)))


# ------------------------------------------------------------------------------------------------ rhythm

def rest_activity_rhythm(x: np.ndarray, valid: np.ndarray) -> dict | None:
    """Nonparametric rhythm of hourly means over whole days: interdaily stability (0-1), intradaily variability, relative amplitude."""
    d = len(x) // DAY
    v = np.where(valid, x, np.nan)[: d * DAY].reshape(d * 24, 60)
    cnt = np.isfinite(v).sum(axis=1)
    h = np.where(cnt >= 30, np.nansum(v, axis=1) / np.maximum(cnt, 1), np.nan)
    if d < 7 or np.isfinite(h).mean() < 0.7:
        return None
    ok = np.isfinite(h); mu = h[ok].mean(); var = ((h[ok] - mu) ** 2).mean()
    prof = np.nanmean(h.reshape(d, 24), axis=0)
    dh = np.diff(h); dh = dh[np.isfinite(dh)]
    c = np.concatenate([prof, prof])
    m10 = max(c[i:i + 10].mean() for i in range(24)); l5 = min(c[i:i + 5].mean() for i in range(24))
    return dict(is_=float(((prof - mu) ** 2).mean() / var), iv=float((dh ** 2).mean() / var), ra=float((m10 - l5) / (m10 + l5)))


# ------------------------------------------------------------------------------------------------ own range

def own_range(history: list[float | None]) -> dict:
    """Usual range = median +- 1.28 robust SD (about 80 % of ordinary days) of the last 28 days before the day judged."""
    x = np.array([v for v in history[-RANGE_DAYS:] if v is not None], float)
    if len(x) < MIN_NIGHTS_RANGE:
        return dict(state="learning", n=len(x), need=MIN_NIGHTS_RANGE)
    med = float(np.median(x)); sd = 1.4826 * float(np.median(np.abs(x - med)))
    return dict(state="ready", n=len(x), median=med, lo=med - 1.28 * sd, hi=med + 1.28 * sd)


def compare(value: float | None, r: dict) -> str:
    if value is None:
        return "missing"
    if r["state"] != "ready":
        return "learning"
    return "above" if value > r["hi"] else "below" if value < r["lo"] else "usual"


def hrv_trend(rmssd: list[float | None]) -> dict:
    """7-day mean of ln RMSSD against the preceding 28 days +- 0.5 SD (smallest worthwhile change)."""
    ln = np.array([np.nan if v is None else math.log(v) for v in rmssd])
    wk, ref = ln[-7:], ln[-35:-7]
    if np.isfinite(wk).sum() < 5 or np.isfinite(ref).sum() < MIN_NIGHTS_RANGE:
        return dict(state="learning")
    m, mu, sd = np.nanmean(wk), np.nanmean(ref), np.nanstd(ref, ddof=1)
    s = "above" if m > mu + .5 * sd else "below" if m < mu - .5 * sd else "usual"
    return dict(state=s, week_ms=float(math.exp(m)), lo=float(math.exp(mu - .5 * sd)), hi=float(math.exp(mu + .5 * sd)))


def several_signs(night_hr: list, rmssd: list, skin: list) -> dict | None:
    """Two consecutive nights on which at least two of three night signals leave the own range in the direction seen when the
    body is under load (heart rate up, HRV down, skin temperature up). A prompt to take note, not a diagnosis."""
    days = []
    for k in (2, 1):
        cut = len(night_hr) - k
        c = [compare(night_hr[cut], own_range(night_hr[:cut])) == "above", compare(rmssd[cut], own_range(rmssd[:cut])) == "below",
             compare(skin[cut], own_range(skin[:cut])) == "above"]
        days.append(c)
    if all(sum(c) >= 2 for c in days):
        return dict(signals=[n for n, x in zip(("night_hr", "hrv", "skin_temp"), days[-1]) if x])
    return None


# ------------------------------------------------------------------------------------------------ associations

def _autocorr(r: np.ndarray, lags: int) -> np.ndarray:
    z = r - r.mean()
    return np.array([np.dot(z[:-k], z[k:]) for k in range(1, lags + 1)]) / np.dot(z, z)


def associations(x: dict[str, list], y: dict[str, list], min_n: int = 21, q: float = 0.10) -> list[dict]:
    """Which daily measures go together with how the wearer felt.

    Spearman rho between day-to-day deviations (each series minus its 7-day running median, so a shared slow drift does
    not count). Significance uses the effective sample size for autocorrelated series (Bartlett), never above n, then
    Benjamini-Hochberg over every pair tested. |rho| < 0.3 is not reported. (A first version used circular shifts; with ~50 days
    there are only ~50 distinct shifts and it reported something in 40 % of pure-noise data sets - see the test.)"""
    f = lambda s: np.array([np.nan if v is None else v for v in s], float)

    def detrend(a):
        w = np.lib.stride_tricks.sliding_window_view(np.pad(a, 3, constant_values=np.nan), 7)
        with warnings.catch_warnings():
            warnings.simplefilter("ignore", RuntimeWarning)  # a week without any value stays NaN
            return a - np.nanmedian(w, axis=1)
    dx, dy = ({k: detrend(f(v)) for k, v in z.items()} for z in (x, y))
    res = []
    for kx, a in dx.items():
        for ky, b in dy.items():
            ok = np.isfinite(a) & np.isfinite(b)
            n = int(ok.sum())
            if n < min_n or np.ptp(a[ok]) == 0 or np.ptp(b[ok]) == 0:
                continue
            ra, rb = stats.rankdata(a[ok]), stats.rankdata(b[ok])
            rho = float(np.corrcoef(ra, rb)[0, 1])
            n_eff = float(np.clip(n / max(1.0, 1 + 2 * np.sum(_autocorr(ra, 7) * _autocorr(rb, 7))), 5, n))
            t = abs(rho) * math.sqrt((n_eff - 2) / max(1 - rho ** 2, 1e-9))
            half = n // 2  # must show up, same direction, in the earlier and in the later half of the days
            steady = all(np.sign(rho) * stats.spearmanr(a[ok][q_], b[ok][q_]).statistic >= 0.15 for q_ in (slice(0, half), slice(half, n)))
            res.append(dict(x=kx, y=ky, rho=round(rho, 2), n=n, steady=bool(steady), p=float(2 * stats.t.sf(t, n_eff - 2))))
    res.sort(key=lambda r: r["p"])
    keep, m = 0, len(res)
    for i, r in enumerate(res, 1):
        if r["p"] <= q * i / m:
            keep = i
    out: list[dict] = []
    for r in (r for r in res[:keep] if abs(r["rho"]) >= 0.3 and r.pop("steady")):
        # Drop what a stronger measure already explains (weekends: later to bed AND longer asleep -> less tired).
        known = [dx[o["x"]] for o in out if o["y"] == r["y"]]
        if known and abs(_partial_rho(dx[r["x"]], dy[r["y"]], known)) < 0.3:
            continue
        out.append(dict(r, tested=m))
    return out


def _partial_rho(a: np.ndarray, b: np.ndarray, given: list[np.ndarray]) -> float:
    """Spearman correlation of a and b after removing what `given` explains (ranks, least squares)."""
    ok = np.isfinite(a) & np.isfinite(b) & np.all([np.isfinite(g) for g in given], axis=0)
    X = np.column_stack([np.ones(ok.sum())] + [stats.rankdata(g[ok]) for g in given])
    res = [y - X @ np.linalg.lstsq(X, y, rcond=None)[0] for y in (stats.rankdata(a[ok]), stats.rankdata(b[ok]))]
    return float(np.corrcoef(*res)[0, 1])
