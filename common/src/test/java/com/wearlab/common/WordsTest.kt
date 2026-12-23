package com.wearlab.common

import org.junit.Assert.*
import org.junit.Test
import java.util.TimeZone

class WordsTest {
    private fun j(y: Int, m: Int, d: Int) = Jalali.of(y, m, d).joinToString("/")

    @Test fun jalaliKnownDates() {
        assertEquals("1405/10/2", j(2026, 12, 23)); assertEquals("1403/12/30", j(2025, 3, 20)); assertEquals("1404/1/1", j(2025, 3, 21))
        assertEquals("1399/12/30", j(2021, 3, 20)); assertEquals("1400/1/1", j(2021, 3, 21)); assertEquals("1357/11/22", j(1979, 2, 11)); assertEquals("1403/1/1", j(2024, 3, 20))
    }

    @Test fun textInBothLanguages() {
        val f = Words(true); val e = Words(false)
        assertEquals("۷ ساعت و ۵ دقیقه", f.dur(425)); assertEquals("7 h 5 min", e.dur(425)); assertEquals("۲۳:۳۰", f.clock(-30)); assertEquals("11,240", e.num(11240)); assertEquals("0", e.num(-0.2))
        assertEquals("–", f.num(Double.NaN))
        val t = 1798012800000L // 2026-12-23 08:00 UTC
        assertEquals("چهارشنبه، ۲ دی", f.date(t, TimeZone.getTimeZone("UTC"))); assertEquals("Wednesday, 23 December", e.date(t, TimeZone.getTimeZone("UTC")))
    }
}
