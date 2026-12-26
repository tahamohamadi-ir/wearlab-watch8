# WearLab-Watch8

**An open, validation-first research instrument for multimodal wearable sensing on the Samsung Galaxy Watch8.**

WearLab turns a consumer smartwatch into a data-acquisition platform that a researcher can defend: every sample is timestamped on two clocks, every stream is checksummed, every dropout is counted, and every dataset ships with an automatic synchronization/quality report. It records raw or low-level PPG, per-beat IBI, EDA, skin temperature, motion, barometer, light, GPS and device context on the watch itself, with configurable duty-cycled capture windows.

> Status: **the recording layer (v0.4) is validated on hardware** (Galaxy Watch8 44 mm, SM-L330). The everyday apps for watch and phone (v0.10) had their first hours on real devices on 2026-12-26 (Watch8 and a Galaxy Note10+, Android 12): monitoring, automatic sending and the checksum confirmation work; steps, a night, battery life and the display-off test are still open. The Windows app runs, so far with simulated data. Modelling, personalization and on-device inference are planned, not done. Nothing here is a medical device or makes clinical claims.

## Why this exists

Studies of attention, stress and mood with wearables (ADHD-related restlessness, anxiety/arousal, depression phenotyping) mostly rely on vendor-computed metrics (heart rate, "stress score", sleep stage). Those numbers are opaque, change between firmware versions and cannot be audited. The raw-signal route is open on the Watch8 through the Samsung Health Sensor SDK, but turning it into *trustworthy* data is its own problem: callbacks are batched, clocks differ between sensors, CPUs suspend with the screen off, and status flags are easy to discard.

The guiding principle, taken from the project's architecture document:

> **Measurement validity -> signal quality -> dataset quality -> model quality.** No modelling before the instrument is proven.

## Goals

1. A reproducible Wear OS logger: raw/low-level multimodal streams, session-based, crash-safe, versioned.
2. Quantified measurement validity: observed rate, jitter, gaps, clock drift and missingness reported per stream, per session, automatically.
3. A personal, longitudinal, quality-controlled multimodal dataset (physiology + motion + context + EMA/task labels).
4. A controlled attention/cognitive-workload study (Stroop/CPT) with synchronized task events.
5. Personal-baseline and personalized models, multimodal ablations, then on-watch inference and adaptive sensing.

## Research questions (planned; the instrument is the prerequisite)

- **RQ1** Does multimodal physiology + motion carry more information about attention/workload than HR/HRV alone?
- **RQ2** How much information does EDA add independently of PPG?
- **RQ3** How well do wrist-motion signatures relate to restlessness and task performance?
- **RQ4** Does a personal baseline improve feature stability?
- **RQ5** How much does a few minutes of personal calibration improve prediction?
- **RQ6** Can adaptive duty-cycling cut battery cost without a serious loss of information? *(the capture-window scheduler below is the substrate for this)*

## What is novel (and what is not)

Smartwatch sensing, EMA and HRV features are well-trodden. The contribution of this repository is the *engineering of trust* around a new sensor combination, to the best of my knowledge not available as an open, audited pipeline for the Watch8 generation:

| Contribution | Evidence in this repo |
|---|---|
| **Raw Watch8 multimodal logger incl. EDA, per-beat IBI and Samsung status codes under one clock model** (UTC + monotonic + session offset on every row) | `watch-app/`, CSV schema below |
| **Validation-first acquisition**: an automatic synchronization report (`analysis/preprocessing/sync_validation.py`) caught two *silent* data-loss modes that a normal logger would have shipped as clean data - a default 64-slot callback buffer dropping PPG bursts (203 sequence breaks in a 5-min session) and CPU suspend with the screen off costing ~15 % of ACC/GYRO samples. Both are fixed and the before/after numbers are recorded. | `reports/`, `docs/sensor-notes/2026-10-09_first-hardware-run.md` |
| **Context that explains artefacts**: off-body detector, battery temperature/charging/thermal state and per-sample quality flags. In a real test they showed the watch was on its charger - explaining EDA status -5 / HR status -3 - instead of the data being silently treated as valid. | `SystemAdapter`, `OFFBODY` stream |
| **Duty-cycled capture windows with exact-alarm wake-up** (e.g. 60 s every 10 min), per-window completeness events and window-aware statistics - infrastructure for the adaptive-sensing question (RQ6). | `SessionManager`, `events.jsonl` |
| **A documented self-correction**: a plausible but wrong conclusion ("physiology needs the display on") was overturned by re-reading the same recordings; the cause was this app's own watchdog. | `docs/sensor-notes/` |
| **Dataset self-description**: manifest with SHA-256 per stream, chip/vendor/max-rate per sensor, app/firmware/Health Platform versions, full schedule. | `manifest.json`, `metadata.json` |

