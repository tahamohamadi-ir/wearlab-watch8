# First everyday hour on the Watch8 (2026-12-26, v0.9.0)

About one hour of all-day monitoring, one wearer. Aggregate observations only; the data itself is not published.

- **Works:** a segment every ten minutes, heart rate, skin conductance and arm movement per minute; the watch then sent by itself and
  the phone confirmed all 8 files by SHA-256.
- **Health Services repeats itself.** The same heart rate batch (equal minutes, means and counts) arrived two or three times, some of
  it after its minutes had been written. Means were right, counts were not. Fixed in 0.9.1: a reading is recognised by its time since
  boot. Segments written by 0.9.0 keep the doubled counts; do not use `hr_n` from them as a coverage measure.
- **Steps: open.** Both our counter and Health Services report 0 and the sensor sent no event after monitoring started. Either the
  wearer sat, or something is wrong; only a counted walk decides.
- **Skin temperature:** empty by design, it is measured at night only.
- **Battery: open.** 79 % to 71 % in the first hour, with Wi-Fi debugging, an installation and set-up going on, so not a measurement of
  everyday use. The system's own estimate since the last charge gave WearLab about 6 % of the energy used and the ambient display
  about a third. It is an estimate and may not assign the optical sensor's energy to the app.
