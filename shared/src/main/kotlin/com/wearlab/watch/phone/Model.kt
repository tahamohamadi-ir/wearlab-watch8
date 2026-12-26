package com.wearlab.watch.phone

import com.wearlab.common.Words
import com.wearlab.common.daily.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.zip.GZIPInputStream

// Everything the screens show, without Android: compiled into the phone app and the Windows app.

data class Settings(
    val lang: String = "auto", val theme: String = "auto", val night: Boolean = true, val day: Boolean = true, val prompts: Boolean = true,
    /** Highest heart rate for zones and load. 0 = not set: 190 is used and the screen says so. */
    val hrMax: Int = 0, val demo: Boolean = false,
) { fun words() = Words(if (lang == "auto") Locale.getDefault().language == "fa" else lang == "fa") }

class Night(val restless: List<IntArray>, val hrShare: Double, val hrvSegments: Int, val hrvPossible: Int)

/** Something the wearer entered; [i] = day * 1440 + minute. */
class Entry(val e: DayEvent, val i: Int, val j: JSONObject) { val day get() = i / Daily.DAY; val minute get() = i % Daily.DAY }

/** One consistent picture for all screens. Its last day is "today", or with [past] an earlier day seen with what was known then. */
class Data(
    val r: DailyReport, val dayStart: LongArray, val mood: Map<String, List<Double?>>, val entries: List<Entry>, private val totals: Map<String, Map<String, Double>>,
    val lastImport: Long?, val battery: Pair<Long, Int>?, val demo: Boolean, private val hrMax: Int, val past: Boolean = false,
    /** Opened from a file on the PC: nothing can be entered or corrected there. */
    val viewer: Boolean = false,
) {
    val n get() = r.n
    val today get() = r.today
    val hrMaxSet get() = hrMax > 0
    /** Name of the last day at the end of a chart. */
    fun lastDay(w: Words) = if (past) w.short(dayStart[today]) else w("امروز", "Today")
    /** Mood checks, notes and answers of the shown day, in order of time. */
    val ofDay = entries.filter { it.day == today }.sortedBy { it.i }
    val calories get() = totals[String.format(Locale.US, "%tF", dayStart[today])]?.get("calories")
    /** Medication names used before, latest first: offered on the phone and the watch. */
    val meds = entries.filter { it.e.type == DayEvent.LOG && it.j.optString("kind") == "med" }.sortedByDescending { it.i }.map { it.j.optString("name") }.filter { it.isNotBlank() }.distinct()

    /** The answer to a rise. The watch knew less of the day when it asked, so its start may differ by some minutes. */
    fun tagOf(x: Daily.Rise): Entry? = tagsOf(x).lastOrNull()
    fun tagsOf(x: Daily.Rise): List<Entry> = ofDay.filter { it.e.type == "tag" && it.j.getInt("start").let { s -> s < x.start + x.minutes + 10 && s + it.j.optInt("minutes", 1) > x.start - 10 } }.sortedBy { it.e.utcMs }

    // Each earlier day holds its own table of minutes: only the last few looked at are kept.
    private val views = java.util.Collections.synchronizedMap(object : LinkedHashMap<Int, Data>(16, .75f, true) { override fun removeEldestEntry(e: Map.Entry<Int, Data>) = size > 6 })
    fun cached(d: Int): Data? = if (d == today) this else views[d]
    /** Day [d] as it looked at its end: only earlier days count for the own range. */
    fun asOf(d: Int): Data = cached(d) ?: Data(DailyReport(r.t.take(d + 1), Daily.DAY, emptyMap(), Model.hrMaxOr190(hrMax)), dayStart.copyOf(d + 2), mood.mapValues { it.value.subList(0, d + 1) }, entries, totals, lastImport, battery, demo, hrMax, true, viewer).also { views[d] = it }

    /** Days with a night, i.e. how far the own range has been learned. */
    val nights = r.nightHr.dropLast(1).takeLast(Daily.RANGE_DAYS).count { it != null }
    val hasToday = (0 until Daily.DAY).any { r.t.seen[today * Daily.DAY + it] }
    fun hr5(d: Int): DoubleArray = DoubleArray(288) { i -> var s = 0.0; var k = 0; for (j in 0 until 5) r.t.hr[d * Daily.DAY + i * 5 + j].let { if (!it.isNaN()) { s += it; k++ } }; if (k == 0) Double.NaN else s / k }
    /** Off the wrist, or (third value 1) nothing recorded at all: watch off, monitoring off or not sent yet. */
    fun unworn(d: Int): List<IntArray> { val e = if (d == today) r.nowMin else Daily.DAY; return Daily.runs(e) { !r.t.worn[d * Daily.DAY + it] }.filter { it[1] - it[0] >= 10 }.map { x -> intArrayOf(x[0], x[1], if ((x[0] until x[1]).count { !r.t.seen[d * Daily.DAY + it] } * 2 > x[1] - x[0]) 1 else 0) } }
    fun stepsByHour(d: Int) = IntArray(24) { h -> (0 until 60).sumOf { r.t.steps[d * Daily.DAY + h * 60 + it] } }
    fun night(d: Int): Night? = r.sleep[d]?.let { s ->
        val o = d * Daily.DAY; val still = (s.start until s.end).map { i -> val k = o + i; k > 0 && !r.t.angle[k].isNaN() && Math.abs(r.t.angle[k] - r.t.angle[k - 1]) <= 5 && !(r.t.move[k] > 5) }
        val seg = (o + s.start) / 5..(o + s.end - 1) / 5
        Night(Daily.runs(still.size) { !still[it] }.map { intArrayOf(it[0] + s.start, it[1] + s.start) }, (s.start until s.end).count { !r.t.hr[o + it].isNaN() }.toDouble() / (s.end - s.start), seg.count { !r.t.hrv5[it].isNaN() }, seg.count())
    }
}

