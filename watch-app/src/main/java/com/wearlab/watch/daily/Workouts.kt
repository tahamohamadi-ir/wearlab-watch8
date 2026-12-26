package com.wearlab.watch.daily

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.concurrent.futures.await
import androidx.health.services.client.ExerciseUpdateCallback
import androidx.health.services.client.HealthServices
import androidx.health.services.client.data.*
import com.wearlab.common.daily.Fix
import com.wearlab.common.daily.Recorded
import com.wearlab.watch.InspectorRuntime
import com.wearlab.watch.R
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.File
import java.time.Instant

enum class Phase { IDLE, STARTING, ON, PAUSED, SAVING, DONE, FAILED }

data class WorkoutUi(
    val phase: Phase = Phase.IDLE, val kind: String = "walk", val startMs: Long = 0, val activeMs: Long = 0, /** Moment [activeMs] was true. */ val asOfMs: Long = 0,
    val hr: Int? = null, val meters: Double? = null, val kcal: Double? = null, /** Null = no location wanted; false = still searching. */ val gps: Boolean? = null,
    /** Null after [Phase.DONE] = too short to keep. */ val result: Recorded? = null, /** Another app is recording a workout. */ val other: Boolean = false,
) {
    val running get() = phase == Phase.STARTING || phase == Phase.ON || phase == Phase.PAUSED || phase == Phase.SAVING
    fun activeSec(nowMs: Long) = ((activeMs + if (phase == Phase.ON) maxOf(0, nowMs - asOfMs) else 0) / 1000).toInt()
}

/**
 * Workouts through Health Services, which keeps measuring when this app is closed. What has been collected is saved every half minute;
 * after a crash the workout is taken up again, or closed with what was saved. All state lives on the main thread.
 */
