package com.wearlab.watch.daily

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener2
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.wearlab.common.daily.*
import com.wearlab.watch.InspectorRuntime
import com.wearlab.watch.core.diagnostics.DeviceInfo
import com.wearlab.watch.core.time.Timebase
import com.wearlab.watch.sensor.api.SensorAdapter
import com.wearlab.watch.sensor.api.SensorConfig
import com.wearlab.watch.sensor.api.SensorSample
import com.wearlab.watch.sensor.api.SensorType
import com.wearlab.watch.transfer.PhoneSync
import kotlinx.coroutines.*
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.util.Calendar

/** What the glance, tile and complication show. */
data class DailyUi(
    val on: Boolean = false,
    val hr: Int? = null,
    val hrAtMs: Long = 0,
    val worn: Boolean = true,
    val steps: Int = 0,
    val doing: String = "",
    val error: String? = null,
    /** Minutes of today by minute of day. */
    val today: Map<Int, MinuteRow> = emptyMap(),
    val rise: Daily.Rise? = null,
    val battery: Int? = null,
    /** Percent per hour while not charging; null until an hour was seen. */
    val rate: Double? = null,
    val charging: Boolean = false,
    /** The day is measured less so that the night is not lost. */
    val saving: Boolean = false,
    /** Workouts of today that the wearer started: first and last minute of the day. */
    val workouts: List<IntArray> = emptyList(),
)

/**
 * All-day monitoring. Movement and steps are recorded by the sensor hub and handed over in batches; every ten minutes an alarm
 * wakes the CPU, the batches are collected, and [DailyPlan] decides whether the optical sensor measures for a minute, stays on or
 * rests. All state lives on one handler thread. Recording sessions have priority: [release] gives them the Samsung trackers.
 */
object DailyEngine {
    private const val TAG = "WearLabDaily"
    private const val BATCH_US = 5 * 60_000_000
    const val ACTION_TICK = "com.wearlab.watch.DAILY_TICK"

    private val thread by lazy { HandlerThread("daily").apply { start() } }
    private val handler by lazy { Handler(thread.looper) }
    private val scope by lazy { CoroutineScope(SupervisorJob() + handler.asCoroutineDispatcher() + CoroutineExceptionHandler { _, e -> Log.e(TAG, "daily", e) }) }

    private val _ui = MutableStateFlow(DailyUi())
    val ui: StateFlow<DailyUi> = _ui

    private lateinit var app: Context
    private var store: DailyStore? = null
    private var running = false
    private val agg = MinuteAggregator()
    private val jobs = HashMap<SensorType, Job>()
    private var heartSince = 0L
    private var lastWhy = ""
    private var day = 0L; private var windowAt = -1L; private var sitAt = -999
    /** What the heart sensor said since the last report: readings by status (1 = usable, -10 = arm moving ...) and usable beats. */
    private val said = java.util.TreeMap<Int, Int>(); private var beatsOk = 0
    private var worn = true
    @Volatile private var looking = 0
    private var ticking: Job? = null
    private var askedStart = -1
    private var again = false

    /** Opened on first use, always on the daily thread. */
    private fun store() = store ?: DailyStore(app).also { store = it }

    fun start(c: Context) {
        app = c.applicationContext
        scope.launch {
            if (running) return@launch
            running = true
            restoreToday()
            agg.steps = DailyPrefs.steps(app)
            registerPlatform()
            _ui.value = _ui.value.copy(on = true)
            tick()
        }
    }

    fun stop() {
        if (!::app.isInitialized) return
        scope.launch {
            if (!running) return@launch
            ticking?.cancelAndJoin() // a tick waiting in the middle would switch the sensors on again
            collectBatches()
            stopOptical()
            running = false
            sensors().unregisterListener(listener)
            write(Long.MAX_VALUE); store().closeSegment()
            app.getSystemService(AlarmManager::class.java).cancel(alarm())
            _ui.value = _ui.value.copy(on = false, doing = "")
        }
    }

    /** The glance is on screen: measure continuously so the number is live. */
    fun look(on: Boolean) { looking = if (on) looking + 1 else maxOf(0, looking - 1); if (::app.isInitialized) poke() }

