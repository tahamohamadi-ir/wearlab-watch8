# Everyday analysis (`analysis/wearlab/daily.py`)

No composite "readiness" or "stress" score. Each number is a published quantity or a comparison with the wearer's own past; missing data stays missing.

| Output | Method | Status |
|---|---|---|
| Sleep window | forearm z-angle change <= 5 deg for >= 5 min (van Hees 2015); blocks > 30 min, gaps < 60 min bridged, longest noon-noon (last steps of HDCZA, van Hees 2018), as in GGIR | recovers simulated nights within 20 min; **not yet checked on real nights** |
| Sleep regularity (SRI) | same state 24 h apart, 100 = identical days, 0 = random; needs 120 h of pairs | exact on constructed cases |
| Resting heart rate | lowest 30-min mean of still minutes | tested |
| Overnight HRV | median RMSSD of 5-min segments; 7-night mean of ln RMSSD vs previous 28 days +- 0.5 SD | tested; the threshold is a convention from training research |
| Own range | median +- 1.28 robust SD of the previous 28 days; "learning" below 14 days | tested |
| Unexplained rise | >= 10 min above the own hourly 90th percentile, by >= 5 bpm on average (without this, 2-3 chance alarms a day on simulated data; to be tuned on real days), no walking during or 30 min before; hours that are mostly slept through have no waking range and are skipped | the app asks what happened; it is not called stress |
| Steps against the own range | whole days only; while today is not over, fewer steps than usual is not called "below" (phone app) | tested |
| Active minutes, bouts | cadence >= 100 / >= 130 steps/min; vigorous counts double (WHO) | tested |
| Zones, load | heart-rate reserve; Banister TRIMP with a neutral exponent (own comparison only) | tested |
| Rhythm | interdaily stability, intradaily variability, relative amplitude | tested |
| Several signs together | two nights in a row with >= 2 of: heart rate up, HRV down, skin temperature up | a prompt to take note, not a diagnosis |
| What goes together | Spearman on day-to-day deviations, autocorrelation-adjusted n, Benjamini-Hochberg 10 %, same direction in both halves of the data, dropped if a stronger measure explains it | false alarms on pure noise < 16 % of data sets; a confounded bystander is removed in > 92 % |

About one reported association in ten may still be chance: in the prototype's simulated data, "overnight heart rate - mood" is exactly that, and the screen says so.

Status v0.7: ported to Kotlin (`common/.../daily`), 8 parity tests over the 57 simulated days. Not yet checked against real nights.

By day the watch measures heart rate about one minute in ten. Raised readings with at most 12 unmeasured minutes between them therefore count as one
stretch, and an hour appears in the six-week view from 3 measured minutes on.

## Looked at while designing

- [open-wearables](https://github.com/the-momentum/open-wearables) (MIT): one schema with the source stored next to every value, and a priority when sources overlap. Adopted as an idea. Its health scores are not in the open-source part.
- [Gadgetbridge](https://gadgetbridge.org/basics/features/activities/) (AGPL-3.0): breadth of charts, automatic workout detection. Ideas only, no code.
- [GGIR](https://wadpac.github.io/GGIR/articles/chapter8_SleepFundamentalsSibs.html) (Apache-2.0): sleep parameters used above, re-implemented.
- [fitdash](https://github.com/mayurrawte/fitdash) (GPL-3.0): works without the INTERNET permission. Adopted as a goal. No code used.
- ["Chasing Shadows"](https://arxiv.org/html/2603.22609v2) (six participants, exploratory): self-tracking by people with ADHD/autism carries interpretive and emotional load. Hence no streaks, no daily grade, blank days stay blank, one question at a time.
