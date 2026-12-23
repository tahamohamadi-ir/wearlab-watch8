package com.wearlab.watch.daily

import android.content.Context
import android.os.Build
import com.wearlab.common.daily.*
import com.wearlab.watch.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * files/daily/daily_<yyyymmdd>/seg_<utc ms>.csv. One segment is open (.part) and appended to; closing it makes it immutable, and
 * only closed segments are sent. acked.txt lists the ones whose checksum the phone confirmed. Call from one thread.
 */
class DailyStore(context: Context, private val now: () -> Long = System::currentTimeMillis) {
    val root = File(context.filesDir, "daily").apply { mkdirs() }
    private var open: File? = null

    init { root.walkTopDown().filter { it.name.endsWith(".part") }.toList().forEach(::seal) } // left by a crash or reboot

    private fun seal(f: File) { if (f.length() < 200 && f.readLines().size < 2) f.delete() else f.renameTo(File(f.path.removeSuffix(".part"))) }

    fun append(text: String) {
        if (text.isEmpty()) return
        val f = open ?: run {
            val t = now(); val day = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(t))
            val dir = File(root, DailyFormat.PREFIX + day).apply { mkdirs() }
            File(dir, "seg_$t.csv.part").also { it.writeText(DailyFormat.header(Build.MODEL.replace(',', ' '), BuildConfig.VERSION_NAME, TimeZone.getDefault().getOffset(t) / 60_000)); open = it }
        }
        java.io.FileOutputStream(f, true).use { it.write(text.toByteArray()); it.fd.sync() }
    }

    fun closeSegment() { open?.let(::seal); open = null }

    fun acked(dir: File): Set<String> = File(dir, ACKED).takeIf { it.exists() }?.readLines()?.toSet() ?: emptySet()
    fun markAcked(dir: File, names: Collection<String>) { val old = acked(dir); File(dir, ACKED).appendText((names - old).joinToString("") { "$it\n" }) }
    fun days(): List<File> = root.listFiles { f -> f.isDirectory }.orEmpty().sortedBy { it.name }
    fun closed(dir: File): List<File> = dir.listFiles { f -> f.name.startsWith("seg_") && f.name.endsWith(".csv") }.orEmpty().sortedBy { it.name }
    fun pending(dir: File): List<File> = acked(dir).let { a -> closed(dir).filter { it.name !in a } }

    /** Frees space only for days older than [keepDays] of which the phone has confirmed every file. */
    fun prune(keepDays: Int = 7): Int {
        val limit = DailyFormat.PREFIX + SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(now() - keepDays * 86_400_000L))
        return days().count { d -> d.name < limit && pending(d).isEmpty() && d.listFiles().orEmpty().none { it.name.endsWith(".part") } && d.deleteRecursively() }
    }

    fun load(sinceUtcMs: Long): List<Segment> = days().takeLast(3).flatMap { d -> d.listFiles().orEmpty().filter { it.name.startsWith("seg_") && it.lastModified() >= sinceUtcMs } }
        .mapNotNull { f -> runCatching { f.bufferedReader().useLines { DailyFormat.parse(it) } }.getOrNull() }

    private companion object { const val ACKED = "acked.txt" }
}