enum class Pull { IDLE, ASKING, SENDING, DONE, AWAY, SILENT, FAILED }
class PullUi(val state: Pull, val files: Int = 0, val monitoring: Boolean = true)

/** Length of the segments HRV is computed over, in ms. */
const val BUCKET = 300_000L

/** The beats of a run that fall into 5-minute segment [b]; a run is cut at the border. */
fun beatsIn(start: Long, ibi: IntArray, b: Long): IntArray { var t = start; return ibi.filter { x -> val ok = t / BUCKET == b; t += x; ok }.toIntArray() }

/** Where the records come from: the phone's database, or segments read from a backup. */
interface Source {
    fun firstMinute(): Long?
    fun minutes(a: Long, b: Long): List<MinuteRow>
    fun hrv5(a: Long, b: Long): List<Pair<Long, Double>>
    fun events(from: Long): List<DayEvent>
    fun totals(): List<DayTotal>
    fun lastImport(): Long?
    fun lastBattery(): Pair<Long, Int>?
}

/** Segments held in memory only. Same rules as the database: partial minutes add up, a segment counts once, beats join across segments. */
class Records : Source {
    private val min = java.util.TreeMap<Long, MinuteRow>(); private val beats = java.util.TreeMap<Long, IntArray>()
    private val ev = LinkedHashMap<Pair<Long, String>, DayEvent>(); private val tot = LinkedHashMap<Pair<String, String>, DayTotal>(); private val names = HashSet<String>()
    private var zoneAt = Long.MIN_VALUE
    var badLines = 0; private set
    /** Files that are not everyday data at all, or damaged from the first line. */
    var unreadable = 0
    /** UTC offset of the newest recording, in minutes: days are cut where the wearer was, not where the PC is. */
    var tzOffsetMin: Int? = null; private set
    val files get() = names.size
    val lastMinute: Long? get() = min.keys.lastOrNull()