Not claimed: new algorithms, validated stress/attention detection, or medical accuracy. Those are the later phases.

## Sensors (18, all discovered at runtime - never hard-coded)

| Group | Streams | Source |
|---|---|---|
| Motion | accelerometer, gyroscope (up to 100 Hz), orientation (rotation vector), magnetometer | Android `SensorManager` |
| Environment / context | barometer, ambient light, **off-body**, step counter, battery/thermal/charging telemetry, **GPS** (opt-in, own file) | `SensorManager`, `LocationManager` |
| Physiology | PPG green/IR/red (25 Hz), HR + **one row per heartbeat (IBI)**, EDA (1 Hz), skin temperature (continuous 1/min and spot ~1/5 s) | Samsung Health Sensor SDK |
| Manual spot measurements | ECG (500 Hz), SpO2, multi-frequency BIA | Samsung Health Sensor SDK |

## Measured on hardware (Watch8, seated, 5 min)

| Stream | Observed / nominal rate | Gaps | Sequence breaks |
|---|---|---|---|
| ACC, GYRO | 49.95 / 50 Hz, dt jitter sd ~0.8 ms | 0 | 0 |
| PPG | 24.98 / 25 Hz | 0 | 0 |
| HR+IBI | 1.0 / 1 Hz | 0 | 0 |
| ECG (on-demand) | 500 Hz, lead-off flag valid | - | - |

**Correction (v0.6).** Earlier versions of this README claimed that the Samsung HR/EDA/PPG trackers stop when the display is off. The recordings do not support that: session 006 ran with the display off 87 % of the time without a single gap. The heavy loss in sessions 007-008 appeared only after I added a watchdog that restarted a tracker after 10-15 s of silence. The likely mechanism is that the SDK delivers in batches while the display is off, and each restart discarded the waiting batch. v0.6 asks for pending data with `flush()`, restarts only after 10 minutes, and requests the background sensor permission. A controlled display-off test of this fix is **pending**; see `docs/sensor-notes/`.

Clock health over a session: UTC-minus-monotonic range ~1 ms, drift ~1 ms/h (30 sync points / 5 min). Periodic mode (3 x 30 s windows, 2 min apart): every window started within 58-151 ms of schedule with zero gaps. Full tables: [`reports/`](reports/).

## Architecture

```mermaid
flowchart LR
  S[Sensors] --> A[Adapters: one interface per sensor] --> B[Unbounded buffer] --> W[Batch writer]
  W --> R[(Raw CSV per stream, append-only, SHA-256)]
  SM[Session manager + schedule] --> A
  SM --> E[events.jsonl: windows, clock sync, markers]
  R --> V[sync_validation.py] --> Q[Quality report]
  R -.planned.-> G[Bronze / Silver / Gold] -.-> M[Features -> baseline -> models -> on-watch inference]
```

**Transfer (Phase 4).** The watch offers a session (`OFFER`: file names, sizes, SHA-256); the phone asks only for files it lacks or that do not match (`WANT`), receives them over the Wearable Data Layer (gzip on the wire, ~5x faster over Bluetooth), recomputes every SHA-256 from the received bytes and only then replies `ACK`. The watch never deletes anything and marks a session `ACKNOWLEDGED` only after that ACK. `analysis/preprocessing/verify_transfer.py` repeats the check on the PC against the watch's own manifest. A mixed-version test showed a rejected (non-gzip) stream is refused instead of stored.

Principles (ADRs in [`docs/decisions/`](docs/decisions/)): raw data is immutable; UTC is canonical wall-clock and monotonic orders samples; capability-first (availability is read from the device); status flags are stored, never dropped.

## Repository layout

