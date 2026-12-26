package com.wearlab.common.daily


/** Minute table of [n] whole local days; the last one is today. Index = day * 1440 + minute of the day. */
class DayTable(val n: Int) {
    val hr = DoubleArray(n * Daily.DAY) { Double.NaN }
    val steps = IntArray(n * Daily.DAY)
    val worn = BooleanArray(n * Daily.DAY)
    val angle = DoubleArray(n * Daily.DAY) { Double.NaN }
    val move = DoubleArray(n * Daily.DAY) { Double.NaN }
    val skin = DoubleArray(n * Daily.DAY) { Double.NaN }
    /** Minutes in which the watch recorded anything (worn or not); the rest is a hole in the data. */
    val seen = BooleanArray(n * Daily.DAY)
    /** Battery of the watch in percent, -1 = unknown. */
    val battery = IntArray(n * Daily.DAY) { -1 }
    /** RMSSD of each 5-minute segment, by its start index / 5. */
    val hrv5 = DoubleArray(n * Daily.DAY / 5) { Double.NaN }

    fun set(i: Int, r: MinuteRow) { hr[i] = r.hr; steps[i] = r.steps; worn[i] = r.worn; angle[i] = r.angle; move[i] = r.move; skin[i] = r.skin; seen[i] = true; battery[i] = r.battery }

    /** The first [k] days only: what was known at the end of day k - 1. */
    fun take(k: Int) = DayTable(k).also { o ->
        val e = k * Daily.DAY
        hr.copyInto(o.hr, 0, 0, e); steps.copyInto(o.steps, 0, 0, e); worn.copyInto(o.worn, 0, 0, e); angle.copyInto(o.angle, 0, 0, e); move.copyInto(o.move, 0, 0, e)
        skin.copyInto(o.skin, 0, 0, e); seen.copyInto(o.seen, 0, 0, e); hrv5.copyInto(o.hrv5, 0, 0, e / 5); battery.copyInto(o.battery, 0, 0, e)
    }
}

class Sleep(val start: Int, val end: Int, val asleepMin: Int)
class Workout(val day: Int, val start: Int, val minutes: Int, val run: Boolean, val hr: List<Double>, val zones: IntArray, val load: Double, val rec: Recorded? = null) {
    val kind get() = rec?.kind ?: if (run) "run" else "walk"
    val hrMean = hr.filter { !it.isNaN() }.average()
    val hrMax = hr.filter { !it.isNaN() }.maxOrNull() ?: Double.NaN
}
/** [growing] = a sum that is not finished yet (steps of today): being under the own range says nothing before the day is over. */
class Judged(val value: Double?, val range: Daily.Range, val growing: Boolean = false) { val state = Daily.compare(value, range).let { if (growing && it == Daily.State.BELOW) Daily.State.LEARNING else it } }

/** Everything the phone shows, computed in one pass over the minute table. Same steps as `simulate.analyse` in Python. */
class DailyReport(val t: DayTable, val nowMin: Int, mood: Map<String, List<Double?>> = emptyMap(), hrMax: Double = 190.0, recorded: List<Pair<Int, Recorded>> = emptyList()) {
    val n = t.n
    val today = n - 1
    private val still = Daily.sustainedInactivity(t.angle, t.worn, t.move)
    val asleep = BooleanArray(n * Daily.DAY)
    val sleep: List<Sleep?> = List(n) { d ->
        Daily.sleepPeriod(still, maxOf(0, d * Daily.DAY - 720), d * Daily.DAY + 720)?.let { (a, b) ->
            asleep.fill(true, a, b)
            Sleep(a - d * Daily.DAY, b - d * Daily.DAY, (a until b).count { still[it] })
        }
    }

    private fun day(d: Int) = d * Daily.DAY until (d + 1) * Daily.DAY
    private fun night(d: Int) = sleep[d]?.let { d * Daily.DAY + it.start until d * Daily.DAY + it.end }
    private fun meanOf(r: IntRange, v: DoubleArray, min: Int): Double? { var s = 0.0; var k = 0; for (i in r) if (asleep[i] && !v[i].isNaN()) { s += v[i]; k++ }; return if (k > min) s / k else null }

