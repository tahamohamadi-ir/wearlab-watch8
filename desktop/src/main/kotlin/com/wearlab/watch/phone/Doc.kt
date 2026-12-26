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
