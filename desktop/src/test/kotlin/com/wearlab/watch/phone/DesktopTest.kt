package com.wearlab.watch.phone

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import com.wearlab.common.daily.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.TimeZone
import java.util.zip.GZIPInputStream

class DesktopTest {
    private val now = 1798042800000L // 23 Dec 2026, 19:50 in Tehran
    private val zone = TimeZone.getDefault()
    private val dir = kotlin.io.path.createTempDirectory("wl").toFile()
    @Before fun tehran() = TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tehran"))
    @After fun back() { TimeZone.setDefault(zone); dir.deleteRecursively() }

    /** The sample's minutes and beats as the watch would have stored them, one segment a day, ending at [now]. */
    private fun phone(root: File, days: Int = 57, tz: Int = 210): File {
        val seg = GZIPInputStream(javaClass.getResourceAsStream("/demo.wlz")!!).bufferedReader().useLines { DailyFormat.parse(it) }
        val shift = Model.dayStarts(now, 57)[0] / 60_000
        for ((d, m) in seg.minutes.groupBy { it.min / 1440 }) if (d >= 57 - days) File(root, "daily_x$d").apply { mkdirs() }.resolve("seg_$d.csv").writeText(buildString {
            append(DailyFormat.header("x", "1", tz)); for (r in m) append(DailyFormat.line(r.copy(min = r.min + shift)))
            for (b in seg.beats) if (b.start / 86_400_000 == d) append(DailyFormat.line(BeatRun(b.start + shift * 60_000, b.ibi)))
            for (e in seg.events) if (e.utcMs / 86_400_000 == d) append(DailyFormat.line(e.copy(utcMs = e.utcMs + shift * 60_000)))
        })
        return root
    }
    private fun same(a: DailyReport, b: DailyReport) { assertEquals(a.n, b.n); assertEquals(a.nowMin, b.nowMin); assertEquals(a.sleepMin, b.sleepMin); assertEquals(a.nightHr, b.nightHr); assertEquals(a.hrv, b.hrv); assertEquals(a.steps, b.steps); assertEquals(a.sri!!, b.sri!!, 0.0); assertEquals(a.judged.mapValues { it.value.state }, b.judged.mapValues { it.value.state }) }

    @Test fun anEncryptedBackupShowsTheSameNumbersAsThePhone() {
        val root = phone(File(dir, "p")); val f = File(dir, "a.wlbackup"); f.outputStream().use { assertEquals(57, Backup.write(root, it, "correct horse".toCharArray(), 1000)) }
        val before = dir.walkTopDown().map { it.path }.toList(); val d = Open.file(f, "correct horse".toCharArray(), 0, now)
        same(Open.sample(0, now).data.r, d.data.r); assertTrue(d.data.viewer); assertFalse(d.data.past); assertFalse(d.data.demo)
        assertEquals("nothing may be written while reading", before, dir.walkTopDown().map { it.path }.toList())
        same(d.data.r, Open.folder(dir, 0, now).data.r)
    }

    @Test fun aWrongPasswordOrAChangedFileOpensNothing() {
        val f = File(dir, "a.wlbackup"); f.outputStream().use { Backup.write(phone(File(dir, "p"), 2), it, "right".toCharArray(), 1000) }
        assertThrows(Backup.WrongPassword::class.java) { Open.file(f, "wrong".toCharArray(), 0, now) }
        val b = f.readBytes(); f.writeBytes(b.copyOf(b.size - 40)); assertThrows(Backup.WrongPassword::class.java) { Open.file(f, "right".toCharArray(), 0, now) }
        b[b.size / 2] = (b[b.size / 2] + 1).toByte(); f.writeBytes(b); assertThrows(Backup.WrongPassword::class.java) { Open.file(f, "right".toCharArray(), 0, now) }
        assertThrows(NoData::class.java) { Open.folder(File(dir, "empty").apply { mkdirs() }, 0, now) }
    }

    @Test fun anOldBackupDoesNotCallItsLastDayToday() {
        val d = Open.folder(phone(File(dir, "p")), 0, now + 9 * 86_400_000L).data
        assertTrue(d.past); assertEquals("2026-12-23", String.format("%tF", d.dayStart[d.today])); assertEquals(57, d.n); assertEquals(18 * 60 + 40, d.r.nowMin)
        assertTrue(d.r.judged.getValue("steps").growing); assertEquals("23 Dec", d.lastDay(com.wearlab.common.Words(false)))
    }

    @Test fun daysAreCutWhereTheWearerWas() { // opened on a PC in another zone
        val r = Open.folder(phone(File(dir, "p")), 0, now); TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
        val x = Open.again(r, 0, now); assertEquals(r.data.r.sleepMin, x.data.r.sleepMin); assertEquals(r.data.dayStart.toList(), x.data.dayStart.toList())
    }

