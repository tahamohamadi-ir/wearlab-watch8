package com.wearlab.watch.daily

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.concurrent.futures.await
import androidx.health.services.client.HealthServices
import androidx.health.services.client.PassiveListenerService
import androidx.health.services.client.data.*
import com.wearlab.common.daily.Daily
import com.wearlab.common.daily.DayTotal
import com.wearlab.watch.MainActivity
import com.wearlab.watch.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant

/** Keeps the process alive for all-day monitoring. The work itself is in [DailyEngine]. */
class DailyService : Service() {
    override fun onCreate() {
        super.onCreate()
        val w = DailyPrefs.words(this)
        channel(this, "daily", w("پایش روزانه", "All-day monitoring"), NotificationManager.IMPORTANCE_LOW)
        val n = Notification.Builder(this, "daily").setSmallIcon(R.drawable.ic_wearlab).setContentTitle("WearLab")
            .setContentText(w("پایش روزانه روشن است", "All-day monitoring is on")).setOngoing(true).setContentIntent(open(this, "glance")).build()
        startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH)
        DailyEngine.start(this)
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int { if (!DailyPrefs.enabled(this)) stopSelf(); return START_STICKY }
    override fun onDestroy() { DailyEngine.stop(); super.onDestroy() }
    override fun onBind(i: Intent?): IBinder? = null

    companion object {
        private fun channel(c: Context, id: String, name: String, importance: Int) = c.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(id, name, importance))
        private fun open(c: Context, route: String) = PendingIntent.getActivity(c, route.hashCode(), Intent(c, MainActivity::class.java).putExtra("route", route).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        fun canRun(c: Context) = c.checkSelfPermission(android.Manifest.permission.BODY_SENSORS) == PackageManager.PERMISSION_GRANTED

        fun startIfEnabled(c: Context) {
            if (!DailyPrefs.enabled(c) || !canRun(c)) return
            try { c.startForegroundService(Intent(c, DailyService::class.java)) } catch (e: RuntimeException) { Log.w("WearLabDaily", "service start refused", e) }
            CoroutineScope(Dispatchers.IO).launch { runCatching { PassiveService.register(c) }.onFailure { Log.w("WearLabDaily", "Health Services", it) } }
        }

        fun setEnabled(c: Context, on: Boolean) {
            DailyPrefs.setEnabled(c, on)
            if (on) startIfEnabled(c) else { c.stopService(Intent(c, DailyService::class.java)); CoroutineScope(Dispatchers.IO).launch { runCatching { PassiveService.unregister(c) } } }
        }

        fun ask(c: Context, r: Daily.Rise) {
            val w = DailyPrefs.words(c)
            channel(c, "ask", w("سؤال کوتاه", "Short question"), NotificationManager.IMPORTANCE_DEFAULT)
            val n = Notification.Builder(c, "ask").setSmallIcon(R.drawable.ic_wearlab).setContentTitle(w("چه خبر است؟", "What’s going on?"))
                .setContentText(w("از ${w.clock(r.start)} ضربانتان بدون فعالیت بالاتر از معمول است.", "Since ${w.clock(r.start)} your heart rate is above your usual, without activity."))
                .setAutoCancel(true).setTimeoutAfter(45 * 60_000L).setContentIntent(open(c, "ask")).build()
            c.getSystemService(NotificationManager::class.java).notify(3, n)
        }
    }
}

/** Alarm tick, reboot and app update: all three only make sure monitoring is running. */
class DailyReceiver : BroadcastReceiver() {
    companion object { const val MED_TAKEN = "com.wearlab.watch.MED_TAKEN"; const val MED_LATER = "com.wearlab.watch.MED_LATER"; const val MED_AGAIN = "com.wearlab.watch.MED_AGAIN"; const val FOCUS_END = "com.wearlab.watch.FOCUS_END" }

    override fun onReceive(c: Context, i: Intent) { when (i.action) {
        MED_TAKEN -> { Notices.cancel(c, Notices.MED); DailyEngine.event(c, com.wearlab.common.daily.DayEvent.LOG, org.json.JSONObject().put("kind", "med").apply { /* with several names it is not known which one */ DailyPrefs.summary(c)?.meds?.singleOrNull()?.let { put("name", it) } }) }
        MED_LATER -> { Notices.cancel(c, Notices.MED); Notices.at(c, 10 * 60_000L, MED_AGAIN) }
        MED_AGAIN -> Notices.show(c, "med")
        FOCUS_END -> Focus.ring(c)
        else -> { if (i.action != DailyEngine.ACTION_TICK) Focus.ring(c); tick(c, i) }
    } }

    private fun tick(c: Context, i: Intent) { if (i.action == DailyEngine.ACTION_TICK && DailyEngine.ui.value.on) DailyEngine.poke() else DailyService.startIfEnabled(c) }
}

/** Battery-cheap data from Health Services: heart rate at its own pace, calories, floors, its own step total, asleep/awake. */
class PassiveService : PassiveListenerService() {
    override fun onNewDataPointsReceived(d: DataPointContainer) {
        val boot = Instant.ofEpochMilli(System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime())
        val hr = d.getData(DataType.HEART_RATE_BPM).filter { it.value > 0 }.map { it.getTimeInstant(boot).toEpochMilli() to it.value }
        // a total that arrives after midnight still belongs to the day it was counted in
        fun day(p: IntervalDataPoint<*>) = p.getEndInstant(boot).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
        val totals = listOfNotNull(
            d.getData(DataType.CALORIES_DAILY).lastOrNull()?.let { DayTotal(day(it), "calories", it.value) },
            d.getData(DataType.FLOORS_DAILY).lastOrNull()?.let { DayTotal(day(it), "floors", it.value) },
            d.getData(DataType.STEPS_DAILY).lastOrNull()?.let { DayTotal(day(it), "hs_steps", it.value.toDouble()) },
        )
        DailyEngine.passive(this, hr, totals, null)
    }

    override fun onUserActivityInfoReceived(info: UserActivityInfo) = DailyEngine.passive(this, emptyList(), emptyList(), info.userActivityState.name)

    companion object {
        suspend fun register(c: Context) {
            val pm = HealthServices.getClient(c).passiveMonitoringClient; val cap = pm.getCapabilitiesAsync().await()
            val types = setOf(DataType.HEART_RATE_BPM, DataType.CALORIES_DAILY, DataType.FLOORS_DAILY, DataType.STEPS_DAILY).intersect(cap.supportedDataTypesPassiveMonitoring)
            pm.setPassiveListenerServiceAsync(PassiveService::class.java, PassiveListenerConfig.builder().setDataTypes(types)
                .setShouldUserActivityInfoBeRequested(UserActivityState.USER_ACTIVITY_ASLEEP in cap.supportedUserActivityStates).build()).await()
        }
        suspend fun unregister(c: Context) { HealthServices.getClient(c).passiveMonitoringClient.clearPassiveListenerServiceAsync().await() }
    }
}