    /** The phone sent a new plan or new reminders. */
    fun replan() { if (::app.isInitialized) poke() }

    fun poke() { scope.launch { if (running) tick() } }

    /** Gives the Samsung trackers to a recording session; monitoring picks them up again at the next tick after it ends. */
    suspend fun release() { if (::app.isInitialized) withContext(scope.coroutineContext.minusKey(Job)) { if (running) stopOptical() } }

    /** An answer from the wearer; kept even when all-day monitoring is off. */
    fun event(c: Context, type: String, json: JSONObject): DayEvent {
        app = c.applicationContext
        val e = DayEvent(System.currentTimeMillis(), type, json.toString())
        scope.launch { store().append(DailyFormat.line(e)) }
        return e
    }

    /** Stores something that happened at its own time, together with the minutes measured until now, also when all-day monitoring is off. */
    fun keep(c: Context, e: DayEvent) { app = c.applicationContext; scope.launch { store().append(DailyFormat.line(e)); addWorkouts(listOf(e)); write(System.currentTimeMillis() / 60_000 + 1) } }

    /** Chosen on the watch; the phone learns it from the event. */
    fun setMode(c: Context, m: DailyPlan.Mode) { val t = System.currentTimeMillis(); DailyPrefs.setMode(c, m, t); keep(c, DayEvent(t, "setting", JSONObject().put("mode", m.key).toString())); windowAt = -1; poke() }

    fun undo(c: Context, e: DayEvent) { app = c.applicationContext; scope.launch { store().append(DailyFormat.line(e.gone(System.currentTimeMillis()))) } }

    /** Values that Health Services delivers on its own schedule; they also cover the time when our optical sensor rests. */
    fun passive(c: Context, hr: List<Pair<Long, Double>>, totals: List<DayTotal>, state: String?) {
        app = c.applicationContext
        scope.launch {
            if (jobs[SensorType.HR_IBI]?.isActive != true) hr.forEach { agg.hr(it.first, it.second) }
            hr.lastOrNull()?.let { if (it.first > _ui.value.hrAtMs) _ui.value = _ui.value.copy(hr = it.second.toInt(), hrAtMs = it.first) }
            store().append(totals.joinToString("") { DailyFormat.line(it) } + (state?.let { DailyFormat.line(DayEvent(System.currentTimeMillis(), "hs_state", JSONObject().put("state", it).toString())) } ?: ""))
        }
    }

    fun answerRise(c: Context, tag: String) {
        val r = _ui.value.rise ?: return
        event(c, "tag", JSONObject().put("start", r.start).put("minutes", r.minutes).put("tag", tag))
        _ui.value = _ui.value.copy(rise = null)
    }

    /** The phone asks for the newest data; it is told that we started and how it ended. */
    fun pulled(c: Context, node: String) {
        app = c.applicationContext
        val lock = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wearlab:pull").apply { acquire(3 * 60_000L) }
        scope.launch {
            try {
                PhoneSync.answer(app, node, JSONObject().put("state", "started").put("monitoring", DailyPrefs.enabled(app)))
                val n = runCatching { withTimeout(140_000) { sync(app) } }.onFailure { Log.w(TAG, "pull", it) }.getOrNull()
                PhoneSync.answer(app, node, JSONObject().put("state", if (n == null) "failed" else "done").put("files", n ?: 0))
            } finally { if (lock.isHeld) lock.release() }
        }
    }

    private val syncing = kotlinx.coroutines.sync.Mutex()

    /** Sends finished segments, one transfer at a time; returns how many files the phone confirmed. */
    suspend fun sync(c: Context): Int {
        app = c.applicationContext
        syncing.lock()
        try { return syncNow() } finally { syncing.unlock() }
    }

    private suspend fun syncNow(): Int {
        withContext(scope.coroutineContext.minusKey(Job)) { if (running) { collectBatches(); write(System.currentTimeMillis() / 60_000) }; store().closeSegment() }
        val s = withContext(scope.coroutineContext.minusKey(Job)) { store() }
        return PhoneSync.syncDaily(app, s).also { DailyPrefs.setLastSync(app, System.currentTimeMillis()) }
    }

