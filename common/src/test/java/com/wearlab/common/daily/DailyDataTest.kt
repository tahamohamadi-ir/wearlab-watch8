package com.wearlab.common.daily

import org.junit.Assert.*
import org.junit.Test

class DailyDataTest {
    private val t0 = 29_000_000L * 60_000

    @Test fun roundTripAndTornLastLine() {
        val r = MinuteRow(29_000_000, true, 61.5, 55, 12, false, -30.2, 4.1, 0.512, 60, 34.21, 80)
        val text = DailyFormat.header("SM-L330", "0.7.0", 210) + DailyFormat.line(r) + DailyFormat.line(BeatRun(t0, intArrayOf(800, 812))) +
            DailyFormat.line(DayEvent(t0, "mood", """{"focus":7,"note":"a,b"}""")) + DailyFormat.line(DayTotal("2026-12-23", "calories", 1800.5)) + "M,29000001,1,60"
        val s = DailyFormat.parse(text.lineSequence())
        assertEquals(r, s.minutes.single()); assertArrayEquals(intArrayOf(800, 812), s.beats.single().ibi); assertEquals("""{"focus":7,"note":"a,b"}""", s.events.single().json)
        assertEquals(1800.5, s.totals.single().value, 0.0); assertEquals(210, s.tzOffsetMin); assertEquals(1, s.badLines)
    }

    @Test fun lateBatchLandsInItsOwnMinute() {
        val a = MinuteAggregator()
        for (k in 0 until 60) a.hr(t0 + 600_000 + k * 1000, 70.0)
        for (k in 0 until 60) a.hr(t0 + k * 1000, 60.0) // older batch arrives later
        val r = a.drain(t0 / 60_000 + 20)
        assertEquals(listOf(60.0, 70.0), r.map { it.hr }); assertEquals(t0 / 60_000, r[0].min)
        a.hr(t0 + 500, 90.0)
        val m = r[0].merge(a.drain(t0 / 60_000 + 20).single())
        assertEquals((60 * 60 + 90) / 61.0, m.hr, 1e-9); assertEquals(61, m.hrN)
    }

    @Test fun stepsKeepTheirTotalAndLateReadingsAreMarked() {
        val a = MinuteAggregator()
        a.stepTotal(t0, 1000); a.stepTotal(t0 + 60_000, 1110); a.stepTotal(t0 + 40 * 60_000, 2010)
        a.stepTotal(t0 + 41 * 60_000, 5) // reboot: a smaller counter began at 0, so its 5 steps are new ones
        a.stepTotal(t0 + 42 * 60_000, 25)
        val r = a.drain(Long.MAX_VALUE)
        assertEquals(110 + 900 + 5 + 20, r.sumOf { it.steps }); assertTrue(r.filter { it.stepsEst }.all { it.steps <= 90 }); assertFalse(r.first().stepsEst)
    }

    @Test fun wornFollowsTheOffBodySensor() {
        val a = MinuteAggregator()
        a.worn(t0, true); a.worn(t0 + 3 * 60_000, false)
        for (k in 0..5) a.accel(t0 + k * 60_000, 0.0, 0.0, 9.8)
        val r = a.drain(Long.MAX_VALUE)
        assertEquals(listOf(true, true, true, false, false, false), r.map { it.worn }); assertEquals(90.0, r[0].angle, 1e-9)
    }

    @Test fun movementInsideAMinuteIsSeen() {
        val a = MinuteAggregator()
        for (s in 0 until 60) a.accel(t0 + s * 1000, if (s in 20..29) 9.8 else 0.0, 0.0, if (s in 20..29) 0.0 else 9.8)
        val r = a.drain(Long.MAX_VALUE).single()
        assertEquals(90.0, r.angle, 1e-9); assertEquals(90.0, r.move, 1e-9)
        val still = Daily.sustainedInactivity(DoubleArray(20) { 90.0 }, BooleanArray(20) { true }, DoubleArray(20) { if (it == 10) 90.0 else 0.0 })
        assertFalse(still[10]); assertTrue(still[9] && still[11])
    }

    @Test fun rejectedBeatBreaksTheRun() {
        val a = MinuteAggregator(); var t = t0
        for (k in 0 until 10) { t += 800; a.beat(t, 800, k != 5) }
        assertEquals(listOf(5, 4), a.drainBeats(true).map { it.ibi.size })
    }

