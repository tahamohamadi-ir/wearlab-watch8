package com.wearlab.common.daily

import java.util.Locale

/** One minute of everyday monitoring. NaN = not measured; it is never replaced by 0. */
data class MinuteRow(
    /** Minutes since 1970 UTC. */
    val min: Long,
    val worn: Boolean,
    val hr: Double = Double.NaN,
    val hrN: Int = 0,
    val steps: Int = 0,
    /** The counter was read late, so the distribution over these minutes is estimated (the sum is exact). */
    val stepsEst: Boolean = false,
    /** Forearm z-angle (deg, median of 5-s epochs) and the largest change between neighbouring epochs. */
    val angle: Double = Double.NaN,
    val move: Double = Double.NaN,
    val eda: Double = Double.NaN,
    val edaN: Int = 0,
    val skin: Double = Double.NaN,
    val battery: Int = -1,
) {
    /** Two partial rows of the same minute (a sensor batch that arrived after the first part was written). */
    fun merge(o: MinuteRow) = MinuteRow(
        min, worn && o.worn, mean(hr, hrN, o.hr, o.hrN), hrN + o.hrN, steps + o.steps, stepsEst || o.stepsEst,
        if (angle.isNaN()) o.angle else angle, if (move.isNaN()) o.move else if (o.move.isNaN()) move else maxOf(move, o.move),
        mean(eda, edaN, o.eda, o.edaN), edaN + o.edaN, if (skin.isNaN()) o.skin else skin, maxOf(battery, o.battery),
    )

    private fun mean(a: Double, n: Int, b: Double, k: Int) = when { a.isNaN() -> b; b.isNaN() -> a; else -> (a * n + b * k) / maxOf(1, n + k) }
}

/** Successive accepted beats; the time of beat k is [start] plus the intervals before it. */
class BeatRun(val start: Long, val ibi: IntArray)

/** Something said or done by the wearer (mood check, answer to a question) or by the app. [json] is one JSON object. */
data class DayEvent(val utcMs: Long, val type: String, val json: String) {
    /** Segments are never edited: taking something back is a new record that names the old one. */
    fun gone(nowMs: Long) = DayEvent(nowMs, GONE, """{"of":$utcMs,"kind":"$type"}""")

    companion object {
        const val GONE = "gone"
        /** Medication, caffeine or a note: {"kind":"med|caffeine|note","name":..,"text":..}; the time is when it happened. */
        const val LOG = "log"
        private val REF = Regex("\"of\":(\\d+),\"kind\":\"(\\w+)\"")

        /** Without the records that were taken back, in whatever order they arrived. */
        fun live(all: List<DayEvent>): List<DayEvent> {
            val gone = all.filter { it.type == GONE }.mapNotNull { e -> REF.find(e.json)?.let { it.groupValues[1].toLong() to it.groupValues[2] } }.toSet()
            return all.filter { it.type != GONE && (it.utcMs to it.type) !in gone }
        }
    }
}

/** A running total for one calendar day from another source, e.g. Health Services calories. The latest value wins. */
data class DayTotal(val date: String, val key: String, val value: Double)

class Segment(
    val device: String, val app: String, val tzOffsetMin: Int,
    val minutes: List<MinuteRow>, val beats: List<BeatRun>, val events: List<DayEvent>, val totals: List<DayTotal>,
    val badLines: Int,
)

/**
 * Everyday data travels in small immutable text segments (one per sync). The same format is written by the watch and by the
 * phone, so the phone's database can always be rebuilt from its segments, and the PC reads the same files.
 *
 *   #wearlab-daily,1,<device>,<app version>,<utc offset min>
 *   M,<epoch min>,<worn>,<hr>,<n>,<steps>,<est>,<angle>,<move>,<eda>,<n>,<skin>,<battery>
 *   I,<utc ms of first beat>,<ibi ms> <ibi ms> ...
 *   E,<utc ms>,<type>,<json>
 *   D,<yyyy-mm-dd>,<key>,<value>
 */
object DailyFormat {
    const val PREFIX = "daily_"
    private fun f(v: Double, d: Int) = if (v.isNaN()) "" else String.format(Locale.US, "%.${d}f", v)

    fun header(device: String, app: String, tzOffsetMin: Int) = "#wearlab-daily,1,$device,$app,$tzOffsetMin\n"

    fun line(r: MinuteRow) = "M,${r.min},${if (r.worn) 1 else 0},${f(r.hr, 1)},${r.hrN},${r.steps},${if (r.stepsEst) 1 else 0}," +
        "${f(r.angle, 1)},${f(r.move, 1)},${f(r.eda, 3)},${r.edaN},${f(r.skin, 2)},${if (r.battery < 0) "" else r.battery}\n"

    fun line(b: BeatRun) = "I,${b.start},${b.ibi.joinToString(" ")}\n"
    fun line(e: DayEvent) = "E,${e.utcMs},${e.type},${e.json.replace('\n', ' ')}\n"
    fun line(t: DayTotal) = "D,${t.date},${t.key},${t.value}\n"

    /** A line cut off by a crash or reboot is counted, not fatal: everything before it is kept. */
    fun parse(lines: Sequence<String>): Segment {
        var dev = ""; var app = ""; var tz = 0; var bad = 0
        val m = ArrayList<MinuteRow>(); val b = ArrayList<BeatRun>(); val e = ArrayList<DayEvent>(); val t = ArrayList<DayTotal>()
        for ((i, l) in lines.withIndex()) {
            if (l.isEmpty()) continue
            if (i == 0) {
                val h = l.split(',')
                require(h[0] == "#wearlab-daily" && h.getOrNull(1) == "1") { "not a WearLab daily segment" }
                dev = h[2]; app = h[3]; tz = h[4].toInt(); continue
            }
            try {
                when (l[0]) {
                    'M' -> l.split(',').let { c ->
                        require(c.size == 13)
                        m += MinuteRow(c[1].toLong(), c[2] == "1", n(c[3]), c[4].toInt(), c[5].toInt(), c[6] == "1", n(c[7]), n(c[8]), n(c[9]), c[10].toInt(), n(c[11]), c[12].ifEmpty { "-1" }.toInt())
                    }
                    'I' -> l.split(',').let { c -> b += BeatRun(c[1].toLong(), c[2].split(' ').map { it.toInt() }.toIntArray()) }
                    'E' -> l.split(',', limit = 4).let { c -> require(c[3].endsWith("}")); e += DayEvent(c[1].toLong(), c[2], c[3]) }
                    'D' -> l.split(',').let { c -> t += DayTotal(c[1], c[2], c[3].toDouble()) }
                    else -> bad++
                }
            } catch (x: RuntimeException) { bad++ }
        }
        return Segment(dev, app, tz, m, b, e, t, bad)
    }

    private fun n(s: String) = if (s.isEmpty()) Double.NaN else s.toDouble()
}