    fun add(name: String, s: Segment): Boolean {
        if (!names.add(name)) return false
        for (r in s.minutes) min.merge(r.min, r, MinuteRow::merge)
        for (b in s.beats) beats[b.start] = b.ibi
        for (e in s.events) ev[e.utcMs to e.type] = e
        for (t in s.totals) tot[t.date to t.key] = t
        badLines += s.badLines
        s.minutes.maxOfOrNull { it.min }?.let { if (it > zoneAt) { zoneAt = it; tzOffsetMin = s.tzOffsetMin } }
        return true
    }

    override fun firstMinute() = min.keys.firstOrNull()
    override fun minutes(a: Long, b: Long) = min.subMap(a, b).values.toList()
    override fun hrv5(a: Long, b: Long): List<Pair<Long, Double>> {
        val m = java.util.TreeMap<Long, ArrayList<IntArray>>()
        for ((s, x) in beats) for (k in s / BUCKET..(s + x.sum()) / BUCKET) if (k in a until b) beatsIn(s, x, k).let { if (it.isNotEmpty()) m.getOrPut(k) { ArrayList() }.add(it) }
        return m.mapNotNull { (k, v) -> Daily.rmssd(v)?.let { k to it } }
    }
    override fun events(from: Long) = ev.values.filter { it.utcMs >= from }.sortedBy { it.utcMs }
    override fun totals() = tot.values.toList()
    override fun lastImport(): Long? = null
    override fun lastBattery() = min.descendingMap().values.firstOrNull { it.battery >= 0 }?.let { it.min * 60_000 to it.battery }
}

object Model {
    const val DAYS = 60