    @Test fun planProtectsBatteryNightAndResearch() {
        val p = DailyPlan(); fun h(min: Int, b: Int = 80, ch: Boolean = false, w: Boolean = true, r: Boolean = false, l: Boolean = false) = p.decide(min, b, ch, w, r, l).heart
        assertEquals(DailyPlan.Heart.CONTINUOUS, h(23 * 60)); assertEquals(DailyPlan.Heart.CONTINUOUS, h(3 * 60)); assertEquals(DailyPlan.Heart.WINDOW, h(12 * 60))
        assertEquals(DailyPlan.Heart.OFF, h(12 * 60, b = 15)); assertEquals(DailyPlan.Heart.OFF, h(3 * 60, r = true)); assertEquals(DailyPlan.Heart.OFF, h(3 * 60, w = false))
        assertEquals(DailyPlan.Heart.CONTINUOUS, h(12 * 60, l = true))
    }

    @Test fun riseIsFoundWhenTheDayIsSampledOneMinuteInTen() {
        val hr = DoubleArray(1440) { if (it >= 600 && it % 10 == 0) (if (it in 900..930) 100.0 else 70.0) else Double.NaN }
        val band = Array<DoubleArray?>(24) { doubleArrayOf(55.0, 80.0) }; val st = IntArray(1440)
        val r = Daily.unexplainedRises(hr, st, band, BooleanArray(1440), 0, 1440).single()
        assertEquals(900, r.start); assertEquals(31, r.minutes); assertEquals(20.0, r.aboveBpm, 1e-9)
        st[905] = 90; assertTrue(Daily.unexplainedRises(hr, st, band, BooleanArray(1440), 0, 1440).isEmpty())
    }

    @Test fun takenBackEntriesAreLeftOutAndSurviveTheFileFormat() {
        val a = DayEvent(100, "log", """{"kind":"note","text":"a, \\"b\\""}"""); val b = DayEvent(100, "mood", """{"focus":3}""")
        val x = DailyFormat.parse((DailyFormat.header("d", "a", 0) + DailyFormat.line(a.gone(500)) + DailyFormat.line(a) + DailyFormat.line(b)).lineSequence())
        assertEquals(0, x.badLines); assertEquals(3, x.events.size); assertEquals(listOf(b), DayEvent.live(x.events))
    }

    /** Seen on the real watch: the Samsung tracker and Health Services deliver the same readings, also after the minute was written. */
    @Test fun aReadingFromBothSourcesCountsOnce() {
        val a = MinuteAggregator(); val t = 6_000_000L
        for (k in 0 until 10) a.hr(t + k * 1002, 80.0)
        assertEquals(10, a.drain(t / 60_000 + 1).single().hrN)
        for (k in 0 until 12) a.hr(t + k * 1002 + 40, 80.0) // the second source converts the clock slightly differently
        assertEquals(2, a.drain(t / 60_000 + 1).single().hrN); assertTrue(a.drain(Long.MAX_VALUE).isEmpty())
    }

    /** The counter reports only when it changes, so after a restart the first report must be compared with the last known total. */
    @Test fun stepsAcrossARestartAreNotLost() {
        val t = 60_000_000L; val a = MinuteAggregator(); a.stepTotal(t, 500)
        val b = MinuteAggregator(); b.steps = a.steps; b.stepTotal(t + 60_000, 513)
        assertEquals(13, b.drain(Long.MAX_VALUE).sumOf { it.steps })
        val c = MinuteAggregator(); c.steps = a.steps; c.stepTotal(t + 60_000, 12) // rebooted: the counter began at 0
        assertEquals(12, c.drain(Long.MAX_VALUE).sumOf { it.steps })
    }

    @Test fun batteryIsForecastFromWhatWasMeasured() {
        val l = IntArray(1440) { -1 }; for (m in 0..60) l[m] = 40 + m; for (m in 60..360 step 10) l[m] = 100 - (m - 60) / 30 // charged until 1:00, then 2 % an hour
        assertEquals(2.0, Power.rate(l, 360)!!, 0.05); assertNull(Power.rate(l, 100)); assertNull(Power.rate(IntArray(1440) { -1 }, 700))
        assertEquals(2.0, Power.drain(l, 0, 1439) { true }!!, 0.2); assertNull(Power.drain(l, 0, 1439) { it < 100 })
        val p = DailyPlan(); val noon = 12 * 60 // 21 h until the night ends
        assertFalse(Power.saves(90, 3.0, noon, p, false)); assertTrue(Power.saves(60, 3.0, noon, p, false)); assertFalse(Power.saves(60, null, noon, p, false)); assertFalse(Power.saves(5, 3.0, 23 * 60, p, true))
        assertTrue(Power.saves(80, 3.0, noon, p, true)); assertFalse(Power.saves(80, 3.0, noon, p, false)) // no flipping
    }

