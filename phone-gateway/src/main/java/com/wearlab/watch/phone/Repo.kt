package com.wearlab.watch.phone

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import com.wearlab.common.TransferProtocol
import com.wearlab.common.Words
import com.wearlab.common.daily.*
import com.wearlab.watch.gateway.Store
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.zip.GZIPInputStream

data class Settings(
    val lang: String = "auto", val theme: String = "auto", val night: Boolean = true, val day: Boolean = true, val prompts: Boolean = true,
    /** Highest heart rate for zones and load. 0 = not set: 190 is used and the screen says so. */
    val hrMax: Int = 0, val demo: Boolean = false,
) { fun words() = Words(if (lang == "auto") Locale.getDefault().language == "fa" else lang == "fa") }

class Night(val restless: List<IntArray>, val hrShare: Double, val hrvSegments: Int, val hrvPossible: Int)

/** One consistent picture for all screens. */
class Data(
    val r: DailyReport, val dayStart: LongArray, val mood: Map<String, List<Double?>>, val checks: List<DayEvent>, val tags: Map<Int, String>,
    val calories: Double?, val floors: Double?, val lastImport: Long?, val demo: Boolean, val hrMaxSet: Boolean,
) {
    val n get() = r.n
    val today get() = r.today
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

object Repo {
    private const val DAYS = 60
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _data = MutableStateFlow<Data?>(null)
    val data: StateFlow<Data?> = _data
    private val _settings = MutableStateFlow(Settings())
    val settings: StateFlow<Settings> = _settings
    private var job: Job? = null

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("app", Context.MODE_PRIVATE)

    fun init(c: Context) {
        val p = prefs(c)
        _settings.value = Settings(p.getString("lang", "auto")!!, p.getString("theme", "auto")!!, p.getBoolean("night", true), p.getBoolean("day", true), p.getBoolean("prompts", true), p.getInt("hrMax", 0), p.getBoolean("demo", false))
    }

    fun set(c: Context, s: Settings) {
        prefs(c).edit().putString("lang", s.lang).putString("theme", s.theme).putBoolean("night", s.night).putBoolean("day", s.day).putBoolean("prompts", s.prompts).putInt("hrMax", s.hrMax).putBoolean("demo", s.demo).apply()
        val old = _settings.value; _settings.value = s
        if (old.demo != s.demo) _data.value = null
        refresh(c)
    }

    /** Recomputes after an import, a new day, or a changed setting; a burst of calls ends in one computation. */
    fun refresh(c: Context) {
        val app = c.applicationContext
        job?.cancel()
        job = scope.launch {
            delay(150)
            try {
                if (!_settings.value.demo) Importer(Db.get(app)).importAll(Store.root(app))
                val d = if (_settings.value.demo) demo(app, _settings.value.hrMax) else load(Db.get(app).dao(), System.currentTimeMillis(), _settings.value.hrMax)
                ensureActive(); _data.value = d
                if (!d.demo) pushSummary(app, d)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.e("WearLab", "refresh", e) }
        }
    }

    /** Called by the gateway service for each verified file, possibly without any screen open. */
    fun received(c: Context, session: String, f: File) {
        init(c)
        runCatching { Importer(Db.get(c)).import(session, f) }.onFailure { Log.e("WearLab", "import $session/${f.name}", it) }
        refresh(c)
    }

    /** What the wearer enters on the phone is written as a segment too: the files stay the complete record. */
    fun event(c: Context, type: String, json: JSONObject) {
        val app = c.applicationContext
        scope.launch {
            val t = System.currentTimeMillis(); val dir = File(Store.root(app), "${DailyFormat.PREFIX}phone").apply { mkdirs() }
            val part = File(dir, "seg_$t.tmp"); part.writeText(DailyFormat.header("phone", "app", TimeZone.getDefault().getOffset(t) / 60_000) + DailyFormat.line(DayEvent(t, type, json.toString())))
            part.renameTo(File(dir, "seg_$t.csv")); refresh(app)
        }
    }

    // ------------------------------------------------------------------------------------------------

    fun dayStarts(nowMs: Long, n: Int, tz: TimeZone = TimeZone.getDefault()): LongArray {
        val c = Calendar.getInstance(tz, Locale.US).apply { timeInMillis = nowMs; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0); add(Calendar.DAY_OF_MONTH, -(n - 1)) }
        return LongArray(n + 1) { c.timeInMillis.also { c.add(Calendar.DAY_OF_MONTH, 1) } }
    }

    fun load(dao: DailyDao, nowMs: Long, hrMax: Int): Data {
        val all = dayStarts(nowMs, DAYS); val first = dao.firstMinute()?.times(60_000)
        val skip = if (first == null) DAYS - 1 else (0 until DAYS - 1).count { all[it + 1] <= first }
        val ds = all.copyOfRange(skip, all.size); val n = ds.size - 1; val t = DayTable(n)
        fun index(ms: Long): Int { val d = ds.indexOfLast { it <= ms }; val m = ((ms - ds.getOrElse(d) { ds[0] }) / 60_000).toInt(); return if (d !in 0 until n || m >= Daily.DAY) -1 else d * Daily.DAY + m }
        for (d in 0 until n) for (e in dao.minutes(ds[d] / 60_000, ds[d + 1] / 60_000)) { val m = (e.min - ds[d] / 60_000).toInt(); if (m < Daily.DAY) t.set(d * Daily.DAY + m, e.row()) }
        for (h in dao.hrv5(ds[0] / Importer.BUCKET, ds[n] / Importer.BUCKET)) index(h.bucket * Importer.BUCKET).let { if (it >= 0) t.hrv5[it / 5] = h.rmssd }
        val date = String.format(Locale.US, "%tF", nowMs); val tot = dao.totals().filter { it.date == date }.associate { it.key to it.value }
        // Today ends at the last minute that arrived: the watch sends about hourly, and what has not come yet is not "not worn".
        val passed = ((nowMs - ds[n - 1]) / 60_000).toInt().coerceIn(0, Daily.DAY); val got = (passed - 1 downTo 0).firstOrNull { t.seen[(n - 1) * Daily.DAY + it] }?.plus(1) ?: 0
        return build(t, ds, got, dao.events(ds[0]).map { DayEvent(it.utcMs, it.type, it.json) }, ::index, hrMax, tot["calories"], tot["floors"], dao.lastImport(), false)
    }

    fun demo(c: Context, hrMax: Int, nowMs: Long = System.currentTimeMillis()): Data {
        val seg = GZIPInputStream(c.assets.open("demo.wlz")).bufferedReader().useLines { DailyFormat.parse(it) }
        val n = (seg.minutes.last().min / Daily.DAY).toInt() + 1; val t = DayTable(n); val ds = dayStarts(nowMs, n)
        for (r in seg.minutes) t.set(r.min.toInt(), r)
        for ((b, g) in seg.beats.groupBy { (it.start / Importer.BUCKET).toInt() }) Daily.rmssd(g.map { it.ibi })?.let { t.hrv5[b] = it }
        return build(t, ds, (seg.minutes.last().min % Daily.DAY).toInt() + 1, seg.events, { (it / 60_000).toInt() }, hrMax, 2140.0, 9.0, nowMs, true)
    }

    private fun build(t: DayTable, ds: LongArray, now: Int, ev: List<DayEvent>, index: (Long) -> Int, hrMax: Int, cal: Double?, floors: Double?, last: Long?, demo: Boolean): Data {
        val n = t.n; val sum = HashMap<String, Array<ArrayList<Double>>>(); val tags = HashMap<Int, String>(); val checks = ArrayList<DayEvent>()
        for (e in ev) {
            val i = index(e.utcMs); if (i < 0) continue
            val j = runCatching { JSONObject(e.json) }.getOrNull() ?: continue
            when (e.type) {
                "mood" -> { checks += e; for (k in j.keys()) sum.getOrPut(k) { Array(n) { ArrayList() } }[i / Daily.DAY].add(j.getDouble(k)) }
                "tag" -> if (i / Daily.DAY == n - 1) tags[j.getInt("start")] = j.getString("tag")
            }
        }
        val mood = sum.mapValues { (_, v) -> v.map { x -> if (x.isEmpty()) null else x.average() } }
        return Data(DailyReport(t, now.coerceIn(0, Daily.DAY), mood, if (hrMax > 0) hrMax.toDouble() else 190.0), ds, mood, checks, tags, cal, floors, last, demo, hrMax > 0)
    }

    /** Language, plan, own range and last night for the glance, tile and questions on the watch. */
    fun summary(d: Data, s: Settings): JSONObject = JSONObject().apply {
        val r = d.r; val t = d.today
        put("lang", if (s.words().fa) "fa" else "en"); put("prompts", s.prompts); put("plan", JSONObject().put("night", s.night).put("day", s.day))
        put("band", JSONArray(r.band.map { b -> if (b == null) JSONObject.NULL else JSONArray(listOf(Math.round(b[0] * 10) / 10.0, Math.round(b[1] * 10) / 10.0)) }))
        r.sleep[t]?.let {
            put("night_date", String.format(Locale.US, "%tF", d.dayStart[t])); put("sleep_start", it.start); put("sleep_end", it.end); put("asleep_min", it.asleepMin)
            r.nightHr[t]?.let { v -> put("night_hr", Math.round(v)) }; r.hrv[t]?.let { v -> put("hrv", Math.round(v)) }; put("sleep_state", r.judged.getValue("sleep_min").state.name.lowercase())
        }
    }

    private suspend fun pushSummary(c: Context, d: Data) = withContext(Dispatchers.IO) {
        // The Data Layer keeps the item and delivers it when the watch is back in range; an unchanged item is not sent again.
        runCatching { com.google.android.gms.tasks.Tasks.await(Wearable.getDataClient(c).putDataItem(PutDataRequest.create(TransferProtocol.SUMMARY).setData(summary(d, _settings.value).toString().toByteArray()).setUrgent())) }
            .onFailure { Log.i("WearLab", "watch not reachable: ${it.message}") }
    }

    suspend fun deleteAll(c: Context) = withContext(Dispatchers.IO) {
        job?.cancelAndJoin()
        Db.get(c).clearAllTables()
        Store.root(c).listFiles { f -> f.isDirectory && f.name.startsWith(DailyFormat.PREFIX) }?.forEach { it.deleteRecursively() }
        refresh(c)
    }
}