```
watch-app/        Wear OS app (Kotlin, Compose for Wear OS); packages: sensor/ session/ storage/ acquisition/ transfer/ ui/
desktop/          Windows app (Compose Desktop): reads phone backups, read only
shared/           Screens, charts, model and backup format, compiled into both the phone and the Windows app
phone-gateway/    Android phone app: everyday health app; receives and verifies sessions (same applicationId as the watch app, as the Data Layer requires)
common/           Shared by both apps: transfer protocol, everyday data format and analysis, words and dates
analysis/         Python: wearlab/ (pipeline, everyday analysis, viewer; needs requirements.txt), preprocessing/ (stdlib only)
reports/          Real synchronization reports from the test sessions
schemas/          JSON schema of the device capability report
docs/             architecture (Persian master document), ADRs, sensor notes
```

## Build and run

Requirements: JDK 17+, Android SDK 35, a Galaxy Watch8 with Developer options and Wi-Fi debugging.

1. **Samsung Health Sensor SDK (not redistributed - see its license).** Download v1.4.1 from <https://developer.samsung.com/health/sensor> and place `samsung-health-sensor-api-1.4.1.aar` in `watch-app/libs/`.
2. On the watch enable **Developer mode inside the *Health Platform* app** (tap its title ~10 times, then Developer mode -> On). Without it every Samsung tracker returns `SDK_POLICY_ERROR`.
3. Windows note: if the project path contains non-ASCII characters, build through an ASCII junction (the Android test JVM cannot resolve them).
4. `gradlew testDebugUnitTest assembleDebug`, then `adb install -r watch-app/build/outputs/apk/debug/watch-app-debug.apk`.
5. Record a session on the watch (Record -> START, or set a schedule). Install `phone-gateway` on the paired phone (`adb install phone-gateway/build/outputs/apk/debug/phone-gateway-debug.apk`), then on the watch: Sessions -> Send to phone. Pull on the PC: `adb pull /sdcard/Android/data/com.wearlab.watch/files/received` and run `python analysis/preprocessing/verify_transfer.py received`. (Direct alternative: `adb exec-out run-as com.wearlab.watch tar c files/sessions > sessions.tar`.)
6. Validate: `python analysis/preprocessing/sync_validation.py <session_dir> reports`

Per session: `manifest.json` (status, per-stream counts/checksums/gaps), `metadata.json` (device, firmware, schedule, sensor hardware), `events.jsonl` (window start/stop, clock sync, markers, errors) and one CSV per stream with columns `window, sequence, source_ts_ns, monotonic_ns, utc_ns, session_offset_ns, quality, <channels>`.

On-change sensors (off-body, steps): the first row of each window is the *current state*, timestamped when that state began (possibly before the window) - forward-fill it.

## WearLab Viewer (local dashboard)

```
cd analysis
.\viewer.ps1 <folder of sessions> -Tz 3.5        # runs the pipeline, opens http://127.0.0.1:8765
# or: python -m wearlab.pipeline <sessions> --out data ; python -m wearlab.dashboard data --open
```

Read-only, no dependencies, bound to loopback only (the data are health and location recordings; nothing leaves the PC).

- **Overview:** every session with status, quality (errors / warnings / clean), usable-window bars per modality (motion, PPG, HRV, EDA), battery and the single most important finding.
- **Session:** automatic **Findings** (what is wrong, the numbers, and what to do - e.g. trackers restarted by the app and the data that cost, charger, off-wrist, gaps, low valid-status share, motion, battery, clock jumps, dropped samples, integrity), a per-stream health table (observed vs nominal rate, missing %, longest gap, device status codes), and synchronized zoom/pan charts (acceleration, HR, IBI, EDA, PPG, skin temperature, battery) with study-phase bands, markers and a per-window usable strip. Lines are never drawn across missing data; peaks survive decimation; zoom re-reads the signal at full resolution.
- **Attention study:** Stroop / CPT / EMA summary tiles on the session page.
- Run on the 10 real sessions recorded so far it reproduces every problem found by hand during development: the dropped PPG bursts (001), the CPU-suspend ACC loss (002), tracker restarts (007, 008), a session on the charger (005).

## Everyday app (in progress)