    val restHr = List(n) { Daily.restingHr(t.hr, still, it * Daily.DAY, (it + 1) * Daily.DAY) }
    val nightHr = List(n) { meanOf(day(it), t.hr, 120) }
    val skin = List(n) { d -> night(d)?.let { meanOf(it, t.skin, 60) } }
    val hrv = List(n) { d -> night(d)?.let { r -> Daily.nightHrv((r.first / 5..r.last / 5).map { t.hrv5[it] }.filter { !it.isNaN() }) } }
    val sleepMin = sleep.map { it?.asleepMin?.toDouble() }
    val active = List(n) { Daily.activeMinutes(t.steps, it * Daily.DAY, (it + 1) * Daily.DAY) }
    /** Share of the elapsed day the watch was worn. */
    val wornShare = List(n) { d -> val e = if (d == today) maxOf(1, nowMin) else Daily.DAY; (0 until e).count { t.worn[d * Daily.DAY + it] }.toDouble() / e }
    /** A day that was mostly not recorded has no step count worth comparing. */
    val steps: List<Double?> = List(n) { d -> if (wornShare[d] < 0.25) null else day(d).sumOf { t.steps[it] }.toDouble() }

    /** Found in the steps, and started by the wearer ([recorded]: minute of the table, workout); what was recorded is not counted a second time. */
    val workouts: List<Workout> = (0 until n).flatMap { d ->
        val rest = restHr[d] ?: Daily.ownRange(restHr).median.takeIf { !it.isNaN() } ?: 55.0; val o = d * Daily.DAY
        fun one(start: Int, end: Int, run: Boolean, rec: Recorded?): Workout { val seg = (start until end).map { t.hr.getOrElse(o + it) { Double.NaN } }; return Workout(d, start, end - start, run, seg, Daily.hrZones(seg, rest, hrMax), Daily.trimp(seg, rest, hrMax), rec) }
        val own = recorded.filter { it.first / Daily.DAY == d }.map { (i, r) -> one(i - o, i - o + maxOf(1, ((r.endMs - r.startMs + 59_999) / 60_000).toInt()), r.kind == "run", r) }
        (own + Daily.bouts(t.steps, o, o + Daily.DAY).filter { b -> own.none { minOf(b.end, it.start + it.minutes) - maxOf(b.start, it.start) > (b.end - b.start) / 2 } }.map { one(it.start, it.end, it.run, null) }).sortedBy { it.start }
    }
    val load = DoubleArray(n).also { l -> workouts.forEach { l[it.day] += it.load } }

    val band = Daily.hourlyBand(t.hr, t.steps, today)
    /** Asleep, or a raised heart rate has a known reason: a recorded workout and the half hour after it. */
    private fun known(r: List<Pair<Int, Recorded>>) = asleep.copyOf().also { a -> for ((i, x) in r) a.fill(true, i.coerceIn(0, a.size), (i + ((x.endMs - x.startMs) / 60_000).toInt() + 31).coerceIn(0, a.size)) }
    val sleepingHours = Daily.sleepingHours(t.hr, t.steps, asleep, today)
    val rises = Daily.unexplainedRises(t.hr, t.steps, Array(24) { h -> if (h in sleepingHours) null else band[h] }, known(recorded), today * Daily.DAY, today * Daily.DAY + Daily.DAY)
    val judged = mapOf("rest_hr" to restHr, "night_hr" to nightHr, "hrv" to hrv, "skin_temp" to skin, "sleep_min" to sleepMin, "steps" to steps)
        .mapValues { (k, v) -> Judged(v.last(), Daily.ownRange(v.dropLast(1)), k == "steps" && nowMin < Daily.DAY) }
    val hrvTrend = Daily.hrvTrend(hrv)
    val sri = if (n < 6) null else Daily.sleepRegularity(asleep, t.worn, maxOf(0, n - 15) * Daily.DAY, today * Daily.DAY)
    val signDays = (20 until n).filter { Daily.severalSigns(nightHr, hrv, skin, it) }

    val together = if (mood.isEmpty()) emptyList() else Daily.associations(
        linkedMapOf("sleep_min" to sleepMin, "hrv" to hrv, "night_hr" to nightHr, "steps_prev" to (listOf(null) + steps.dropLast(1)), "skin_temp" to skin, "bedtime" to sleep.map { it?.start?.toDouble() }), mood,
    )

    /** Hourly distance from the own hourly median; NaN where fewer than 3 minutes were measured (by day the watch samples). */
    val tapestry: Array<DoubleArray> by lazy {
        val med = DoubleArray(24) { h -> Stats.median((0 until maxOf(1, today)).flatMap { d -> (0 until 60).map { t.hr[d * Daily.DAY + h * 60 + it] } }.filter { !it.isNaN() }.toDoubleArray()) }
        Array(n) { d -> DoubleArray(24) { h -> val v = (0 until 60).map { t.hr[d * Daily.DAY + h * 60 + it] }.filter { !it.isNaN() }; if (v.size < 3) Double.NaN else v.average() - med[h] } }
    }
}
