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
            assertEquals(2, d.n); assertEquals(1, d.r.nowMin); assertEquals(61.0, d.r.t.hr[5], 0.0); assertEquals(62.0, d.r.t.hr[1440], 0.0); assertEquals(8.0, d.mood["focus"]!![1]!!, 0.0); assertEquals("coffee", d.tags[3])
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

    @Test fun emptyDatabaseGivesAnEmptyDayNotACrash() { val d = Repo.load(db().dao(), 1798012800000L, 0); assertEquals(1, d.n); assertFalse(d.hasToday); assertNull(d.lastImport); Repo.summary(d, Settings()) }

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
}
