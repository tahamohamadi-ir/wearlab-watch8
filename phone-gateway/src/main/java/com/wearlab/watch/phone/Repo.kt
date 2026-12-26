package com.wearlab.watch.phone

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import com.wearlab.common.TransferProtocol
import com.wearlab.common.daily.*
import com.wearlab.watch.gateway.Store
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.File
import java.util.TimeZone

object Repo {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _data = MutableStateFlow<Data?>(null)
    val data: StateFlow<Data?> = _data
    private val _settings = MutableStateFlow(Settings())
    val settings: StateFlow<Settings> = _settings
    private var job: Job? = null

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("app", Context.MODE_PRIVATE)

    fun init(c: Context) {
        val p = prefs(c)
        _settings.value = Settings(p.getString("lang", "auto")!!, p.getString("theme", "auto")!!, p.getBoolean("night", true), p.getBoolean("day", true), p.getBoolean("prompts", true), p.getInt("hrMax", 0), p.getBoolean("demo", false),
            p.getString("mode", DailyPlan.Mode.BALANCED.key)!!, p.getLong("modeAt", 0), p.getInt("goal", 0), p.getString("medAt", "")!!.split(',').mapNotNull { it.toIntOrNull() }, p.getInt("moodAsk", 0), p.getBoolean("move", false))
    }

    fun set(c: Context, new: Settings) {
        val old = _settings.value; val s = if (new.mode != old.mode) new.copy(modeAt = System.currentTimeMillis()) else new
        save(c, s); _settings.value = s
        if (old.demo != s.demo) _data.value = null
        refresh(c)
    }

    private fun save(c: Context, s: Settings) {
        prefs(c).edit().putString("lang", s.lang).putString("theme", s.theme).putBoolean("night", s.night).putBoolean("day", s.day).putBoolean("prompts", s.prompts).putInt("hrMax", s.hrMax).putBoolean("demo", s.demo)
            .putString("mode", s.mode).putLong("modeAt", s.modeAt).putInt("goal", s.goal).putString("medAt", s.medAt.joinToString(",")).putInt("moodAsk", s.moodAsk).putBoolean("move", s.move).apply()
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
                if (!d.demo) adopt(_settings.value, d)?.let { save(app, it); _settings.value = it }
                if (!d.demo) pushSummary(app, d)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.e("WearLab", "refresh", e) }
        }
    }

    /** The settings with the measuring mode chosen on the watch, if that was later; null = nothing to change. */
    fun adopt(s: Settings, d: Data): Settings? = d.watchMode?.takeIf { it.first > s.modeAt }?.let { s.copy(mode = DailyPlan.Mode.of(it.second).key, modeAt = it.first) }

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

    fun dayStarts(nowMs: Long, n: Int, tz: TimeZone = TimeZone.getDefault()) = Model.dayStarts(nowMs, n, tz)
    fun load(dao: DailyDao, nowMs: Long, hrMax: Int): Data = Model.load(RoomSource(dao), nowMs, hrMax)
    fun demo(c: Context, hrMax: Int, nowMs: Long = System.currentTimeMillis()): Data = Model.demo(c.assets.open("demo.wlz"), hrMax, nowMs)
    fun summary(d: Data, s: Settings): JSONObject = Model.summary(d, s)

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
