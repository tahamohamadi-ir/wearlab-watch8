package com.wearlab.common

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** Persian (Solar Hijri) calendar, arithmetic 33-year cycle: valid 1178-1633 AP, so it needs no locale data on the device. */
object Jalali {
    private val breaks = intArrayOf(-61, 9, 38, 199, 426, 686, 756, 818, 1111, 1181, 1210, 1635, 2060, 2097, 2192, 2262, 2324, 2394, 2456, 3178)

    /** (leap offset, Gregorian year, day in March of Nowruz) of Jalali year [jy]. */
    private fun cal(jy: Int): IntArray {
        val gy = jy + 621; var leapJ = -14; var jp = breaks[0]; var jump = 0
        for (i in 1 until breaks.size) { val jm = breaks[i]; jump = jm - jp; if (jy < jm) break; leapJ += jump / 33 * 8 + jump % 33 / 4; jp = jm }
        var n = jy - jp
        leapJ += n / 33 * 8 + (n % 33 + 3) / 4
        if (jump % 33 == 4 && jump - n == 4) leapJ++
        val leapG = gy / 4 - (gy / 100 + 1) * 3 / 4 - 150
        val march = 20 + leapJ - leapG
        if (jump - n < 6) n = n - jump + (jump + 4) / 33 * 33
        var leap = ((n + 1) % 33 - 1) % 4
        if (leap == -1) leap = 4
        return intArrayOf(leap, gy, march)
    }

    private fun jdn(y: Int, m: Int, d: Int): Int {
        val x = (y + (m - 8) / 6 + 100100) * 1461 / 4 + (153 * ((m + 9) % 12) + 2) / 5 + d - 34840408
        return x - (y + 100100 + (m - 8) / 6) / 100 * 3 / 4 + 752
    }

    /** (year, month 1-12, day) for a Gregorian date with month 1-12. */
    fun of(gy: Int, gm: Int, gd: Int): IntArray {
        var jy = gy - 621; val r = cal(jy); val j = jdn(gy, gm, gd); var k = j - jdn(gy, 3, r[2])
        if (k >= 0) { if (k <= 185) return intArrayOf(jy, 1 + k / 31, k % 31 + 1); k -= 186 } else { jy--; k += 179; if (r[0] == 1) k++ }
        return intArrayOf(jy, 7 + k / 30, k % 30 + 1)
    }
}

/** Both languages side by side at the call site: `w("خواب", "Sleep")`; numbers, clock times and dates follow the language. */
class Words(val fa: Boolean) {
    operator fun invoke(f: String, e: String) = if (fa) f else e

    fun digits(s: String) = if (!fa) s else buildString { for (c in s) append(when (c) { in '0'..'9' -> '۰' + (c - '0'); '.' -> '٫'; ',' -> '٬'; '-' -> '−'; else -> c }) }
    fun num(v: Double, d: Int = 0) = if (v.isNaN()) "–" else digits(String.format(Locale.US, "%,.${d}f", v).let { if (it.trimStart('-').all { c -> c == '0' || c == '.' }) it.trimStart('-') else it })
    fun num(v: Int) = num(v.toDouble())
    fun two(v: Int) = digits(String.format(Locale.US, "%02d", v))

    /** [min] = minutes from midnight, may be negative or beyond a day. */
    fun clock(min: Int): String { val m = Math.floorMod(min, 1440); return two(m / 60) + ":" + two(m % 60) }
    fun dur(min: Int): String {
        val h = min / 60; val m = min % 60
        return if (h == 0) invoke("${num(m)} دقیقه", "$m min") else if (m == 0) invoke("${num(h)} ساعت", "$h h") else invoke("${num(h)} ساعت و ${num(m)} دقیقه", "$h h $m min")
    }

    private fun c(utcMs: Long, tz: TimeZone) = Calendar.getInstance(tz, Locale.US).apply { timeInMillis = utcMs }
    private fun dayMonth(k: Calendar, short: Boolean): String {
        if (!fa) return "${k[Calendar.DAY_OF_MONTH]} ${EN_M[k[Calendar.MONTH]].let { if (short) it.take(3) else it }}"
        val j = Jalali.of(k[Calendar.YEAR], k[Calendar.MONTH] + 1, k[Calendar.DAY_OF_MONTH]); return "${num(j[2])} ${FA_M[j[1] - 1]}"
    }
    fun short(utcMs: Long, tz: TimeZone = TimeZone.getDefault()) = dayMonth(c(utcMs, tz), true)
    fun weekday(utcMs: Long, tz: TimeZone = TimeZone.getDefault()) = c(utcMs, tz)[Calendar.DAY_OF_WEEK].let { if (fa) FA_D[it - 1] else EN_D[it - 1] }
    fun date(utcMs: Long, tz: TimeZone = TimeZone.getDefault()) = weekday(utcMs, tz) + invoke("، ", ", ") + dayMonth(c(utcMs, tz), false)

    private companion object {
        val FA_M = listOf("فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور", "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند")
        val EN_M = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")
        val FA_D = listOf("یکشنبه", "دوشنبه", "سه‌شنبه", "چهارشنبه", "پنجشنبه", "جمعه", "شنبه")
        val EN_D = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")
    }
}
