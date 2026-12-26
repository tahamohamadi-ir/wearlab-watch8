package com.wearlab.watch.phone

import java.io.File
import java.util.Locale

/** Tables for statistics software: one row per day or per minute, empty = not measured. */
object Export {
    private fun n(v: Double?, d: Int) = if (v == null || v.isNaN()) "" else String.format(Locale.US, "%.${d}f", v)
    private fun clock(m: Int) = Math.floorMod(m, 1440).let { String.format(Locale.US, "%02d:%02d", it / 60, it % 60) }

    /** Names of medication and the text of notes are left out on purpose. */
    fun days(d: Data): String = buildString {
        val r = d.r; val moods = listOf("focus", "stress", "mood", "fatigue")
        append("date,worn_share,sleep_start,sleep_end,asleep_min,night_hr_bpm,resting_hr_bpm,night_hrv_rmssd_ms,night_skin_temp_c,steps,moderate_min,vigorous_min,training_load,${moods.joinToString(",")}\n")
        for (i in 0 until d.n) { val s = r.sleep[i]
            append(listOf(String.format(Locale.US, "%tF", d.dayStart[i]), n(r.wornShare[i], 3), s?.let { clock(it.start) } ?: "", s?.let { clock(it.end) } ?: "", s?.asleepMin?.toString() ?: "", n(r.nightHr[i], 1), n(r.restHr[i], 1), n(r.hrv[i], 1), n(r.skin[i], 2),
                n(r.steps[i], 0), if (r.steps[i] == null) "" else r.active[i].moderate.toString(), if (r.steps[i] == null) "" else r.active[i].vigorous.toString(), n(r.load[i], 1)).plus(moods.map { n(d.mood[it]?.get(i), 2) }).joinToString(",")).append('\n') }
    }

    fun minutes(r: Records, out: Appendable) {
        out.append("utc_ms,local_time,worn,hr_bpm,hr_samples,steps,steps_estimated,arm_angle_deg,max_move_deg,eda_us,eda_samples,skin_temp_c,watch_battery\n")
        for (m in r.minutes(Long.MIN_VALUE, Long.MAX_VALUE)) out.append(String.format(Locale.US, "%d,%2\$tF %2\$tR,%d", m.min * 60_000, m.min * 60_000, if (m.worn) 1 else 0).let { it }).append(",${n(m.hr, 1)},${m.hrN},${m.steps},${if (m.stepsEst) 1 else 0},${n(m.angle, 1)},${n(m.move, 1)},${n(m.eda, 3)},${m.edaN},${n(m.skin, 2)},${if (m.battery < 0) "" else m.battery}\n")
    }

    /** Written beside the target first, so a full disk never leaves half a table under the chosen name. */
    fun save(f: File, write: (Appendable) -> Unit) {
        val t = File(f.path + ".part"); try { t.bufferedWriter().use(write); java.nio.file.Files.move(t.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING) } finally { t.delete() }
    }
}
