package com.wearlab.watch.daily

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import com.wearlab.common.daily.DayEvent
import com.wearlab.watch.MainActivity
import com.wearlab.watch.R
import org.json.JSONObject

/** Reminders on the wrist. Each kind is switched on by the wearer, disappears by itself and never counts what was missed. */
object Notices {
    const val MED = 11; const val MOOD = 12; const val MOVE = 13; const val FOCUS = 14

    fun open(c: Context, route: String): PendingIntent = PendingIntent.getActivity(c, route.hashCode(), Intent(c, MainActivity::class.java).putExtra("route", route).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    fun action(c: Context, a: String): PendingIntent = PendingIntent.getBroadcast(c, a.hashCode(), Intent(c, DailyReceiver::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun show(c: Context, kind: String) {
        val w = DailyPrefs.words(c); val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("remind", w("یادآور", "Reminders"), NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) })
        val b = Notification.Builder(c, "remind").setSmallIcon(R.drawable.ic_wearlab).setAutoCancel(true).setCategory(Notification.CATEGORY_REMINDER)
        val id = when (kind) {
            "med" -> { b.setContentTitle(w("وقت دارو", "Medication time")).setContentText(w("اگر خورده‌اید، ثبتش کنید.", "If you have taken it, log it.")).setTimeoutAfter(2 * 3600_000L).setContentIntent(open(c, "log"))
                .addAction(Notification.Action.Builder(null, w("خوردم", "Taken"), action(c, DailyReceiver.MED_TAKEN)).build()).addAction(Notification.Action.Builder(null, w("۱۰ دقیقه بعد", "In 10 min"), action(c, DailyReceiver.MED_LATER)).build()); MED }
            "mood" -> { b.setContentTitle(w("الان چطورید؟", "How are you now?")).setContentText(w("سه سؤال، حدود ده ثانیه", "Three questions, about ten seconds")).setTimeoutAfter(45 * 60_000L).setContentIntent(open(c, "mood")); MOOD }
            "move" -> { b.setContentTitle(w("کمی راه بروید؟", "A short walk?")).setContentText(w("یک ساعت است تقریباً قدمی برنداشته‌اید.", "Hardly a step in the past hour.")).setTimeoutAfter(20 * 60_000L).setContentIntent(open(c, "glance")); MOVE }
            else -> { b.setContentTitle(w("زمان تمرکز تمام شد", "Focus time is over")).setContentText(w("ثبت شد. کمی استراحت کنید.", "Saved. Take a short break.")).setTimeoutAfter(10 * 60_000L).setContentIntent(open(c, "focus")); FOCUS }
        }
        nm.notify(id, b.build())
    }

    fun cancel(c: Context, id: Int) = c.getSystemService(NotificationManager::class.java).cancel(id)
    fun buzz(c: Context, ms: Long = 60) { runCatching { c.getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)) } }

    fun at(c: Context, inMs: Long, a: String) = c.getSystemService(AlarmManager::class.java).let { am ->
        val t = SystemClock.elapsedRealtime() + inMs
        try { am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, t, action(c, a)) } catch (e: SecurityException) { am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, t, action(c, a)) }
    }
}

/** A focus period: only its start and length are stored, so it survives the app being closed; an alarm ends it. */
object Focus {
    const val TYPE = "focus"
    class Run(val startMs: Long, val minutes: Int) { val endMs get() = startMs + minutes * 60_000L }

    fun now(c: Context): Run? = DailyPrefs.focus(c)?.let { Run(it.first, it.second) }
    fun start(c: Context, minutes: Int): Run { val r = Run(System.currentTimeMillis(), minutes); DailyPrefs.setFocus(c, r.startMs to minutes); Notices.at(c, minutes * 60_000L, DailyReceiver.FOCUS_END); return r }

    /** Ends the period, early or on time. Under a minute was a wrong tap and is not kept. */
    fun end(c: Context, nowMs: Long = System.currentTimeMillis()) {
        val r = now(c) ?: return; DailyPrefs.setFocus(c, null)
        c.getSystemService(AlarmManager::class.java).cancel(Notices.action(c, DailyReceiver.FOCUS_END))
        val sec = ((minOf(nowMs, r.endMs) - r.startMs) / 1000).toInt()
        if (sec >= 60) DailyEngine.keep(c, DayEvent(r.startMs, TYPE, JSONObject().put("minutes", sec / 60).put("planned", r.minutes).toString()))
    }

    /** The alarm rang, or was lost in a reboot. */
    fun ring(c: Context) { val r = now(c) ?: return; val left = r.endMs - System.currentTimeMillis(); if (left > 2_000) Notices.at(c, left, DailyReceiver.FOCUS_END) else { end(c); Notices.show(c, TYPE) } }
}