    fun dayStarts(nowMs: Long, n: Int, tz: TimeZone = TimeZone.getDefault()): LongArray {
        val c = Calendar.getInstance(tz, Locale.US).apply { timeInMillis = nowMs; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0); add(Calendar.DAY_OF_MONTH, -(n - 1)) }
        return LongArray(n + 1) { c.timeInMillis.also { c.add(Calendar.DAY_OF_MONTH, 1) } }
    }

    /** The picture of the last [days] days up to [nowMs]. [past] = that day is not today (a file opened later). */
    fun load(src: Source, nowMs: Long, hrMax: Int, days: Int = DAYS, past: Boolean = false, viewer: Boolean = false): Data {
        val all = dayStarts(nowMs, days); val first = src.firstMinute()?.times(60_000)
        val skip = if (first == null) days - 1 else (0 until days - 1).count { all[it + 1] <= first }
        val ds = all.copyOfRange(skip, all.size); val n = ds.size - 1; val t = DayTable(n)
        fun index(ms: Long): Int { val d = java.util.Arrays.binarySearch(ds, ms).let { if (it < 0) -it - 2 else it }; val m = ((ms - ds.getOrElse(d) { ds[0] }) / 60_000).toInt(); return if (d !in 0 until n || m >= Daily.DAY) -1 else d * Daily.DAY + m }
        for (d in 0 until n) for (e in src.minutes(ds[d] / 60_000, ds[d + 1] / 60_000)) { val m = (e.min - ds[d] / 60_000).toInt(); if (m < Daily.DAY) t.set(d * Daily.DAY + m, e) }
        for ((b, v) in src.hrv5(ds[0] / BUCKET, ds[n] / BUCKET)) index(b * BUCKET).let { if (it >= 0) t.hrv5[it / 5] = v }
        val tot = src.totals().groupBy { it.date }.mapValues { (_, v) -> v.associate { it.key to it.value } }
        // Today ends at the last minute that arrived: the watch sends about hourly, and what has not come yet is not "not worn".
        val passed = if (past) Daily.DAY else ((nowMs - ds[n - 1]) / 60_000).toInt().coerceIn(0, Daily.DAY); val got = (passed - 1 downTo 0).firstOrNull { t.seen[(n - 1) * Daily.DAY + it] }?.plus(1) ?: 0
        return build(t, ds, got, src.events(ds[0]), ::index, hrMax, tot, src.lastImport(), src.lastBattery(), false, past, viewer)
    }

    fun demo(file: InputStream, hrMax: Int, nowMs: Long = System.currentTimeMillis(), viewer: Boolean = false): Data {
        val seg = GZIPInputStream(file).bufferedReader().useLines { DailyFormat.parse(it) }
        val n = (seg.minutes.last().min / Daily.DAY).toInt() + 1; val t = DayTable(n); val ds = dayStarts(nowMs, n)
        for (r in seg.minutes) t.set(r.min.toInt(), r)
        for ((b, g) in seg.beats.groupBy { (it.start / BUCKET).toInt() }) Daily.rmssd(g.map { it.ibi })?.let { t.hrv5[b] = it }
        return build(t, ds, (seg.minutes.last().min % Daily.DAY).toInt() + 1, seg.events + (0 until n).flatMap { d -> listOf(480 + d * 7 % 25 to "med", 570 + d * 13 % 50 to "caffeine").map { (m, x) -> DayEvent((d * 1440L + m) * 60_000, DayEvent.LOG, """{"kind":"$x"}""") } }, { (it / 60_000).toInt() }, hrMax, mapOf(String.format(Locale.US, "%tF", ds[n - 1]) to mapOf("calories" to 2140.0)), nowMs, null, true, false, viewer)
    }

    fun hrMaxOr190(v: Int) = if (v > 0) v.toDouble() else 190.0

    private fun build(t: DayTable, ds: LongArray, now: Int, ev: List<DayEvent>, index: (Long) -> Int, hrMax: Int, totals: Map<String, Map<String, Double>>, last: Long?, battery: Pair<Long, Int>?, demo: Boolean, past: Boolean, viewer: Boolean): Data {
        val n = t.n; val sum = HashMap<String, Array<ArrayList<Double>>>(); val entries = ArrayList<Entry>()
        for (e in DayEvent.live(ev)) {
            if (e.type != "mood" && e.type != "tag" && e.type != DayEvent.LOG) continue
            val i = index(e.utcMs); if (i < 0) continue
            val j = runCatching { JSONObject(e.json) }.getOrNull() ?: continue
            if (e.type == "tag" && !(j.has("start") && j.has("tag"))) continue
            entries += Entry(e, i, j)
            if (e.type == "mood") for (k in j.keys()) sum.getOrPut(k) { Array(n) { ArrayList() } }[i / Daily.DAY].add(j.getDouble(k))
        }
        val mood = sum.mapValues { (_, v) -> v.map { x -> if (x.isEmpty()) null else x.average() } }
        return Data(DailyReport(t, now.coerceIn(0, Daily.DAY), mood, hrMaxOr190(hrMax)), ds, mood, entries, totals, last, battery, demo, hrMax, past, viewer)
    }

    /** Language, plan, own range and last night for the glance, tile and questions on the watch. */
    fun summary(d: Data, s: Settings): JSONObject = JSONObject().apply {
        val r = d.r; val t = d.today
        put("lang", if (s.words().fa) "fa" else "en"); put("prompts", s.prompts); put("meds", JSONArray(d.meds.take(2))); put("plan", JSONObject().put("night", s.night).put("day", s.day))
        // the watch does not know when its wearer sleeps: in these hours it must not call a value a rise
        put("sleeping_hours", JSONArray(r.sleepingHours.sorted()))
        put("band", JSONArray(r.band.map { b -> if (b == null) JSONObject.NULL else JSONArray(listOf(Math.round(b[0] * 10) / 10.0, Math.round(b[1] * 10) / 10.0)) }))
        r.sleep[t]?.let {
            put("night_date", String.format(Locale.US, "%tF", d.dayStart[t])); put("sleep_start", it.start); put("sleep_end", it.end); put("asleep_min", it.asleepMin)
            r.nightHr[t]?.let { v -> put("night_hr", Math.round(v)) }; r.hrv[t]?.let { v -> put("hrv", Math.round(v)) }; put("sleep_state", r.judged.getValue("sleep_min").state.name.lowercase())
        }
    }
}
