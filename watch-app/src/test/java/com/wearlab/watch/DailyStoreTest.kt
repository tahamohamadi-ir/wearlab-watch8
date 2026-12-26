package com.wearlab.watch

import androidx.test.core.app.ApplicationProvider
import com.wearlab.common.daily.*
import com.wearlab.watch.daily.DailyStore
import com.wearlab.watch.daily.PhoneSummary
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class DailyStoreTest {
    private val c = ApplicationProvider.getApplicationContext<android.content.Context>()
    private var now = 1798012800000L
    private fun store() = DailyStore(c) { now }
    private fun row(k: Long) = DailyFormat.line(MinuteRow(now / 60_000 + k, true, 60.0, 5, 3))

    @Test fun onlyClosedSegmentsAreOfferedAndAckedOnesNotAgain() {
        val s = store(); s.append(row(0)); val d = s.days().single(); assertTrue(s.pending(d).isEmpty())
        s.closeSegment(); val f = s.pending(d).single(); s.markAcked(d, listOf(f.name)); assertTrue(s.pending(d).isEmpty())
        now += 1000; s.append(row(1)); s.closeSegment(); assertEquals(1, s.pending(d).size)
    }

    @Test fun segmentLeftOpenByACrashIsRecovered() {
        val s = store(); s.append(row(0)); s.append("M,123,1")
        val t = store(); val f = t.pending(t.days().single()).single(); val g = f.bufferedReader().useLines { DailyFormat.parse(it) }
        assertEquals(1, g.minutes.size); assertEquals(1, g.badLines); assertEquals(1, t.load(0).size)
    }

    @Test fun nothingUnconfirmedIsEverPruned() {
        val s = store(); s.append(row(0)); s.closeSegment(); val d = s.days().single()
        now += 9 * 86_400_000L; assertEquals(0, s.prune()); assertTrue(d.exists())
        s.markAcked(d, s.closed(d).map { it.name }); assertEquals(1, s.prune()); assertFalse(d.exists())
        s.append(row(0)); s.closeSegment(); s.days().single().let { x -> s.markAcked(x, s.closed(x).map { it.name }) }
        now += 3 * 86_400_000L; assertEquals(0, s.prune()) // confirmed but recent: kept
    }

    @Test fun hoursSleptThroughAreNoGroundForARise() {
        val s = PhoneSummary(JSONObject("""{"band":[[50,60],[50,60],[60,80]],"sleeping_hours":[0,1]}"""))
        assertNotNull(s.band[0]); assertNull(s.wakingBand[0]); assertNull(s.wakingBand[1]); assertEquals(80.0, s.wakingBand[2]!![1], 0.0)
    }

    @Test fun openingTheAppDoesNotBreakTheRunningSession() {
        val st = com.wearlab.watch.storage.SessionStore(c); fun m(id: String) = File(st.dir(id), "manifest.json")
        for (id in listOf("LIVE", "DEAD")) m(id).writeText("""{"status":"RUNNING","streams":{}}""")
        assertEquals(listOf("DEAD"), st.recoverInterrupted("LIVE")); assertTrue("RUNNING" in m("LIVE").readText()); assertTrue("INTERRUPTED" in m("DEAD").readText())
    }

    @Test fun summaryFromThePhoneIsReadAndMissingPartsStayMissing() {
        val s = PhoneSummary(JSONObject("""{"lang":"fa","band":[[50.5,80],null],"plan":{"night":false},"sleep_start":-20,"night_hr":57,"meds":["A"]}"""))
        assertEquals("fa", s.lang); assertEquals(listOf("A"), s.meds); assertEquals(50.5, s.band[0]!![0], 0.0); assertNull(s.band[1]); assertNull(s.band[23]); assertFalse(s.plan.night); assertTrue(s.plan.day)
        assertEquals(-20, s.sleepStart); assertNull(s.hrv); assertNull(s.sleepState)
    }

    @Test fun theLaterChoiceOfTheMeasuringModeCounts() {
        val p = com.wearlab.watch.daily.DailyPrefs
        fun phone(mode: String, at: Long) = p.setSummary(c, """{"goal":8000,"plan":{"night":true,"day":true,"mode":"$mode","mode_at":$at},"remind":{"med":[480],"mood":[900],"move":true}}""")
        assertEquals(DailyPlan.Mode.BALANCED, p.plan(c).mode)
        phone("detail", 100); assertEquals(DailyPlan.Mode.DETAIL, p.plan(c).mode)
        p.setMode(c, DailyPlan.Mode.SAVER, 200); assertEquals(DailyPlan.Mode.SAVER, p.plan(c).mode)
        phone("detail", 300); assertEquals(DailyPlan.Mode.DETAIL, p.plan(c).mode)
        val s = p.summary(c)!!; assertEquals(8000, s.goal); assertEquals(Reminders(listOf(480), listOf(900), true), s.reminders)
        assertEquals(Reminders(), PhoneSummary(JSONObject("{}")).reminders) // a phone of an older version
    }

    @Test fun aReminderIsGivenOnceADay() {
        val p = com.wearlab.watch.daily.DailyPrefs
        p.give(c, "2026-12-26", "med480"); p.give(c, "2026-12-26", "mood900"); assertEquals(setOf("med480", "mood900"), p.given(c, "2026-12-26")); assertTrue(p.given(c, "2026-12-27").isEmpty())
    }

    @Test fun aFocusPeriodSurvivesARestartAndAWrongTapIsNotKept() {
        val f = com.wearlab.watch.daily.Focus; assertNull(f.now(c)); val r = f.start(c, 25); assertEquals(r.endMs, f.now(c)!!.endMs); f.end(c, r.startMs + 20_000); assertNull(f.now(c))
    }
}
