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

/** Something the wearer entered; [i] = day * 1440 + minute. */
class Entry(val e: DayEvent, val i: Int, val j: JSONObject) { val day get() = i / Daily.DAY; val minute get() = i % Daily.DAY }

/** One consistent picture for all screens. Its last day is "today", or with [past] an earlier day seen with what was known then. */
class Data(
    val r: DailyReport, val dayStart: LongArray, val mood: Map<String, List<Double?>>, val entries: List<Entry>, private val totals: Map<String, Map<String, Double>>,
    val lastImport: Long?, val battery: Pair<Long, Int>?, val demo: Boolean, private val hrMax: Int, val past: Boolean = false,
) {
    val n get() = r.n
    val today get() = r.today
    val hrMaxSet get() = hrMax > 0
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
    fun asOf(d: Int): Data = cached(d) ?: Data(DailyReport(r.t.take(d + 1), Daily.DAY, emptyMap(), Repo.hrMaxOr190(hrMax)), dayStart.copyOf(d + 2), mood.mapValues { it.value.subList(0, d + 1) }, entries, totals, lastImport, battery, demo, hrMax, true).also { views[d] = it }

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

    private var stamp = 0L
    @Synchronized private fun stamp(): Long { stamp = maxOf(stamp + 1, System.currentTimeMillis()); return stamp }

    /** Takes back [remove] and stores [add]; correcting an entry is both. The files stay the complete record, so each is a segment of its own. */
    fun change(c: Context, remove: List<DayEvent>, add: DayEvent?) {
        val app = c.applicationContext
        scope.launch(Dispatchers.IO) {
            try { write(Store.root(app), Db.get(app).dao(), remove, add) } catch (e: Exception) { Log.e("WearLab", "entry", e) }
            refresh(app)
        }
    }

    fun write(root: File, dao: DailyDao, remove: List<DayEvent>, add: DayEvent?) {
        val dir = File(root, "${DailyFormat.PREFIX}phone").apply { mkdirs() }
        fun put(e: DayEvent) { val t = stamp(); val part = File(dir, "seg_$t.tmp"); part.writeText(DailyFormat.header("phone", "app", TimeZone.getDefault().getOffset(t) / 60_000) + DailyFormat.line(e)); check(part.renameTo(File(dir, "seg_$t.csv"))) { "could not store the entry" } }
        // First the new one: an interruption may leave both, never neither.
        if (add != null) put(add.let { a -> if (remove.any { it.utcMs == a.utcMs && it.type == a.type }) a.copy(utcMs = a.utcMs + 1) else a })
        for (e in remove) {
            put(e.gone(stamp())); dao.deleteEvent(e.utcMs, e.type)
            // Typed on this phone: its words are erased, not only hidden. What came from the watch stays in its verified file.
            dir.listFiles { f -> f.name.endsWith(".csv") }?.filter { f -> f.useLines { l -> l.any { it.startsWith("E,${e.utcMs},${e.type},") } } }?.forEach { it.delete() }
        }
    }

    // ------------------------------------------------------------------------------------------------ asking the watch

    enum class Pull { IDLE, ASKING, SENDING, DONE, AWAY, SILENT, FAILED }
    class PullUi(val state: Pull, val files: Int = 0, val monitoring: Boolean = true)
    private val _pull = MutableStateFlow(PullUi(Pull.IDLE))
    val pull: StateFlow<PullUi> = _pull
    /** What happened last time is not news when the app is opened again. */
    fun forgetPull() { _pull.value.let { if (it.state != Pull.ASKING && it.state != Pull.SENDING) _pull.compareAndSet(it, PullUi(Pull.IDLE)) } }
    private var started = CompletableDeferred<JSONObject>(); private var ended = CompletableDeferred<JSONObject>()

    fun askWatch(c: Context) {
        if (_pull.value.state == Pull.ASKING || _pull.value.state == Pull.SENDING) return
        val app = c.applicationContext; _pull.value = PullUi(Pull.ASKING); started = CompletableDeferred(); ended = CompletableDeferred()
        scope.launch(Dispatchers.IO) {
            _pull.value = try {
                val node = com.google.android.gms.tasks.Tasks.await(Wearable.getNodeClient(app).connectedNodes).let { n -> n.firstOrNull { it.isNearby } ?: n.firstOrNull() }
                if (node == null) PullUi(Pull.AWAY) else {
                    com.google.android.gms.tasks.Tasks.await(Wearable.getMessageClient(app).sendMessage(node.id, TransferProtocol.PULL, ByteArray(0)))
                    val on = withTimeoutOrNull(15_000) { started.await() }?.optBoolean("monitoring", true)
                    if (on == null) PullUi(Pull.SILENT) else {
                        _pull.value = PullUi(Pull.SENDING, monitoring = on)
                        val e = withTimeoutOrNull(150_000) { ended.await() }
                        if (e?.optString("state") == "done") PullUi(Pull.DONE, e.optInt("files"), on) else PullUi(Pull.FAILED, monitoring = on)
                    }
                }
            } catch (e: Exception) { Log.i("WearLab", "ask watch: ${e.message}"); PullUi(Pull.AWAY) }
            refresh(app)
        }
    }

    fun pulled(data: ByteArray) { val j = runCatching { JSONObject(String(data)) }.getOrNull() ?: return; if (j.optString("state") == "started") started.complete(j) else { started.complete(j); ended.complete(j) } }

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
        val tot = dao.totals().groupBy { it.date }.mapValues { (_, v) -> v.associate { it.key to it.value } }
        // Today ends at the last minute that arrived: the watch sends about hourly, and what has not come yet is not "not worn".
        val passed = ((nowMs - ds[n - 1]) / 60_000).toInt().coerceIn(0, Daily.DAY); val got = (passed - 1 downTo 0).firstOrNull { t.seen[(n - 1) * Daily.DAY + it] }?.plus(1) ?: 0
        return build(t, ds, got, dao.events(ds[0]).map { DayEvent(it.utcMs, it.type, it.json) }, ::index, hrMax, tot, dao.lastImport(), dao.lastBattery()?.let { it.min * 60_000 to it.battery }, false)
    }

    fun demo(c: Context, hrMax: Int, nowMs: Long = System.currentTimeMillis()): Data {
        val seg = GZIPInputStream(c.assets.open("demo.wlz")).bufferedReader().useLines { DailyFormat.parse(it) }
        val n = (seg.minutes.last().min / Daily.DAY).toInt() + 1; val t = DayTable(n); val ds = dayStarts(nowMs, n)
        for (r in seg.minutes) t.set(r.min.toInt(), r)
        for ((b, g) in seg.beats.groupBy { (it.start / Importer.BUCKET).toInt() }) Daily.rmssd(g.map { it.ibi })?.let { t.hrv5[b] = it }
        return build(t, ds, (seg.minutes.last().min % Daily.DAY).toInt() + 1, seg.events + (0 until n).flatMap { d -> listOf(480 + d * 7 % 25 to "med", 570 + d * 13 % 50 to "caffeine").map { (m, x) -> DayEvent((d * 1440L + m) * 60_000, DayEvent.LOG, """{"kind":"$x"}""") } }, { (it / 60_000).toInt() }, hrMax, mapOf(String.format(Locale.US, "%tF", ds[n - 1]) to mapOf("calories" to 2140.0)), nowMs, null, true)
    }

    fun hrMaxOr190(v: Int) = if (v > 0) v.toDouble() else 190.0

    private fun build(t: DayTable, ds: LongArray, now: Int, ev: List<DayEvent>, index: (Long) -> Int, hrMax: Int, totals: Map<String, Map<String, Double>>, last: Long?, battery: Pair<Long, Int>?, demo: Boolean): Data {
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
        return Data(DailyReport(t, now.coerceIn(0, Daily.DAY), mood, hrMaxOr190(hrMax)), ds, mood, entries, totals, last, battery, demo, hrMax)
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