    // ------------------------------------------------------------------------------------------ tick

    private fun tick() {
        if (ticking?.isActive == true) { again = true; return }
        val lock = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wearlab:daily")
        lock.acquire(4 * 60_000L)
        schedule()
        ticking = scope.launch {
            try {
                collectBatches()
                val plan = DailyPrefs.plan(app)
                val cal = Calendar.getInstance(); val minute = cal[Calendar.HOUR_OF_DAY] * 60 + cal[Calendar.MINUTE]
                val nowMin = System.currentTimeMillis() / 60_000
                write(nowMin)
                val moving = (1..10).sumOf { _ui.value.today[minute - it]?.steps ?: 0 } > 400
                val bm = app.getSystemService(BatteryManager::class.java)
                val level = DeviceInfo.batteryPercent(app); val rate = if (bm.isCharging) null else Power.rate(IntArray(minute + 1) { _ui.value.today[it]?.battery ?: -1 }, minute)
                val saving = !bm.isCharging && Power.saves(level, rate, minute, plan, _ui.value.saving)
                _ui.value = _ui.value.copy(battery = level, rate = rate, charging = bm.isCharging, saving = saving)
                remind(minute)
                val w = plan.decide(minute, level, bm.isCharging, worn, InspectorRuntime.busy, looking > 0, moving, Workouts.active, saving, windowAt < 0 || nowMin - windowAt >= plan.everyMin(saving) - 1)
                apply(w)
                if (w.heart == DailyPlan.Heart.WINDOW) {
                    windowAt = nowMin
                    delay(plan.windowSec * 1000L)
                    // The screen may have been opened meanwhile; then the sensor stays on.
                    if (looking == 0) stopOptical()
                    write(System.currentTimeMillis() / 60_000)
                }
                checkRise(minute)
                TileUpdate.request(app)
                val since = System.currentTimeMillis() - DailyPrefs.lastSync(app)
                if (since > (if (bm.isCharging) 20 else if ((level ?: 100) < 30) 180 else 60) * 60_000L) withTimeoutOrNull(150_000) { runCatching { sync(app) } }
                store().prune()
            } finally { if (lock.isHeld) lock.release() }
        }
        ticking?.invokeOnCompletion { if (again) { again = false; poke() } }
    }

    private suspend fun apply(w: DailyPlan.Want) {
        if (w.why != lastWhy) {
            lastWhy = w.why
            store().append(DailyFormat.line(DayEvent(System.currentTimeMillis(), "mode", JSONObject().put("heart", w.heart.name.lowercase()).put("why", w.why).toString())))
        }
        val on = buildSet { if (w.heart != DailyPlan.Heart.OFF) add(SensorType.HR_IBI); if (w.eda) add(SensorType.EDA); if (w.skin) add(SensorType.SKIN_TEMP) }
        for ((t, j) in jobs) if (t !in on) j.cancel()
        // Asked at every tick with flush() and still silent for 15 minutes: the connection is gone, start again.
        val now = SystemClock.elapsedRealtime()
        if (jobs[SensorType.HR_IBI]?.isActive == true && now - heartSince > 15 * 60_000L) { Log.w(TAG, "heart sensor silent, restarting"); stopOptical() } // waits until the old listeners are gone
        if (SensorType.HR_IBI in on && jobs[SensorType.HR_IBI]?.isActive != true) heartSince = now
        for (t in on) if (jobs[t]?.isActive != true) jobs[t] = scope.launch {
            try { adapter(t).samples(SensorConfig()).collect { onSample(it) } }
            catch (e: CancellationException) { throw e }
            catch (e: Throwable) { Log.w(TAG, "$t", e); _ui.value = _ui.value.copy(error = "$t: ${e.message}") }
        }
        _ui.value = _ui.value.copy(doing = w.why)
    }

    private fun adapter(t: SensorType): SensorAdapter = InspectorRuntime.adapters(app).first { it.type == t }