The next step turns the logger into an app for daily use. Design: `docs/design/prototype.html` (eight phone screens, six watch faces, Persian and English; simulated data analysed by the code below; rebuild with `python docs/design/build.py`). Analysis: `analysis/wearlab/daily.py`, described in [`docs/daily-analysis.md`](docs/daily-analysis.md). 

![Today, an earlier day and Trends on the phone, drawn from simulated data](docs/design/phone.png)

**v0.9 (first run on watch and phone on 2026-12-26; not yet proven over a day and a night):**

- *Watch:* all-day monitoring (steps and arm movement in hardware batches, heart rate/IBI continuously at night and one minute in ten by day, skin conductance, skin temperature, Health Services totals), restart after reboot, automatic checksum-verified sending, a glance with the day around the bezel, mood check, one question when heart rate rises without activity, last night, tile, complication. The research tools are under Menu > Research.
- *Phone:* Today, Heart, Sleep, Activity, Mind, Trends, Research, Settings; Persian (RTL, Solar Hijri dates) and English; light and dark; password-encrypted backup and restore; sample data to look around. No account, no internet permission.
- *New in 0.8:* earlier days (arrows, swipe, or from Trends), each judged only with what was known then; medication, coffee and notes in one tap on watch or phone, shown on the day ribbon; every entry can be corrected or deleted; when the watch last sent, and Get now.
- *0.8.1, after a full review:* the backup script now includes everyday data and the phone and compares every checksum; opening the app during a recording no longer marks it interrupted; Health Services takes over when the Samsung sensor service does not answer; steps of an unfinished day are not called below usual; what was not measured is not called usual; the watch no longer marks rises in hours usually slept through.
- *0.9, Windows app:* opens the encrypted backup of the phone (in memory only) or a copied folder, read only; one day in three columns, six weeks, two days side by side, data quality, CSV tables for statistics software. See [docs/desktop.md](docs/desktop.md).
- *0.9.2, from the first hours on the watch:* the Samsung tracker and Health Services deliver the same heart rate readings, so they were counted twice (0.9.1 looked for the cause in the wrong place); each reading now counts once. The first steps after a restart of the app or watch are no longer lost. Every segment says how many heart readings were usable and why the others were not.
- *0.10, battery:* three measuring modes (every 30, 10 or 5 minutes by day; nights are always measured alike so they stay comparable), chosen on watch or phone, the later choice counts. If the measured drain would not leave 10% at the end of the night, the day is measured less. The CPU wakes less often off the wrist, and sending waits longer below 30%. A page on both devices shows the level, the pace and an estimate from what was measured, not from a model. How much each mode saves has not been measured yet.
- *0.10, watch:* workouts (walk, run, cycling, strength, other) through Health Services, with GPS only for the outdoor ones and only while they run; saved every half minute, so a crash loses little. Focus time, two minutes of slow breathing, step goal, and a steps complication. A short start-pause-end run was checked on the Watch8; a real route outdoors has not been recorded yet.
- *0.10, phone:* route as a line without a map (nothing is loaded from the internet), distance, pace, heart rate zones; step goal; reminders for medication, mood checks and a short walk, all off at first and shown on the watch; table export (CSV) without names of medication or text of notes.
- *Not there yet:* sleep stages and SpO2 from Samsung Health, the read-only web view for iPhone. The sampling schedule is provisional until the battery test.

## Attention study (Phase 10 software)

`Home -> Attention study` runs, on the watch itself and inside a normal recording session: EMA (8 items, 0-10) -> 2 min rest -> **Stroop** (3 min) -> rest -> **CPT** (3 min) -> rest -> EMA. Running the tasks on the same device as the sensors means every stimulus, answer and phase boundary is stamped on the same monotonic clock - no cross-device synchronization error to estimate.

