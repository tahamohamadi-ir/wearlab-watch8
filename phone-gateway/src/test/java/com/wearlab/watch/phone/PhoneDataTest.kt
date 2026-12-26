package com.wearlab.watch.phone

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.wearlab.common.daily.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PhoneDataTest {
    private val c = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun db() = Room.inMemoryDatabaseBuilder(c, Db::class.java).allowMainThreadQueries().build()
    private fun seg(m: List<MinuteRow>, b: List<BeatRun> = emptyList(), e: List<DayEvent> = emptyList()) = Segment("x", "1", 0, m, b, e, emptyList(), 0)
    private fun tmp() = File.createTempFile("wearlab", "").let { it.delete(); it.mkdirs(); it }

    @Test fun importingTwiceCountsOnceAndPartialRowsAdd() {
        val db = db(); val i = Importer(db)
        val a = seg(listOf(MinuteRow(100, true, 60.0, 10, 5)))
        assertTrue(i.import("d/a", a)); assertFalse(i.import("d/a", a)); assertTrue(i.import("d/b", seg(listOf(MinuteRow(100, true, 90.0, 20, 7)))))
        val r = db.dao().minutes(0, 200).single(); assertEquals(12, r.steps); assertEquals(80.0, r.hr!!, 1e-9); assertNull(r.skin)
    }

    @Test fun hrvSegmentSplitBetweenTwoTransfersIsJoined() {
        val db = db(); val i = Importer(db); val x = IntArray(270) { 1000 + if (it % 2 == 0) 20 else -20 }
        i.import("d/a", seg(emptyList(), listOf(BeatRun(0, x.copyOfRange(0, 90))))); assertTrue(db.dao().hrv5(0, 9).isEmpty()) // 90 beats: too few
        i.import("d/b", seg(emptyList(), listOf(BeatRun(90_000, x.copyOfRange(90, 200)), BeatRun(200_000, x.copyOfRange(200, 270)))))
        assertEquals(40.0, db.dao().hrv5(0, 9).single().rmssd, 1e-6)
    }

    @Test fun daysFollowTheLocalClockAndOldDaysAreLeftOut() {
        val db = db(); val tz = TimeZone.getTimeZone("Asia/Tehran"); val old = TimeZone.getDefault(); TimeZone.setDefault(tz)
        try {
            val now = 1798012800000L // 23 Dec 2026, 11:30 in Tehran
            val ds = Repo.dayStarts(now, 3, tz); assertEquals(now - 11 * 3600_000 - 30 * 60_000, ds[2]); assertEquals(86_400_000, ds[3] - ds[2])
            Importer(db).import("d/a", seg(listOf(MinuteRow(ds[1] / 60_000 + 5, true, 61.0, 1), MinuteRow(ds[2] / 60_000, true, 62.0, 1, 40)), e = listOf(DayEvent(ds[2] + 60_000, "mood", """{"focus":8}"""), DayEvent(ds[2] + 120_000, "tag", """{"start":3,"tag":"coffee"}"""))))
            val d = Repo.load(db.dao(), now, 0)
            assertEquals(2, d.n); assertEquals(1, d.r.nowMin); assertEquals(61.0, d.r.t.hr[5], 0.0); assertEquals(62.0, d.r.t.hr[1440], 0.0); assertEquals(8.0, d.mood["focus"]!![1]!!, 0.0); assertEquals("coffee", d.ofDay.single { it.e.type == "tag" }.j.getString("tag"))
            assertNull(d.r.nightHr[1]); assertEquals(Daily.State.MISSING, d.r.judged.getValue("hrv").state)
        } finally { TimeZone.setDefault(old) }
    }

    @Test fun whatHasNotArrivedIsNotCalledNotWorn() {
        val old = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tehran"))
        try {
            val now = 1798012800000L; val m = Repo.dayStarts(now, 1)[0] / 60_000; val db = db() // 11:30; the last transfer ended at 10:00
            Importer(db).import("d/a", seg((0L until 600).filter { it !in 200..259 }.map { MinuteRow(m + it, it !in 400..459, 60.0, 1) }))
            val d = Repo.load(db.dao(), now, 0); assertTrue(d.hasToday); assertEquals(600, d.r.nowMin)
            assertEquals(listOf(listOf(200, 260, 1), listOf(400, 460, 0)), d.unworn(0).map { it.toList() }); assertEquals(0.8, d.r.wornShare[0], 1e-9)
        } finally { TimeZone.setDefault(old) }
    }

    private fun <T> tehran(f: () -> T): T { val old = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tehran")); try { return f() } finally { TimeZone.setDefault(old) } }

    @Test fun entriesAreAddedCorrectedAndErased() = tehran {
        val now = 1798012800000L; val db = db(); val i = Importer(db); val root = tmp(); val m = now / 60_000
        i.import("daily_x/a", seg(listOf(MinuteRow(m - 30, true, 60.0, 1, battery = 71)), e = listOf(DayEvent(now - 60_000, "log", """{"kind":"caffeine"}"""))))
        fun load(): Data { i.importAll(root); return Repo.load(db.dao(), now, 0) }
        assertEquals(1, load().ofDay.size); assertEquals((m - 30) * 60_000 to 71, load().battery)
        val note = DayEvent(now - 120_000, "log", """{"kind":"note","text":"secret, words"}""")
        Repo.write(root, db.dao(), emptyList(), note); assertEquals("secret, words", load().ofDay[0].j.getString("text"))
        // corrected in place: the same moment must not hide the new version
        Repo.write(root, db.dao(), listOf(load().ofDay[0].e), note.copy(json = """{"kind":"note","text":"better"}"""))
        assertEquals(listOf("better", ""), load().ofDay.map { it.j.optString("text") })
        assertFalse(root.walkTopDown().filter { it.isFile }.any { "secret" in it.readText() })
        // from the watch and from the phone: both go, and stay gone when the database is rebuilt from the files
        Repo.write(root, db.dao(), load().ofDay.map { it.e }, null); assertTrue(load().ofDay.isEmpty())
        val again = db(); Importer(again).import("daily_x/a", seg(listOf(MinuteRow(m - 30, true, 60.0, 1)), e = listOf(DayEvent(now - 60_000, "log", """{"kind":"caffeine"}""")))); Importer(again).importAll(root)
        assertTrue(Repo.load(again.dao(), now, 0).ofDay.isEmpty())
    }

    @Test fun phoneEntriesDoNotCountAsNewsFromTheWatch() = tehran {
        val db = db(); val root = tmp(); Repo.write(root, db.dao(), emptyList(), DayEvent(1798012800000L - 5, "log", """{"kind":"note"}""")); Importer(db).importAll(root)
        val d = Repo.load(db.dao(), 1798012800000L, 0); assertEquals(1, d.ofDay.size); assertNull(d.lastImport); assertNull(d.battery)
    }

    @Test fun anEarlierDayIsJudgedWithWhatWasKnownThen() = tehran {
        val f = Repo.demo(c, 0, ShotsTest.NOW); val x = f.asOf(40)
        assertTrue(x.past); assertEquals(40, x.today); assertEquals(Daily.DAY, x.r.nowMin); assertEquals(f.dayStart[40], x.dayStart[x.today])
        assertEquals(f.r.sleepMin[40], x.r.judged.getValue("sleep_min").value); assertEquals(f.r.nightHr.subList(0, 41), x.r.nightHr); assertEquals(f.r.steps[40], x.r.steps[40])
        val r = Daily.ownRange(f.r.nightHr.subList(0, 40)); assertEquals(r.lo, x.r.judged.getValue("night_hr").range.lo, 0.0)
        assertTrue(x.ofDay.isNotEmpty() && x.ofDay.all { it.day == 40 }); assertSame(x, f.asOf(40)); assertSame(f, f.asOf(f.today)); assertNull(x.calories)
        assertEquals(Daily.State.LEARNING, f.asOf(5).r.judged.getValue("night_hr").state)
    }

    @Test fun medicationNamesReachTheWatchLatestFirst() = tehran {
        val now = 1798012800000L; val db = db(); fun e(ago: Long, n: String) = DayEvent(now - ago * 60_000, "log", """{"kind":"med","name":"$n"}""")
        Importer(db).import("daily_x/a", seg(listOf(MinuteRow(now / 60_000 - 1, true)), e = listOf(e(50, "A"), e(40, "B"), e(30, "A"), e(20, "C"), e(10, ""))))
        val a = Repo.summary(Repo.load(db.dao(), now, 0), Settings()).getJSONArray("meds"); assertEquals("""["C","A"]""", a.toString())
    }

    @Test fun timeIsReadInBothScripts() {
        assertEquals(497, minuteOf("۰۸", "۱۷")); assertEquals(497, minuteOf("8", "17")); assertNull(minuteOf("24", "00")); assertNull(minuteOf("", "5")); assertNull(minuteOf("7", "60"))
    }

    @Test fun ordinaryDaysAskNothing() { val f = Repo.demo(c, 0, ShotsTest.NOW); assertTrue((f.n - 15 until f.today).count { f.asOf(it).r.rises.isNotEmpty() } <= 1); assertEquals(1, f.r.rises.size) }

    // ---- found in the 0.8 review

    /** [n] whole days of plain data and today until [until]. */
    private fun plain(n: Int, until: Int, now: Long, e: List<DayEvent> = emptyList(), hr: (Int) -> Double = { 60.0 }): Data {
        val db = db(); val ds = Repo.dayStarts(now, n + 1); val rows = ArrayList<MinuteRow>()
        for (d in 0..n) for (m in 0 until if (d == n) until else 1440) rows += MinuteRow(ds[d] / 60_000 + m, true, if (d == n) hr(m) else 60.0 + m % 5, 1, if (m in 300 until 1200 && m % 10 == 0 && (d < n || m < 500)) 100 + d % 3 else 0)
        Importer(db).import("daily_x/a", seg(rows, e = e)); return Repo.load(db.dao(), now, 0)
    }

    @Test fun anUnfinishedDayIsNotBelowUsualInSteps() = tehran {
        val d = plain(20, 600, 1798012800000L); val j = d.r.judged.getValue("steps")
        assertTrue(j.range.ready); assertTrue(j.value!! < j.range.lo); assertNotEquals(Daily.State.BELOW, j.state)
        assertEquals(Daily.State.USUAL, d.asOf(19).r.judged.getValue("steps").state)
    }

    @Test fun anAnswerFitsTheRiseEvenWhenItsStartMovedAFewMinutes() = tehran {
        val now = 1798012800000L; val e = DayEvent(now - 60_000, "tag", """{"start":604,"minutes":20,"tag":"coffee"}""")
        val d = plain(20, 680, now, listOf(e)) { if (it in 600..630) 95.0 else 62.0 }
        val r = d.r.rises.single(); assertNotEquals(604, r.start); assertNull(d.tagOf(Daily.Rise(100, 20, 9.0))); assertEquals("coffee", d.tagOf(r)?.j?.getString("tag"))
    }

    @Test fun whatWasNotMeasuredIsNotCalledUsual() = tehran {
        val w = com.wearlab.common.Words(false); val f = Repo.demo(c, 0, ShotsTest.NOW)
        val hidden = f.r.t.take(f.n).also { t -> t.hrv5.fill(Double.NaN); t.skin.fill(Double.NaN) }
        val d = Data(DailyReport(hidden, f.r.nowMin), f.dayStart, emptyMap(), emptyList(), emptyMap(), 1L, null, false, 0)
        val s = verdict(w, d, listOf(Metric.SLEEP, Metric.NIGHT_HR, Metric.HRV, Metric.SKIN))!!
        assertFalse(s, "the rest as usual" in s && d.r.judged.filterKeys { it in setOf("hrv", "skin_temp") }.values.all { it.value == null } && !s.contains("measured"))
    }

    @Test fun lookingThroughManyDaysKeepsOnlyAFewInMemory() { val f = Repo.demo(c, 0, ShotsTest.NOW); for (i in 0 until 20) f.asOf(i); assertTrue((0 until 20).count { f.cached(it) != null } <= 8); assertNotNull(f.cached(19)) }

    @Test fun emptyDatabaseGivesAnEmptyDayNotACrash() { val d = Repo.load(db().dao(), 1798012800000L, 0); assertEquals(1, d.n); assertFalse(d.hasToday); assertNull(d.lastImport); assertEquals(0, Repo.summary(d, Settings()).getJSONArray("sleeping_hours").length()) }

    @Test fun backupComesBackAndRefusesWrongPasswordAndDamage() {
        val a = tmp(); val f = File(a, "daily_20261223/seg_1.csv"); f.parentFile!!.mkdirs(); f.writeBytes(ByteArray(2_500_000) { (it * 31 % 251).toByte() })
        File(a, "T001_SESSION/manifest.json").also { it.parentFile!!.mkdirs() }.writeText("{}")
        val out = ByteArrayOutputStream(); assertEquals(1, Backup.write(a, out, "correct horse".toCharArray(), 1000)); val x = out.toByteArray()
        fun restore(b: ByteArray, pw: String): File { val r = tmp(); Backup.restore(ByteArrayInputStream(b), r, File(r, "t"), pw.toCharArray()); return r }
        assertArrayEquals(f.readBytes(), File(restore(x, "correct horse"), "daily_20261223/seg_1.csv").readBytes())
        for ((b, pw) in listOf(x to "wrong", x.copyOf().also { it[x.size / 2] = (it[x.size / 2] + 1).toByte() } to "correct horse", x.copyOf(x.size - 40) to "correct horse"))
            assertThrows(Backup.WrongPassword::class.java) { restore(b, pw) }
        assertFalse(String(x, Charsets.ISO_8859_1).contains("seg_1"))
    }

    /** The Windows app keeps segments in memory instead of a database; both must give the same day. */
    @Test fun memoryAndDatabaseGiveTheSamePicture() = tehran {
        val now = 1798012800000L; val m = Repo.dayStarts(now, 2)[0] / 60_000; val db = db(); val r = Records(); val beats = IntArray(120) { 900 + it * 37 % 60 }
        val segs = listOf(
            "daily_x/a" to seg((0L until 1500).map { MinuteRow(m + it, it !in 700..760, 55.0 + it % 9, 2, if (it % 50 == 0L) 30 else 0, false, 10.0, 1.0, battery = 80) }, listOf(BeatRun((m + 100) * 60_000 + 20_000, beats), BeatRun((m + 103) * 60_000, beats), BeatRun((m + 104) * 60_000 + 5_000, beats)), listOf(DayEvent((m + 600) * 60_000, "mood", """{"focus":8}"""), DayEvent((m + 601) * 60_000, "log", """{"kind":"note"}"""))),
            "daily_x/b" to seg((1495L until 1700).map { MinuteRow(m + it, true, 70.0, 1, 5, battery = 60) }, e = listOf(DayEvent((m + 601) * 60_000, "log", "{}").gone(now))))
        for ((n, x) in segs + segs[0]) { Importer(db).import(n, x); r.add(n, x) }
        val a = Repo.load(db.dao(), now, 0); val b = Model.load(r, now, 0)
        assertArrayEquals(a.dayStart, b.dayStart); assertArrayEquals(a.r.t.hr, b.r.t.hr, 1e-9); assertArrayEquals(a.r.t.steps, b.r.t.steps); assertArrayEquals(a.r.t.worn, b.r.t.worn); assertArrayEquals(a.r.t.hrv5, b.r.t.hrv5, 1e-9)
        assertTrue(a.r.t.hrv5.any { !it.isNaN() }); assertEquals(a.r.nowMin, b.r.nowMin); assertEquals(a.entries.map { it.e }, b.entries.map { it.e }); assertEquals(1, b.entries.size); assertEquals(a.battery, b.battery)
    }

    @Test fun aWorkoutFromTheWatchIsShownAndCanBeTakenBack() = tehran {
        val now = 1798012800000L; val ds = Repo.dayStarts(now, 2); val db = db(); val m = ds[1] / 60_000
        val e = Recorded(ds[1] + 9 * 3600_000, ds[1] + 9 * 3600_000 + 1_800_000, "bike", 1800, 9000.0, null, 120.0, 140.0, listOf(Fix(0, 35.7, 51.4), Fix(60, 35.71, 51.4))).event()
        Importer(db).import("d/a", seg((0L until 660).map { MinuteRow(m + it, true, 60.0, 1, battery = 90) }, e = listOf(e, DayEvent(ds[1] + 1, "workout", "{}"), DayEvent(ds[1] + 2, "setting", """{"mode":"saver"}"""), DayEvent(ds[1] + 3, "heart_status", "{}"))))
        val d = Repo.load(db.dao(), now, 0); assertEquals(listOf("bike"), d.r.workouts.map { it.kind }); assertEquals(540, d.r.workouts[0].start); assertEquals(1, d.ofDay.size); assertEquals(90, d.r.t.battery[600])
        val s = Settings(modeAt = 5); assertEquals("saver", Repo.adopt(s, d)!!.mode); assertNull(Repo.adopt(s.copy(modeAt = now), d)); assertNull(Repo.adopt(Repo.adopt(s, d)!!, d))
        val root = tmp(); Repo.write(root, db.dao(), listOf(d.ofDay[0].e), null); Importer(db).importAll(root)
        assertTrue(Repo.load(db.dao(), now, 0).r.workouts.isEmpty())
    }

    @Test fun theWatchReceivesGoalModeAndReminders() {
        val d = Repo.load(db().dao(), 1798012800000L, 0); val j = Repo.summary(d, Settings(mode = "detail", modeAt = 7, goal = 8000, medAt = listOf(480), moodAsk = 1, move = true))
        assertEquals("detail", j.getJSONObject("plan").getString("mode")); assertEquals(7L, j.getJSONObject("plan").getLong("mode_at")); assertEquals(8000, j.getInt("goal")); assertEquals("""{"med":[480],"mood":[900],"move":true}""", j.getJSONObject("remind").toString())
    }
}