    private suspend fun stopOptical() {
        val live = jobs.filterValues { it.isActive }
        live.keys.map { t -> scope.async { adapter(t).flush(4_000) } }.awaitAll()
        delay(300) // delivered samples pass through the collectors
        live.values.forEach { it.cancelAndJoin() }
        jobs.clear()
    }

    private fun onSample(s: SensorSample) {
        val t = s.utcNs / 1_000_000; val v = s.values
        when (s.sensor) {
            SensorType.HR_IBI -> {
                heartSince = SystemClock.elapsedRealtime()
                if (v[4] <= 0) said.merge(v[1].toInt(), 1, Int::plus); if (v[3] == 0.0 && v[1] == 1.0) beatsOk++
                if (v[1] == 1.0 && v[4] <= 0) { agg.hr(t, v[0]); if (v[0] > 0 && t > _ui.value.hrAtMs) _ui.value = _ui.value.copy(hr = v[0].toInt(), hrAtMs = t, error = null) }
                if (v[4] >= 0) agg.beat(t, v[2].toInt(), v[3] == 0.0 && v[1] == 1.0)
            }
            SensorType.EDA -> if (v[1] == 0.0) agg.eda(t, v[0])
            SensorType.SKIN_TEMP -> agg.skin(t, v[0])
            else -> Unit
        }
    }

    // ------------------------------------------------------------------------------------------ platform sensors

    private fun sensors() = app.getSystemService(SensorManager::class.java)
    private var flushed = CompletableDeferred<Unit>()

    private val listener = object : SensorEventListener2 {
        override fun onSensorChanged(e: SensorEvent) {
            val t = Timebase.monoToUtcNs(e.timestamp) / 1_000_000
            when (e.sensor.type) {
                Sensor.TYPE_ACCELEROMETER -> agg.accel(t, e.values[0].toDouble(), e.values[1].toDouble(), e.values[2].toDouble())
                Sensor.TYPE_STEP_COUNTER -> agg.stepTotal(t, e.values[0].toLong())
                Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT -> {
                    val on = e.values[0] > 0.5f; agg.worn(t, on)
                    if (on != worn) { worn = on; _ui.value = _ui.value.copy(worn = on); poke() }
                }
            }
        }
        override fun onAccuracyChanged(s: Sensor, a: Int) = Unit
        override fun onFlushCompleted(s: Sensor) { flushed.complete(Unit) }
    }

