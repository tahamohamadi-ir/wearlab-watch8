package com.wearlab.common.daily

import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * Turns sensor samples, which may arrive minutes late in batches and in any order between sensors, into minute rows and beat
 * runs. Everything is keyed by the sample's own time, never by its arrival. Not thread-safe: the owner serialises calls.
 */
class MinuteAggregator {
    private class Bin {
        var hrSum = 0.0; var hrN = 0
        var steps = 0; var est = false
        var edaSum = 0.0; var edaN = 0
        var skinSum = 0.0; var skinN = 0
        val ax = DoubleArray(12); val ay = DoubleArray(12); val az = DoubleArray(12); val an = IntArray(12)
    }

    private val bins = TreeMap<Long, Bin>()
    private val wear = TreeMap<Long, Boolean>()
    /** Time and total of the last step reading; kept by the owner across restarts. */
    var steps: Pair<Long, Long>? = null
    private val runs = ArrayList<BeatRun>()
    private var run = ArrayList<Int>()
    private var runStart = 0L
    private var runEnd = 0L

    private fun bin(utcMs: Long) = bins.getOrPut(utcMs / 60_000) { Bin() }

    private val seen = java.util.TreeSet<Long>()

    /** Readings come once a second, but the Samsung tracker and Health Services both deliver them: within half a second it is the same one. */
    fun hr(utcMs: Long, bpm: Double) {
        if (bpm !in 25.0..250.0 || seen.subSet(utcMs - 499, true, utcMs + 499, true).isNotEmpty()) return
        seen.add(utcMs); if (seen.size > 20_000) seen.pollFirst()
        bin(utcMs).let { it.hrSum += bpm; it.hrN++ }
    }
    fun eda(utcMs: Long, uS: Double) { if (uS >= 0) bin(utcMs).let { it.edaSum += uS; it.edaN++ } }
    fun skin(utcMs: Long, c: Double) { if (c in 15.0..45.0) bin(utcMs).let { it.skinSum += c; it.skinN++ } }
    fun worn(utcMs: Long, on: Boolean) { wear[utcMs] = on }

    fun accel(utcMs: Long, x: Double, y: Double, z: Double) {
        val b = bin(utcMs); val k = ((utcMs % 60_000) / 5_000).toInt()
        b.ax[k] += x; b.ay[k] += y; b.az[k] += z; b.an[k]++
    }

    /** [total] = steps since boot. A late reading is spread back over the minutes it must have taken, below the walking cadence threshold. */
    fun stepTotal(utcMs: Long, total: Long) {
        val p = steps
        steps = utcMs to total
        if (p == null || utcMs < p.first) return // first reading ever, or out of order
        val d = (if (total < p.second) total else total - p.second).toInt() // after a reboot the counter began at 0
        if (d == 0) return
        val gapMin = (utcMs - p.first) / 60_000.0
        if (gapMin <= 2 || d < 20) { bin(utcMs).steps += d; return }
        val n = minOf(ceil(d / 90.0), ceil(gapMin)).toInt().coerceAtLeast(1)
        for (k in 0 until n) bin(utcMs - k * 60_000L).let { it.steps += d / n + if (k < d % n) 1 else 0; it.est = true }
    }

    /** One heartbeat interval ending at [utcMs]. A rejected beat ends the run, so differences are never taken across it. */
    fun beat(utcMs: Long, ibiMs: Int, ok: Boolean) {
        if (!ok || ibiMs !in 300..2000) { endRun(); return }
        val start = utcMs - ibiMs
        if (run.isNotEmpty() && (abs(start - runEnd) > 1500 || run.size >= 120)) endRun()
        if (run.isEmpty()) { runStart = start; runEnd = start }
        run.add(ibiMs); runEnd += ibiMs
    }

    private fun endRun() { if (run.size >= 2) runs += BeatRun(runStart, run.toIntArray()); run = ArrayList() }

    private fun wornFraction(min: Long): Double {
        val a = min * 60_000; val b = a + 60_000
        var state = wear.floorEntry(a)?.value ?: wear.firstEntry()?.let { if (it.key < b) !it.value else null } ?: return 1.0 // never reported: trust the other sensors
        var t = a; var on = 0L
        for ((k, v) in wear.subMap(a, false, b, false)) { if (state) on += k - t; t = k; state = v }
        if (state) on += b - t
        return on / 60_000.0
    }

    /** Rows for every complete minute before [beforeMin]. Later samples of the same minute give another partial row, to be merged. */
    fun drain(beforeMin: Long, battery: Int = -1): List<MinuteRow> {
        val done = bins.headMap(beforeMin)
        val out = done.map { (m, b) ->
            val ang = (0 until 12).filter { b.an[it] > 0 }.map { k -> Math.toDegrees(atan2(b.az[k], sqrt(b.ax[k] * b.ax[k] + b.ay[k] * b.ay[k]))) }
            MinuteRow(
                m, wornFraction(m) >= 0.5, if (b.hrN > 0) b.hrSum / b.hrN else Double.NaN, b.hrN, b.steps, b.est,
                if (ang.isEmpty()) Double.NaN else ang.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 },
                if (ang.size < 2) Double.NaN else ang.zipWithNext { p, q -> abs(q - p) }.max(),
                if (b.edaN > 0) b.edaSum / b.edaN else Double.NaN, b.edaN, if (b.skinN > 0) b.skinSum / b.skinN else Double.NaN, battery,
            )
        }
        done.clear()
        wear.floorKey((beforeMin - 60) * 60_000)?.let { wear.headMap(it).clear() }
        return out
    }

    fun drainBeats(all: Boolean = false): List<BeatRun> { if (all) endRun(); return ArrayList(runs).also { runs.clear() } }
}
