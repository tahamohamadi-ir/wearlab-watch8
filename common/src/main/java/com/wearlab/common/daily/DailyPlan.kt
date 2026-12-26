package com.wearlab.common.daily

/** What the wearer switched on, and how often the optical sensor runs. */
data class DailyPlan(
    val night: Boolean = true,
    val day: Boolean = true,
    val nightStart: Int = 22 * 60,
    val nightEnd: Int = 9 * 60,
    val mode: Mode = Mode.BALANCED,
    val windowSec: Int = 60,
    val lowBattery: Int = 20,
) {
    /** [everyMin] = one daytime measurement of a minute in so many minutes. Nights are measured alike in all modes, or they could not be compared. */
    enum class Mode(val everyMin: Int, val eda: Boolean) { SAVER(30, false), BALANCED(10, true), DETAIL(5, true);
        val key get() = name.lowercase()
        companion object { fun of(s: String?) = entries.firstOrNull { it.key == s } ?: BALANCED } }
    enum class Heart { OFF, WINDOW, CONTINUOUS }
    class Want(val heart: Heart, val eda: Boolean, val skin: Boolean, val why: String)

    fun isNight(minuteOfDay: Int) = if (nightStart > nightEnd) minuteOfDay >= nightStart || minuteOfDay < nightEnd else minuteOfDay in nightStart until nightEnd
    /** [saving]: the battery would not last the night, so the day is measured less. */
    fun everyMin(saving: Boolean) = if (saving) maxOf(30, mode.everyMin) else mode.everyMin
    /** How often the CPU is woken to collect the movement batches. Off the wrist there is nothing to collect. */
    fun tickMin(worn: Boolean) = if (!worn) 30 else minOf(10, mode.everyMin)

    /** Steps and movement always run (they cost almost nothing); this decides about the optical, skin and temperature sensors. [due]: the last daytime window is long enough ago. */
    fun decide(minuteOfDay: Int, battery: Int?, charging: Boolean, worn: Boolean, research: Boolean, looking: Boolean, moving: Boolean = false, workout: Boolean = false, saving: Boolean = false, due: Boolean = true): Want = when {
        research -> Want(Heart.OFF, false, false, "research session has the sensors")
        workout -> Want(Heart.OFF, false, false, "workout has the sensors")
        !worn -> Want(Heart.OFF, false, false, "not worn")
        looking -> Want(Heart.CONTINUOUS, false, false, "screen open")
        !charging && battery != null && battery < lowBattery -> Want(Heart.OFF, false, false, "battery below $lowBattery%")
        moving && day && !saving && mode != Mode.SAVER -> Want(Heart.CONTINUOUS, false, false, "moving")
        isNight(minuteOfDay) -> if (night) Want(Heart.CONTINUOUS, false, true, "night") else Want(Heart.OFF, false, false, "night monitoring off")
        day -> { val why = if (saving) "day, saving for the night" else "day"; if (due) Want(Heart.WINDOW, mode.eda && !saving, false, why) else Want(Heart.OFF, false, false, why) }
        else -> Want(Heart.OFF, false, false, "day monitoring off")
    }
}

/** Battery of the watch: how fast it falls and whether it lasts. Plain arithmetic on what was measured, no model. */
object Power {
    /** Percent per hour over the last [back] minutes without charging, from the level by minute (-1 = unknown). Null under an hour or 2 %. */
    fun rate(level: IntArray, now: Int, back: Int = 360): Double? {
        var first = -1; var last = -1
        for (i in minOf(now, level.size - 1) downTo maxOf(0, now - back)) { val v = level[i]; if (v < 0) continue
            if (last < 0) last = i
            if (first >= 0 && v < level[first]) break // before this it was charging
            first = i }
        if (last < 0 || last - first < 60 || level[first] - level[last] < 2) return null
        return (level[first] - level[last]) * 60.0 / (last - first)
    }

    /** Percent per hour between [from] and [to] in the minutes that [take], charging left out. Null under two hours. */
    fun drain(level: IntArray, from: Int, to: Int, take: (Int) -> Boolean): Double? {
        var min = 0; var lost = 0; var a = -1
        for (i in from..minOf(to, level.size - 1)) { if (level[i] < 0) continue
            // at a steady 100 % it sits on the charger; a long gap may hide a charge
            if (a >= 0 && i - a <= 40 && take(i) && level[i] <= level[a] && !(level[i] == 100 && level[a] == 100)) { min += i - a; lost += level[a] - level[i] }
            a = i }
        return if (min < 120) null else lost * 60.0 / min
    }

    fun hoursLeft(level: Int, rate: Double) = level / rate

    /** Would less than [reserve] % be left when the night ends? [was] keeps the answer from flipping back and forth. */
    fun saves(level: Int?, rate: Double?, minuteOfDay: Int, plan: DailyPlan, was: Boolean, reserve: Int = 10): Boolean {
        if (level == null || rate == null || !plan.night || plan.isNight(minuteOfDay)) return false
        val hours = Math.floorMod(plan.nightEnd - minuteOfDay, 1440) / 60.0
        return level - rate * hours < if (was) reserve + 10 else reserve
    }
}

/** Reminders the wearer switched on; all are off at first. Minutes of the day. */
data class Reminders(val med: List<Int> = emptyList(), val mood: List<Int> = emptyList(), val move: Boolean = false) {
    private val all get() = med.map { "med" to it } + mood.map { "mood" to it }

    /** Those whose time came in the last [late] minutes and that are not in [done] ("med480"). A later one would only confuse. */
    fun due(minute: Int, done: Set<String>, late: Int = 20) = all.filter { minute - it.second in 0..late && it.first + it.second !in done }
    /** Minutes until the next one, if it is today. */
    fun next(minute: Int): Int? = all.map { it.second - minute }.filter { it > 0 }.minOrNull()

    companion object {
        fun moodTimes(n: Int) = when (n) { 1 -> listOf(900); 2 -> listOf(720, 1140); 3 -> listOf(630, 900, 1200); else -> emptyList() }

        /** An hour on the wrist with hardly a step, between 9:00 and 21:00, and at least an hour since the last such reminder. */
        fun sitting(minute: Int, steps: (Int) -> Int?, last: Int): Boolean {
            if (minute !in 10 * 60 until 21 * 60 || minute - last < 60) return false
            var known = 0; var sum = 0
            for (m in minute - 60 until minute) steps(m)?.let { known++; sum += it }
            return known >= 50 && sum < 100
        }
    }
}