    private fun registerPlatform() {
        val sm = sensors()
        // The wake-up variant wakes the CPU before its buffer overflows; the ordinary one would lose the oldest samples.
        fun get(t: Int) = sm.getDefaultSensor(t, true) ?: sm.getDefaultSensor(t)
        get(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(listener, it, 200_000, BATCH_US, handler) }
        get(Sensor.TYPE_STEP_COUNTER)?.let { sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_NORMAL, BATCH_US, handler) }
        get(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT)?.let { sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_NORMAL, 0, handler) }
    }

    private suspend fun collectBatches() {
        flushed = CompletableDeferred()
        if (sensors().flush(listener)) { withTimeoutOrNull(3_000) { flushed.await() }; delay(200) }
        jobs.filterValues { it.isActive }.keys.toList().forEach { adapter(it).flush(4_000) }
    }

    // ------------------------------------------------------------------------------------------ output

    private fun write(beforeMin: Long) {
        val rows = agg.drain(beforeMin, DeviceInfo.batteryPercent(app) ?: -1)
        val beats = agg.drainBeats(all = beforeMin == Long.MAX_VALUE)
        // Why a minute has no heart rate is part of the data: sensor silent, arm moving or poor contact.
        val why = if (said.isEmpty()) "" else DailyFormat.line(DayEvent(System.currentTimeMillis(), "heart_status", JSONObject().put("readings", JSONObject(said.mapKeys { it.key.toString() })).put("beats", beatsOk).toString()))
        said.clear(); beatsOk = 0
        store().append(why + rows.joinToString("") { DailyFormat.line(it) } + beats.joinToString("") { DailyFormat.line(it) })
        agg.steps?.let { DailyPrefs.setSteps(app, it) }
        addToday(rows)
    }

    private fun addToday(rows: List<MinuteRow>) {
        val mid = midnight() / 60_000
        val m = HashMap(_ui.value.today.filterValues { it.min >= mid })
        for (r in rows) if (r.min >= mid) m.merge((r.min - mid).toInt(), r) { a, b -> a.merge(b) }
        _ui.value = _ui.value.copy(today = m, steps = m.values.sumOf { it.steps }, workouts = _ui.value.workouts.takeIf { mid == day }.orEmpty(), rise = _ui.value.rise.takeIf { m.isNotEmpty() })
        day = mid
    }

    private fun restoreToday() { _ui.value = _ui.value.copy(today = emptyMap(), workouts = emptyList()); val s = store().load(midnight()); addToday(s.flatMap { it.minutes }); addWorkouts(s.flatMap { it.events }) }

    private fun addWorkouts(e: List<DayEvent>) { val mid = midnight(); val x = e.filter { it.type == Recorded.TYPE && it.utcMs >= mid }.mapNotNull { Recorded.of(it) }.map { intArrayOf(((it.startMs - mid) / 60_000).toInt(), ((it.endMs - mid) / 60_000).toInt() + 1) }
        if (x.isNotEmpty()) _ui.value = _ui.value.copy(workouts = _ui.value.workouts + x) }

    private fun midnight() = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis

    /** Same rule as on the phone, with the range the phone computed; asks at most twice a day, never at night. */
    private fun checkRise(minute: Int) {
        val s = DailyPrefs.summary(app) ?: return
        if (!s.prompts || minute < 9 * 60 || minute >= 22 * 60) return
        val hr = DoubleArray(Daily.DAY) { _ui.value.today[it]?.hr ?: Double.NaN }; val st = IntArray(Daily.DAY) { _ui.value.today[it]?.steps ?: 0 }
        val r = Daily.unexplainedRises(hr, st, s.wakingBand, com.wearlab.watch.ui.afterWorkouts(_ui.value.workouts), 0, Daily.DAY).lastOrNull { minute - (it.start + it.minutes) < 15 } ?: return
        val day = "%tF".format(java.util.Locale.US, System.currentTimeMillis())
        if (r.start == askedStart || !DailyPrefs.promptAllowed(app, day)) return
        askedStart = r.start
        DailyPrefs.countPrompt(app, day)
        _ui.value = _ui.value.copy(rise = r)
        DailyService.ask(app, r)
    }

    /** Reminders the wearer switched on. Not during a workout, a focus period or a research recording, except medication. */
    private fun remind(minute: Int) {
        val r = DailyPrefs.summary(app)?.reminders ?: return
        val day = "%tF".format(java.util.Locale.US, System.currentTimeMillis()); val quiet = Workouts.active || InspectorRuntime.busy || Focus.now(app) != null
        for ((kind, at) in r.due(minute, DailyPrefs.given(app, day))) if (kind == "med" || !quiet) { DailyPrefs.give(app, day, kind + at); Notices.show(app, kind) }
        if (sitAt > minute) sitAt = -999 // a new day
        if (r.move && !quiet && worn && Reminders.sitting(minute, { m -> _ui.value.today[m]?.takeIf { it.worn }?.steps }, sitAt)) { sitAt = minute; Notices.show(app, "move") }
    }

    // ------------------------------------------------------------------------------------------ alarm

    private fun alarm() = PendingIntent.getBroadcast(app, 7, Intent(app, DailyReceiver::class.java).setAction(ACTION_TICK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun schedule() {
        val am = app.getSystemService(AlarmManager::class.java); val c = Calendar.getInstance(); val minute = c[Calendar.HOUR_OF_DAY] * 60 + c[Calendar.MINUTE]
        // the next tick, or a reminder that comes before it
        val wait = minOf(DailyPrefs.plan(app).tickMin(worn), DailyPrefs.summary(app)?.reminders?.next(minute) ?: 60)
        val at = SystemClock.elapsedRealtime() + wait * 60_000L - if (wait < 5) c[Calendar.SECOND] * 1000L else 0L
        try { am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, alarm()) }
        catch (e: SecurityException) { am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, alarm()) }
    }
}