- Stroop: 50 % congruent / 50 % incongruent, answer = the **ink** colour on four fixed unlabeled colour buttons; seeded generator (the seed is in `events.jsonl`).
- CPT: letter stream, 250 ms on / 1250 ms SOA, ~15 % targets ('X'), never two targets in a row; hits, omissions, commissions, anticipatory (<100 ms) and d'.
- Output per session: `task_events.csv` (every trial/answer/RT, EMA values; listed with a SHA-256 in `manifest.json`) plus `phase_start/phase_stop/ema_start/ema_end` events. Stimulus onset is stamped at the first drawn frame (+- ~16 ms).
- Analysis: `wearlab/study.py` labels each window with its phase and adds Stroop (RT, accuracy, interference), CPT (RT mean/SD, omissions, commissions, d') and EMA pre/post/delta; no model is fitted on these labels.
- Verified on the Watch8 with scripted touch input: 0 negative RTs, scoring exact (always answering BLUE is correct on exactly the blue-ink trials), manifest/transfer include the task file. A software `ATTENTION_DEMO` (1 min) exists for smoke tests only - its data are not for analysis.

## Analysis pipeline (Bronze -> Silver -> Gold)

```
pip install -r analysis/requirements.txt
cd analysis
python -m wearlab.pipeline <session_dir> [<session_dir> ...] --out data --tz 3.5   # bronze + silver + gold
python -m wearlab.report data                                                       # data/report.html
python -m unittest discover -s tests                                                # 66 tests: synthetic signals with known answers, QC rules, dashboard API
```

| Layer | Content |
|---|---|
| Bronze | lossless parquet copy of every CSV + source checksums (`_bronze.json`) |
| Silver | every sample flagged valid/invalid by explicit rules (`validity.py`, never deleted); 30 s windows with coverage, validity ratios, context (on-body, charging) |
| Gold | `features_FS_V1.parquet`: HRV (SDNN, RMSSD, pNN50 with artefact rejection), PPG pulse rate + spectral SQI, EDA (SCL, slope, SCR count/amplitude), motion (SMA, jerk, dominant frequency, entropy, bursts, stillness), wrist tilt, skin temperature, barometer/light/steps; **separate usable flags per modality** (motion / PPG / HRV / EDA) and personal-baseline z-scores (robust median/MAD over quiet, on-wrist windows, only once >= 5 baseline windows exist) |

Honest status on the four recorded sessions (30 s windows): motion is usable in 100 % of windows; EDA in 0-100 % and HRV/PPG in 0-40 % depending on tracker restarts and wrist motion. A transfer-verified session recorded with the wrist still gives the best yield. Real-data checks that changed the code: the PPG **green** channel tracks the device heart rate (IR/red lock onto slow artefacts), and a 9 s EDA tonic window halves SCR amplitude (now ~21 s). All quality thresholds are provisional until calibrated against ECG; they are recorded in `gold/feature_manifest.json` together with the checksums of the source sessions.

## Roadmap

| Phase | Content | State |
|---|---|---|
| 0-1 | Device validation, sensor inspector | done |
| 2 | Research logger, manifest, crash recovery | done |
| 3 | Time and synchronization validation | done |
| 3b | Duty-cycled windows, GPS, 18 sensors | done (GPS needs an outdoor test) |
| 4 | Phone gateway: checksum-verified Watch -> phone -> PC transfer | **done** (6/6 sessions verified end to end) |
| 5-6 | Bronze/Silver/Gold pipeline, signal-quality scores | **done** (v0.1; thresholds provisional) |
| 7 | 7-day pilot | planned, on the everyday-monitoring engine |
| 8-9 | Feature set FS_V1, personal baseline | **done** (baseline fits once >= 5 quiet windows) |
| 10 | Attention study (Stroop/CPT, EMA) | **software done and hardware-tested**; real participant sessions next |
| 11-16 | Classical ML, multimodal ablation, personalization, TinyML, adaptive sensing | planned |

The full plan (modules, protocols, validation strategy, risk register) is in [`docs/architecture/`](docs/architecture/).

## Limitations and ethics

- Single device, single participant (pseudonymous ID `T001`) so far; no generalization is claimed.
- HR/IBI beat timestamps inside a one-second batch are estimated (the SDK gives one timestamp per batch).
- Magnetometer accuracy flags report uncalibrated; GPS needs a sky view and has not yet been tested outdoors.
- Raw physiological and location data from the author is **not** published here. If human participants are added: ethics approval, informed consent, retention and withdrawal policy come first.
- Not a medical device; no diagnosis.

## License

Code: MIT (see `LICENSE`). The Samsung Health Sensor SDK is subject to Samsung's own license and is not included.