    @Test fun aPathThatCannotBeReadIsReported() {
        val x = Desk(Prefs(File(dir, "s")), CoroutineScope(Dispatchers.Unconfined)); x.start("C:/x/????/a.wlbackup"); assertNotNull(x.note); assertNull(x.ask); assertNull(x.doc)
        val f = File(dir, "پشتیبان من.wlbackup"); f.outputStream().use { Backup.write(phone(File(dir, "p"), 2), it, "right".toCharArray(), 1000) }
        x.start(f.path); assertNull("an earlier message must go", x.note); assertEquals(f, x.ask)
    }

    @Test fun damagedFilesAreCountedNotHidden() {
        val root = phone(File(dir, "p"), 3); File(root, "daily_x56/seg_bad.csv").writeText("garbage\n"); File(root, "daily_x56/seg_56.csv").appendText("M,1,2\n")
        val r = Open.folder(root, 0, now).records!!; assertEquals(1, r.unreadable); assertEquals(1, r.badLines); assertEquals(3, r.files)
    }

    @Test fun tablesHaveOneRowPerDayAndLeaveHolesEmpty() {
        val root = phone(File(dir, "p"), 5); val m = Model.dayStarts(now, 1)[0]
        File(root, "daily_x54").deleteRecursively(); File(root, "daily_x56/seg_note.csv").writeText(DailyFormat.header("x", "1", 210) + DailyFormat.line(DayEvent(m + 60_000, "log", """{"kind":"med","name":"SECRETMED"}""")))
        val d = Open.folder(root, 0, now); val t = Export.days(d.data).trim().lines(); val cols = t[0].split(',').size
        assertEquals(6, t.size); assertTrue(t.all { it.split(',').size == cols }); assertTrue(t[5].startsWith("2026-12-23,")); for (i in 0 until 5) assertEquals(d.data.r.sleep[i]?.asleepMin?.toString() ?: "", t[i + 1].split(',')[4])
        assertEquals("a day without data stays empty", "", t[3].split(',').drop(2).joinToString("").replace("0.0", "")); assertFalse(t.any { "SECRETMED" in it || "NaN" in it })
        val f = File(dir, "m.csv"); Export.save(f) { Export.minutes(d.records!!, it) }; val l = f.readLines(); assertEquals(d.records!!.minutes(0, Long.MAX_VALUE).size + 1, l.size)
        assertEquals("${d.data.dayStart[0]},2026-12-19 00:00", l[1].split(',').take(2).joinToString(",")); assertTrue(l.none { "NaN" in it } && l.all { it.split(',').size == 13 }); assertFalse(File(f.path + ".part").exists())
    }

    @Test fun aLongHistoryOpensInReasonableTime() {
        val r = Records(); val from = Model.dayStarts(now, 400)[0] / 60_000; val end = now / 60_000
        r.add("a", Segment("x", "1", 210, (from until end).map { MinuteRow(it, true, 60.0 + it % 7, 1, if (it % 97 == 0L) 20 else 0, false, 10.0, 1.0) }, emptyList(), emptyList(), emptyList(), 0))
        val t = System.nanoTime(); val d = Open.again(Doc(Open.sample(0, now).data, "", r, null), 0, now); d.data.asOf(200); val s = (System.nanoTime() - t) / 1e9
        println("400 days: %.1f s".format(s)); assertEquals(Open.MAX_DAYS, d.data.n); assertEquals(30, d.hidden); assertTrue("took $s s", s < 20)
    }

    /** Draws every page to build/shots; a crash in any of them fails. */
    @Test fun everyPageIsDrawn() {
        val out = File("build/shots").apply { mkdirs() }; val old = Open.folder(phone(File(dir, "p")), 0, now + 9 * 86_400_000L); val sample = Open.sample(0, now)
        for ((lang, theme) in listOf("fa" to "light", "en" to "dark")) for (page in listOf("start", "day", "day_narrow", "long", "compare", "records", "export", "settings")) {
            val x = Desk(Prefs(File(dir, "none")).also { it.save(Settings(lang = lang, theme = theme)) }, CoroutineScope(Dispatchers.Unconfined))
            if (page != "start") { x.show(if (lang == "fa") sample else old); x.page = page.removeSuffix("_narrow"); if (page == "day") x.day = 50 }
            val scene = ImageComposeScene(if (page == "day_narrow") 760 else 1360, if (page.startsWith("day") || page == "long" || page == "compare") 2100 else 860, Density(1f)) { AppTheme(x.s) { DeskScreen(x, {}, {}) { _, _ -> } } }
            try { var img = scene.render(); for (t in 1..10) { Thread.sleep(80); img = scene.render(t * 80_000_000L) } // background work finishes meanwhile
                File(out, "$page-$lang-$theme.png").writeBytes(img.encodeToData()!!.bytes) } finally { scene.close() }
        }
    }
}