    @Test fun savingMeasuresTheDayLessAndNeverTheNight() {
        fun w(p: DailyPlan, min: Int, saving: Boolean = false, due: Boolean = true, workout: Boolean = false) = p.decide(min, 60, false, true, false, false, true.and(false), workout, saving, due)
        val b = DailyPlan(); val s = DailyPlan(mode = DailyPlan.Mode.SAVER)
        assertEquals(DailyPlan.Heart.WINDOW, w(b, 720).heart); assertTrue(w(b, 720).eda); assertFalse(w(b, 720, true).eda); assertFalse(w(s, 720).eda)
        assertEquals(DailyPlan.Heart.OFF, w(b, 720, due = false).heart); assertEquals("day", w(b, 720, due = false).why)
        assertEquals(DailyPlan.Heart.OFF, w(b, 720, workout = true).heart)
        for (p in listOf(b, s)) assertEquals(DailyPlan.Heart.CONTINUOUS, w(p, 100, p == b, false).heart)
        assertEquals(listOf(30, 30, 10), listOf(b.everyMin(true), s.everyMin(false), b.everyMin(false))); assertEquals(DailyPlan.Mode.BALANCED, DailyPlan.Mode.of("nonsense"))
    }

    @Test fun remindersComeOnceAndNotLate() {
        val r = Reminders(med = listOf(480), mood = Reminders.moodTimes(2))
        assertEquals(listOf("med" to 480), r.due(485, emptySet())); assertTrue(r.due(485, setOf("med480")).isEmpty()); assertTrue(r.due(520, emptySet()).isEmpty()); assertTrue(r.due(479, emptySet()).isEmpty())
        assertEquals(235, r.next(485)); assertNull(r.next(1200))
        assertTrue(Reminders.sitting(700, { 1 }, -999)); assertFalse(Reminders.sitting(700, { 5 }, -999)); assertFalse(Reminders.sitting(700, { 1 }, 660)); assertFalse(Reminders.sitting(1300, { 1 }, -999))
        assertFalse(Reminders.sitting(700, { if (it < 660) null else 0 }, -999)) // not worn for part of the hour
    }

    @Test fun aRecordedWorkoutSurvivesTheFileAndIsNotCountedTwice() {
        val route = listOf(Fix(0, 35.70001, 51.40002), Fix(6, 35.70051, 51.40002), Fix(13, 35.70101, 51.39951)); val t0 = 1440L * 60_000 * 20000
        val e = Recorded(t0 + 600 * 60_000, t0 + 630 * 60_000, "run", 1790, 5012.4, 310.0, 141.0, 166.0, route).event()
        val x = DailyFormat.parse((DailyFormat.header("d", "a", 0) + DailyFormat.line(e)).lineSequence()); assertEquals(0, x.badLines)
        val r = Recorded.of(x.events.single())!!; assertEquals("run", r.kind); assertEquals(5012.0, r.meters!!, 0.0); assertEquals(357.1, r.pace!!, 0.1)
        assertEquals(3, r.route.size); assertEquals(35.70101, r.route[2].lat, 1e-9); assertEquals(51.39951, r.route[2].lon, 1e-9); assertEquals(55.6, Recorded.metres(r.route[0], r.route[1]), 0.5)
        assertNull(Recorded.of(DayEvent(1, "workout", "{}")))
        val t = DayTable(1); for (m in 602 until 629) t.steps[m] = 160; for (m in 700 until 715) t.steps[m] = 100
        val w = DailyReport(t, 1440, recorded = listOf(600 to r)).workouts; assertEquals(listOf(600, 700), w.map { it.start }); assertEquals(listOf(true, false), w.map { it.rec != null })
        assertEquals(listOf(602, 700), DailyReport(t, 1440).workouts.map { it.start })
    }
}
