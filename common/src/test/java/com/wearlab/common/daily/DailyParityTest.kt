package com.wearlab.common.daily

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.zip.GZIPInputStream

/** The phone must show what the Python reference computes: same 57 simulated days, every published number compared. */
class DailyParityTest {
    private val exp = JSONObject(javaClass.getResource("/expected.json")!!.readText())
    private val seg = GZIPInputStream(File(System.getProperty("demo")!!).inputStream()).bufferedReader().useLines { DailyFormat.parse(it) }
    private val rep = run {
        val n = (seg.minutes.last().min / 1440).toInt() + 1
        val t = DayTable(n)
        seg.minutes.forEach { t.set(it.min.toInt(), it) }
        for ((b, g) in seg.beats.groupBy { (it.start / 300_000).toInt() }) Daily.rmssd(g.map { it.ibi })?.let { t.hrv5[b] = it }
        val mood = listOf("focus", "stress", "mood", "fatigue").associateWith { k -> seg.events.map { JSONObject(it.json).getDouble(k) as Double? } }
        DailyReport(t, 18 * 60 + 40, mood)
    }

    private fun near(e: JSONArray, a: List<Double?>, tol: Double, what: String) {
        assertEquals(what, e.length(), a.size)
        for (i in a.indices) if (e.isNull(i)) assertNull("$what[$i]", a[i]) else assertEquals("$what[$i]", e.getDouble(i), a[i]!!, tol)
    }

    @Test fun segmentIsReadCompletely() { assertEquals(0, seg.badLines); assertEquals(56 * 1440 + 1120, seg.minutes.size); assertEquals(57, seg.events.size) }

    @Test fun sleepWindows() {
        val s = exp.getJSONArray("sleep")
        for (d in 0 until s.length()) if (s.isNull(d)) assertNull(rep.sleep[d]) else s.getJSONObject(d).let {
            assertEquals(it.getInt("start"), rep.sleep[d]!!.start); assertEquals(it.getInt("end"), rep.sleep[d]!!.end); assertEquals(it.getInt("minutes"), rep.sleep[d]!!.asleepMin)
        }
        assertEquals(exp.getDouble("sri"), rep.sri!!, 0.051)
    }

    @Test fun dailyMetrics() {
        val m = exp.getJSONObject("metrics")
        for ((k, v) in mapOf("rest_hr" to rep.restHr, "night_hr" to rep.nightHr, "hrv" to rep.hrv, "skin_temp" to rep.skin, "sleep_min" to rep.sleepMin, "steps" to rep.steps)) near(m.getJSONArray(k), v, 0.051, k)
    }

    @Test fun ownRanges() {
        val j = exp.getJSONObject("judged")
        for (k in j.keys()) { val e = j.getJSONObject(k); val a = rep.judged.getValue(k)
            assertEquals(k, e.getString("state"), a.state.name.lowercase()); assertEquals(e.getDouble("range_lo"), a.range.lo, 0.0051); assertEquals(e.getDouble("range_hi"), a.range.hi, 0.0051) }
        val t = exp.getJSONObject("hrv_trend"); assertEquals(t.getString("state"), rep.hrvTrend.state.name.lowercase()); assertEquals(t.getDouble("week_ms"), rep.hrvTrend.weekMs, 1e-6)
        assertEquals(exp.getJSONArray("several_signs_days").toList(), rep.signDays)
    }

    @Test fun activityAndLoad() {
        val a = exp.getJSONArray("activity")
        for (d in 0 until a.length()) { assertEquals(a.getJSONObject(d).getInt("moderate"), rep.active[d].moderate); assertEquals(a.getJSONObject(d).getInt("vigorous"), rep.active[d].vigorous) }
        near(exp.getJSONArray("load"), rep.load.toList(), 0.051, "load")
        val w = exp.getJSONArray("workouts"); val mine = rep.workouts.takeLast(w.length())
        for (i in mine.indices) w.getJSONObject(i).let {
            assertEquals(it.getInt("day"), mine[i].day); assertEquals(it.getInt("start"), mine[i].start); assertEquals(it.getInt("minutes"), mine[i].minutes)
            assertEquals(it.getString("kind") == "run", mine[i].run); assertEquals(it.getJSONArray("zones").toList(), mine[i].zones.toList()); assertEquals(it.getDouble("hr_max"), mine[i].hrMax, 0.51)
        }
    }

    @Test fun bandRisesAndTapestry() {
        val b = exp.getJSONArray("band")
        for (h in 0 until 24) for (k in 0..1) assertEquals(b.getJSONArray(h).getDouble(k), rep.band[h]!![k], 0.051)
        exp.getJSONArray("sleeping_hours").let { a -> assertEquals(List(a.length()) { a.getInt(it) }, rep.sleepingHours.sorted()); assertTrue(a.length() in 4..9) }
        val r = exp.getJSONArray("rises"); assertEquals(r.length(), rep.rises.size)
        r.getJSONObject(0).let { assertEquals(it.getInt("start"), rep.rises[0].start); assertEquals(it.getInt("minutes"), rep.rises[0].minutes); assertEquals(it.getDouble("above_bpm"), rep.rises[0].aboveBpm, 0.051) }
        val t = exp.getJSONArray("tapestry")
        for (d in 0 until t.length()) near(t.getJSONArray(d), rep.tapestry[rep.n - 42 + d].map { if (it.isNaN()) null else it }, 0.051, "tapestry $d")
    }

    @Test fun whatGoesTogether() {
        val e = exp.getJSONArray("together"); assertEquals(e.length(), rep.together.size)
        for (i in 0 until e.length()) e.getJSONObject(i).let { assertEquals(it.getString("x"), rep.together[i].x); assertEquals(it.getString("y"), rep.together[i].y)
            assertEquals(it.getDouble("rho"), rep.together[i].rho, 1e-9); assertEquals(it.getDouble("p"), rep.together[i].p, 1e-9 + it.getDouble("p") * 1e-6); assertEquals(it.getInt("tested"), rep.together[i].tested) }
    }

    @Test fun rmssd() { for (k in listOf("clean", "artefacts")) assertEquals(exp.getJSONObject("rmssd").getDouble("rmssd_$k"), Daily.rmssd(listOf(exp.getJSONObject("ibi").getJSONArray(k).map { it as Int }.toIntArray()), 20)!!, 1e-9) }
}
