package com.wearlab.watch.phone

import com.wearlab.common.daily.*
import java.io.File

/**
 * Segments -> database. The segments stay on disk as the source; the database can be rebuilt from them. Each segment is imported in
 * one transaction together with its name, so a crash in the middle or a repeated delivery changes nothing.
 */
class Importer(private val db: Db) {
    private val dao = db.dao()

    fun import(name: String, seg: Segment, nowMs: Long = System.currentTimeMillis()): Boolean = db.runInTransaction<Boolean> {
        if (dao.hasSegment(name) > 0) return@runInTransaction false
        for (chunk in seg.minutes.groupBy { it.min }.map { (_, v) -> v.reduce(MinuteRow::merge) }.chunked(500)) {
            val old = dao.minutesAt(chunk.map { it.min }).associateBy { it.min }
            dao.putMinutes(chunk.map { r -> MinuteE.of(old[r.min]?.row()?.merge(r) ?: r) })
        }
        if (seg.beats.isNotEmpty()) {
            dao.putBeats(seg.beats.map { BeatsE(it.start, it.ibi.joinToString(" ")) })
            val buckets = seg.beats.flatMap { b -> val end = b.start + b.ibi.sum(); (b.start / BUCKET..end / BUCKET) }.toSortedSet()
            dao.putHrv5(buckets.mapNotNull { b -> Daily.rmssd(beatsIn(b))?.let { Hrv5E(b, it) } })
        }
        dao.putEvents(seg.events.map { EventE(it.utcMs, it.type, it.json) })
        dao.putTotals(seg.totals.map { TotalE(it.date, it.key, it.value) })
        dao.putSegment(SegmentE(name, nowMs, seg.minutes.size, seg.badLines))
        true
    }

    fun import(dir: String, f: File) = import("$dir/${f.name}", f.bufferedReader().useLines { DailyFormat.parse(it) })

    /** Runs cut at the 5-minute borders; a run may have started up to 4 minutes earlier. */
    private fun beatsIn(b: Long): List<IntArray> = dao.beats(b * BUCKET - 240_000, (b + 1) * BUCKET).mapNotNull { r ->
        var t = r.start
        r.ibi.split(' ').map { it.toInt() }.filter { x -> val ok = t / BUCKET == b; t += x; ok }.toIntArray().takeIf { it.isNotEmpty() }
    }

    /** Everything on disk that is not in the database yet (after an update, a restore, or a crash during import). */
    fun importAll(root: File): Int = root.listFiles { f -> f.isDirectory && f.name.startsWith(DailyFormat.PREFIX) }.orEmpty().sortedBy { it.name }
        .sumOf { d -> d.listFiles { f -> f.name.startsWith("seg_") && f.name.endsWith(".csv") }.orEmpty().sortedBy { it.name }.count { f -> runCatching { import(d.name, f) }.getOrDefault(false) } }

    companion object { const val BUCKET = 300_000L }
}