object Workouts {
    private const val TAG = "WearLabWorkout"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + CoroutineExceptionHandler { _, e -> Log.e(TAG, "workout", e) })
    private val _ui = MutableStateFlow(WorkoutUi())
    val ui: StateFlow<WorkoutUi> = _ui
    val active get() = _ui.value.running

    private lateinit var app: Context
    private val route = ArrayList<Fix>()
    private var hrSum = 0.0; private var hrN = 0; private var hrMax = 0.0
    private var savedAt = 0L; private var ended = CompletableDeferred<Unit>()
    private var service: Service? = null
    private fun client() = HealthServices.getClient(app).exerciseClient
    private fun file() = File(app.filesDir, "workout.json")

    fun type(kind: String) = when (kind) { "walk" -> ExerciseType.WALKING; "run" -> ExerciseType.RUNNING; "bike" -> ExerciseType.BIKING; "strength" -> ExerciseType.STRENGTH_TRAINING; else -> ExerciseType.WORKOUT }
    fun located(c: Context, kind: String) = Recorded.outdoor(kind) && c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** From the screen. The service keeps the process alive and does the start. */
    fun start(c: Context, kind: String) { app = c.applicationContext; if (active) return
        reset(); _ui.value = WorkoutUi(Phase.STARTING, kind, System.currentTimeMillis(), gps = if (located(app, kind)) false else null)
        try { app.startForegroundService(Intent(app, WorkoutService::class.java).putExtra("kind", kind)) } catch (e: RuntimeException) { Log.w(TAG, "service", e); _ui.value = _ui.value.copy(phase = Phase.FAILED) } }

    private fun reset() { route.clear(); hrSum = 0.0; hrN = 0; hrMax = 0.0; savedAt = 0; ended = CompletableDeferred() }
    fun done() { if (!active) _ui.value = WorkoutUi() }

    /** Something was left over from a crash or reboot. */
    fun recover(c: Context) { app = c.applicationContext; if (!active && file().exists()) runCatching { app.startForegroundService(Intent(app, WorkoutService::class.java)) }.onFailure { Log.w(TAG, "recover", it) } }

    internal fun run(s: Service, kind: String?) { service = s; app = s.applicationContext; scope.launch {
        try {
            if (kind == null) { if (_ui.value.phase == Phase.ON || _ui.value.phase == Phase.PAUSED) return@launch; resume() } else begin(kind)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w(TAG, "start", e); runCatching { client().clearUpdateCallbackAsync(callback).await() }; _ui.value = _ui.value.copy(phase = Phase.FAILED); leave() }
    } }

    private suspend fun begin(kind: String) {
        if (InspectorRuntime.busy || client().getCurrentExerciseInfoAsync().await().exerciseTrackedStatus == ExerciseTrackedStatus.OTHER_APP_IN_PROGRESS) { _ui.value = _ui.value.copy(phase = Phase.FAILED, other = true); leave(); return }
        DailyEngine.release() // the optical sensor belongs to the workout now
        val gps = located(app, kind); val can = client().getCapabilitiesAsync().await().typeToCapabilities[type(kind)]?.supportedDataTypes ?: error("not supported on this watch")
        val want = setOf<DataType<*, *>>(DataType.HEART_RATE_BPM, DataType.CALORIES_TOTAL, DataType.DISTANCE_TOTAL) + if (gps) setOf(DataType.LOCATION) else emptySet()
        client().setUpdateCallback(callback)
        client().startExerciseAsync(ExerciseConfig.builder(type(kind)).setDataTypes(want.filter { it in can }.toSet()).setIsGpsEnabled(gps && DataType.LOCATION in can).setIsAutoPauseAndResumeEnabled(false).build()).await()
        val t = System.currentTimeMillis(); _ui.value = _ui.value.copy(phase = Phase.ON, startMs = t, asOfMs = t, gps = if (gps) false else null); save(t); Notices.buzz(app, 120)
    }

    private suspend fun resume() {
        val j = runCatching { JSONObject(file().readText()) }.getOrNull() ?: run { file().delete(); leave(); return }
        reset(); route += Recorded.unpack(j.optString("route")); hrSum = j.optDouble("hr_sum", 0.0); hrN = j.optInt("hr_n"); hrMax = j.optDouble("hr_max", 0.0); val t = j.getLong("saved")
        _ui.value = WorkoutUi(Phase.PAUSED, j.getString("kind"), j.getLong("start"), j.getLong("active"), t, null, j.optDouble("m").takeIf { !it.isNaN() }, j.optDouble("kcal").takeIf { !it.isNaN() }, if (located(app, j.getString("kind"))) route.isNotEmpty() else null)
        if (client().getCurrentExerciseInfoAsync().await().exerciseTrackedStatus == ExerciseTrackedStatus.OWNED_EXERCISE_IN_PROGRESS) client().setUpdateCallback(callback) // the next update brings the present state
        else finish(t)
    }

    fun pause() { if (_ui.value.phase == Phase.ON) scope.launch { runCatching { client().pauseExerciseAsync().await() }.onFailure { Log.w(TAG, "pause", it) } } }
    fun resumeNow() { if (_ui.value.phase == Phase.PAUSED) scope.launch { runCatching { client().resumeExerciseAsync().await() }.onFailure { Log.w(TAG, "resume", it) } } }
    fun stop() { if (_ui.value.phase != Phase.ON && _ui.value.phase != Phase.PAUSED) return
        val now = System.currentTimeMillis(); val u = _ui.value; _ui.value = u.copy(phase = Phase.SAVING, activeMs = u.activeSec(now) * 1000L, asOfMs = now)
        scope.launch { runCatching { client().endExerciseAsync().await() }.onFailure { Log.w(TAG, "end", it) }; withTimeoutOrNull(4_000) { ended.await() }; finish(now) } }

    private val callback = object : ExerciseUpdateCallback {
        override fun onRegistered() = Unit
        override fun onRegistrationFailed(throwable: Throwable) { Log.w(TAG, "callback", throwable) }
        override fun onLapSummaryReceived(lapSummary: ExerciseLapSummary) = Unit
        override fun onAvailabilityChanged(dataType: DataType<*, *>, availability: Availability) = Unit
        override fun onExerciseUpdateReceived(update: ExerciseUpdate) { if (active) take(update) }
    }

    private fun take(x: ExerciseUpdate) {
        val boot = Instant.ofEpochMilli(System.currentTimeMillis() - SystemClock.elapsedRealtime()); val m = x.latestMetrics; val u = _ui.value; val state = x.exerciseStateInfo.state
        val hr = m.getData(DataType.HEART_RATE_BPM).filter { it.value > 0 }.map { it.getTimeInstant(boot).toEpochMilli() to it.value }
        for ((_, v) in hr) { hrSum += v; hrN++; hrMax = maxOf(hrMax, v) }
        if (hr.isNotEmpty()) DailyEngine.passive(app, hr, emptyList(), null)
        for (p in m.getData(DataType.LOCATION)) {
            if (((p.accuracy as? LocationAccuracy)?.horizontalPositionErrorMeters ?: 0.0) > 30) continue
            val f = Fix(((p.getTimeInstant(boot).toEpochMilli() - u.startMs) / 1000).toInt(), p.value.latitude, p.value.longitude); val last = route.lastOrNull()
            if (f.t >= 0 && (last == null || f.t - last.t >= 5 && Recorded.metres(last, f) >= 5)) route += f
        }
        val cp = x.activeDurationCheckpoint; val phase = when { u.phase == Phase.SAVING -> Phase.SAVING; state.isPaused -> Phase.PAUSED; state.isEnded || state.isEnding -> u.phase; state == ExerciseState.ACTIVE || state == ExerciseState.USER_RESUMING -> Phase.ON; else -> u.phase }
        _ui.value = u.copy(phase = phase, activeMs = if (cp != null && u.phase != Phase.SAVING) cp.activeDuration.toMillis() else u.activeMs, asOfMs = if (cp != null && u.phase != Phase.SAVING) cp.time.toEpochMilli() else u.asOfMs,
            hr = hr.lastOrNull()?.second?.toInt() ?: u.hr, meters = m.getData(DataType.DISTANCE_TOTAL)?.total ?: u.meters, kcal = m.getData(DataType.CALORIES_TOTAL)?.total ?: u.kcal, gps = u.gps?.let { route.isNotEmpty() })
        val now = System.currentTimeMillis()
        if (state.isEnded) { ended.complete(Unit); if (u.phase != Phase.SAVING) { _ui.value = _ui.value.copy(phase = Phase.SAVING); scope.launch { finish(now) } } } // ended by the system or another app
        else if (now - savedAt > 30_000) save(now)
    }

    private fun save(now: Long) { savedAt = now; val u = _ui.value
        val j = JSONObject().put("kind", u.kind).put("start", u.startMs).put("saved", now).put("active", u.activeSec(now) * 1000L).put("hr_sum", hrSum).put("hr_n", hrN).put("hr_max", hrMax).put("route", Recorded.pack(route)); u.meters?.let { j.put("m", it) }; u.kcal?.let { j.put("kcal", it) }
        runCatching { val t = File(app.filesDir, "workout.tmp"); t.writeText(j.toString()); t.renameTo(file()) }.onFailure { Log.w(TAG, "save", it) } }

    private suspend fun finish(endMs: Long) {
        val u = _ui.value; val sec = u.activeSec(endMs)
        val r = if (sec < 60) null else Recorded(u.startMs, endMs, u.kind, sec, u.meters?.takeIf { it > 0 }, u.kcal?.takeIf { it > 0 }, if (hrN > 0) hrSum / hrN else null, if (hrN > 0) hrMax else null, route.toList())
        if (r != null) DailyEngine.keep(app, r.event())
        file().delete(); runCatching { client().clearUpdateCallbackAsync(callback).await() }
        _ui.value = u.copy(phase = Phase.DONE, result = r); Notices.buzz(app, 200); leave()
    }

    private fun leave() { service?.let { it.stopForeground(Service.STOP_FOREGROUND_REMOVE); it.stopSelf() }; service = null; DailyEngine.poke() }
}

class WorkoutService : Service() {
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        val w = DailyPrefs.words(this); val kind = i?.getStringExtra("kind")
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("workout", w("ورزش", "Workout"), NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "workout").setSmallIcon(R.drawable.ic_wearlab).setContentTitle(w("ورزش در حال ثبت است", "Recording a workout")).setOngoing(true).setCategory(Notification.CATEGORY_WORKOUT).setContentIntent(Notices.open(this, "workout")).build()
        val loc = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED && (kind == null || Recorded.outdoor(kind))
        try { startForeground(4, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH or if (loc) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0) }
        catch (e: RuntimeException) { Log.w("WearLabWorkout", "foreground with location refused", e); startForeground(4, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH) }
        Workouts.run(this, kind); return START_STICKY
    }
    override fun onBind(i: Intent?): IBinder? = null
}
