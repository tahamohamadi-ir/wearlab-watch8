# First everyday hour on the Watch8 (2026-12-26, v0.9.0)

About one hour of all-day monitoring, one wearer. Aggregate observations only; the data itself is not published.

- **Works:** a segment every ten minutes, heart rate, skin conductance and arm movement per minute; the watch then sent by itself and
  the phone confirmed all 8 files by SHA-256.
- **Two sources, one reading.** The Samsung tracker hands over minutes of older readings when a window starts, and Health Services
  delivers the same ones again (equal minutes, means and counts). Means were right, counts were not. The first explanation, "Health
  Services repeats itself", was wrong and its fix in 0.9.1 did not help. 0.9.2 accepts one reading per half second whatever the source;
  checked on the watch over two rounds: 13 minutes, each written once.
  Do not use `hr_n` from segments of 0.9.0 and 0.9.1 as a coverage measure.
- **Steps.** The counter reports only when it changes, and the first report after a start served as the baseline, so those steps were
  lost at every restart. Fixed in 0.9.2 by keeping the last total. Accuracy is still open until a counted walk.
- **Beat intervals: open.** In four daytime windows 72 to 82 heart readings were usable but no beat interval was.
  The display-off test has to show whether they are missing or only late. Most other readings had status -10 (arm moving).
- **Skin temperature:** empty by design, it is measured at night only.
- **Battery: open.** 79 % to 71 % in the first hour, with Wi-Fi debugging, an installation and set-up going on, so not a measurement of
  everyday use. The system's own estimate since the last charge gave WearLab about 6 % of the energy used and the ambient display
  about a third. It is an estimate and may not assign the optical sensor's energy to the app.
