package com.wearlab.common.daily

/** What the wearer switched on, and how often the optical sensor runs. The defaults are provisional until the battery test (M0). */
data class DailyPlan(
    val night: Boolean = true,
    val day: Boolean = true,
    val nightStart: Int = 22 * 60,
    val nightEnd: Int = 9 * 60,
    val dayEveryMin: Int = 10,
    val windowSec: Int = 60,
    val lowBattery: Int = 20,
) {
    enum class Heart { OFF, WINDOW, CONTINUOUS }
    class Want(val heart: Heart, val eda: Boolean, val skin: Boolean, val why: String)

    fun isNight(minuteOfDay: Int) = if (nightStart > nightEnd) minuteOfDay >= nightStart || minuteOfDay < nightEnd else minuteOfDay in nightStart until nightEnd

    /** Steps and movement always run (they cost almost nothing); this decides about the optical, skin and temperature sensors. */
    fun decide(minuteOfDay: Int, battery: Int?, charging: Boolean, worn: Boolean, research: Boolean, looking: Boolean, moving: Boolean = false): Want = when {
        research -> Want(Heart.OFF, false, false, "research session has the sensors")
        !worn -> Want(Heart.OFF, false, false, "not worn")
        looking -> Want(Heart.CONTINUOUS, false, false, "screen open")
        !charging && battery != null && battery < lowBattery -> Want(Heart.OFF, false, false, "battery below $lowBattery%")
        moving && day -> Want(Heart.CONTINUOUS, false, false, "moving")
        isNight(minuteOfDay) -> if (night) Want(Heart.CONTINUOUS, false, true, "night") else Want(Heart.OFF, false, false, "night monitoring off")
        day -> Want(Heart.WINDOW, true, false, "day")
        else -> Want(Heart.OFF, false, false, "day monitoring off")
    }
}
