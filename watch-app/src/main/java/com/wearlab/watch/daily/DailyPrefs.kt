package com.wearlab.watch.daily

import android.content.Context
import com.wearlab.common.Words
import com.wearlab.common.daily.DailyPlan
import com.wearlab.common.daily.Reminders
import org.json.JSONObject
import java.util.Locale

/** What the phone last told the watch: language, plan, the wearer's own range by hour and last night in brief. */
class PhoneSummary(j: JSONObject) {
    val lang: String? = j.optString("lang").ifEmpty { null }
    /** Medication names used before (at most two), for one-tap logging. */
    val meds: List<String> = j.optJSONArray("meds").let { a -> List(a?.length() ?: 0) { a!!.getString(it) } }
    val prompts = j.optBoolean("prompts", true)
    val plan = j.optJSONObject("plan")?.let { DailyPlan(it.optBoolean("night", true), it.optBoolean("day", true), mode = DailyPlan.Mode.of(it.optString("mode"))) } ?: DailyPlan()
    /** When the battery mode was chosen on the phone; a later choice on the watch wins. */
    val modeAt = j.optJSONObject("plan")?.optLong("mode_at") ?: 0L
    /** Daily step goal, 0 = none. */
    val goal = j.optInt("goal")
    private fun times(j: JSONObject, k: String) = j.optJSONObject("remind")?.optJSONArray(k).let { a -> List(a?.length() ?: 0) { a!!.getInt(it) } }
    val reminders = Reminders(times(j, "med"), times(j, "mood"), j.optJSONObject("remind")?.optBoolean("move") ?: false)
    val band: Array<DoubleArray?> = Array(24) { h -> j.optJSONArray("band")?.optJSONArray(h)?.let { doubleArrayOf(it.getDouble(0), it.getDouble(1)) } }
    private val sleeping = j.optJSONArray("sleeping_hours").let { a -> List(a?.length() ?: 0) { a!!.getInt(it) } }
    /** The own range without the hours usually slept through; only this one may call something a rise. */
    val wakingBand: Array<DoubleArray?> = Array(24) { h -> if (h in sleeping) null else band[h] }
    /** Local date the night belongs to, and its values; absent parts stay null. */
    val nightDate: String? = j.optString("night_date").ifEmpty { null }
    private fun i(o: JSONObject, k: String) = if (o.has(k)) o.getInt(k) else null
    val sleepStart = i(j, "sleep_start"); val sleepEnd = i(j, "sleep_end"); val asleepMin = i(j, "asleep_min"); val nightHr = i(j, "night_hr"); val hrv = i(j, "hrv")
    val sleepState: String? = j.optString("sleep_state").ifEmpty { null }
}

object DailyPrefs {
    private fun p(c: Context) = c.applicationContext.getSharedPreferences("daily", Context.MODE_PRIVATE)
    fun enabled(c: Context) = p(c).getBoolean("on", false)
    fun setEnabled(c: Context, on: Boolean) = p(c).edit().putBoolean("on", on).apply()
    fun summary(c: Context): PhoneSummary? = p(c).getString("summary", null)?.let { runCatching { PhoneSummary(JSONObject(it)) }.getOrNull() }
    fun setSummary(c: Context, json: String) = p(c).edit().putString("summary", json).apply()
    fun lastSync(c: Context) = p(c).getLong("sync", 0)
    fun setLastSync(c: Context, t: Long) = p(c).edit().putLong("sync", t).apply()
    /** The last step counter reading, unless monitoring paused for over half an hour: those steps have no known time. */
    fun steps(c: Context): Pair<Long, Long>? = p(c).let { if (System.currentTimeMillis() - it.getLong("steps_saved", 0) in 0..30 * 60_000L) it.getLong("steps_at", 0) to it.getLong("steps_total", 0) else null }
    fun setSteps(c: Context, s: Pair<Long, Long>) = p(c).edit().putLong("steps_at", s.first).putLong("steps_total", s.second).putLong("steps_saved", System.currentTimeMillis()).apply()
    fun words(c: Context) = Words((summary(c)?.lang ?: Locale.getDefault().language) == "fa")

    /** The plan of the phone with the battery mode chosen last, wherever that was. */
    fun plan(c: Context): DailyPlan { val s = summary(c); val own = p(c).getLong("mode_at", 0); return (s?.plan ?: DailyPlan()).let { if (own > (s?.modeAt ?: 0)) it.copy(mode = DailyPlan.Mode.of(p(c).getString("mode", null))) else it } }
    fun setMode(c: Context, m: DailyPlan.Mode, at: Long) = p(c).edit().putString("mode", m.key).putLong("mode_at", at).apply()

    fun focus(c: Context): Pair<Long, Int>? = p(c).getLong("focus_at", 0).let { if (it == 0L) null else it to p(c).getInt("focus_min", 25) }
    fun setFocus(c: Context, f: Pair<Long, Int>?) = p(c).edit().putLong("focus_at", f?.first ?: 0).putInt("focus_min", f?.second ?: 0).apply()

    /** Reminders already given on [date], e.g. "med480"; empty on a new day. */
    fun given(c: Context, date: String): Set<String> = if (p(c).getString("given_day", "") == date) p(c).getStringSet("given", emptySet())!!.toSet() else emptySet()
    fun give(c: Context, date: String, k: String) { val s = given(c, date) + k; p(c).edit().putString("given_day", date).putStringSet("given", s).apply() }

    /** At most two questions a day; the count restarts with the date. */
    fun promptAllowed(c: Context, date: String): Boolean = p(c).getString("prompt_day", "") != date || p(c).getInt("prompt_n", 0) < 2
    fun countPrompt(c: Context, date: String) { val n = if (p(c).getString("prompt_day", "") == date) p(c).getInt("prompt_n", 0) else 0; p(c).edit().putString("prompt_day", date).putInt("prompt_n", n + 1).apply() }
}
