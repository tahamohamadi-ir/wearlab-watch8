package com.wearlab.watch.phone

import com.wearlab.common.daily.Daily
import com.wearlab.common.daily.DailyFormat
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.Properties
import java.util.SimpleTimeZone
import java.util.TimeZone

/** What is open. [records] is null for the sample. [hidden] = days older than the longest span shown. */
class Doc(val data: Data, val name: String, val records: Records?, val folder: File?, val hidden: Int = 0)

class NoData : IOException("no everyday data")

/** Opens backups and folders. Reads only: nothing is written next to them and decrypted data never reach the disk. */
object Open {
    const val MAX_DAYS = 370
    private val pc = TimeZone.getDefault()

    fun sample(hrMax: Int, now: Long = System.currentTimeMillis()): Doc { TimeZone.setDefault(pc); return Doc(Model.demo(Open::class.java.getResourceAsStream("/demo.wlz")!!, hrMax, now, true), "", null, null) }

    fun file(f: File, pw: CharArray, hrMax: Int, now: Long = System.currentTimeMillis()): Doc {
        val r = Records(); f.inputStream().use { Backup.read(it, pw) { n, b -> add(r, n, String(b, Charsets.UTF_8).lineSequence()) } }
        return doc(r, f.name, null, hrMax, now)
    }

    /** The folder itself, or one inside it (tools/m0.sh keeps the files one or two levels down), that holds the everyday data. */
    fun root(dir: File): File? = dir.walkTopDown().maxDepth(4).filter { it.isDirectory && it.name.startsWith(DailyFormat.PREFIX) }.firstOrNull()?.parentFile

    fun folder(dir: File, hrMax: Int, now: Long = System.currentTimeMillis()): Doc {
        val root = root(dir) ?: throw NoData(); val r = Records()
        for (d in root.listFiles { f -> f.isDirectory && f.name.startsWith(DailyFormat.PREFIX) }.orEmpty().sortedBy { it.name })
            for (s in d.listFiles { f -> f.name.startsWith("seg_") && f.name.endsWith(".csv") }.orEmpty().sortedBy { it.name }) s.bufferedReader().useLines { add(r, "${d.name}/${s.name}", it) }
        return doc(r, dir.name, root, hrMax, now)
    }

    private fun add(r: Records, name: String, l: Sequence<String>) { runCatching { DailyFormat.parse(l) }.onSuccess { r.add(name, it) }.onFailure { r.unreadable++ } }

    /** Again with another highest heart rate; nothing is read anew. */
    fun again(d: Doc, hrMax: Int, now: Long = System.currentTimeMillis()): Doc = if (d.records == null) sample(hrMax, now) else doc(d.records, d.name, d.folder, hrMax, now)

    private fun doc(r: Records, name: String, folder: File?, hrMax: Int, now: Long): Doc {
        val end = (r.lastMinute ?: throw NoData()) * 60_000; val first = r.firstMinute()!! * 60_000
        // Days are cut where the wearer was. The PC's own zone is kept when it agrees, because it also knows summer time.
        val z = r.tzOffsetMin?.takeIf { it * 60_000 != pc.getOffset(end) }?.let { SimpleTimeZone(it * 60_000, "wearer") } ?: pc
        TimeZone.setDefault(z)
        val past = Model.dayStarts(now, 1)[0] > end; val to = if (past) end else maxOf(now, end + 60_000)
        val span = Model.dayStarts(to, MAX_DAYS + 1000).count { it > first }.coerceIn(1, MAX_DAYS + 1000)
        return Doc(Model.load(r, to, hrMax, minOf(span, MAX_DAYS), past, true), name, r, folder, maxOf(0, span - MAX_DAYS))
    }
}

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

/** Language, colours, highest heart rate and the path opened last. No data and no password. */
class Prefs(private val f: File) {
    private val p = Properties().apply { runCatching { f.inputStream().use { load(it) } } }
    fun settings() = Settings(p.getProperty("lang", "auto"), p.getProperty("theme", "auto"), hrMax = p.getProperty("hrMax", "0").toIntOrNull() ?: 0)
    val last get() = p.getProperty("last")?.let(::File)?.takeIf { it.exists() }
    fun save(s: Settings) = put("lang" to s.lang, "theme" to s.theme, "hrMax" to "${s.hrMax}")
    fun opened(x: File) = put("last" to x.path)
    private fun put(vararg v: Pair<String, String>) { v.forEach { p.setProperty(it.first, it.second) }; runCatching { f.absoluteFile.parentFile.mkdirs(); f.outputStream().use { p.store(it, "WearLab") } } }
    companion object { fun default() = Prefs(File(System.getenv("APPDATA") ?: System.getProperty("user.home"), "WearLab/settings.properties")) }
}
