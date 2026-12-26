package com.wearlab.watch.phone

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Draws every screen in full length, in both languages and themes, with sample, no and first-days data. A crash in any of them fails. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w392dp-h2300dp-xhdpi")
class ShotsTest(private val page: String, private val mode: String) {
    @get:Rule val rule = createComposeRule()

    private val zone = java.util.TimeZone.getDefault()
    @org.junit.Before fun tehran() = java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Tehran")) // NOW is 19:50 there, whatever the PC says
    @org.junit.After fun back() = java.util.TimeZone.setDefault(zone)

    @Test fun shot() {
        val c = ApplicationProvider.getApplicationContext<android.content.Context>(); val (lang, theme, data) = mode.split('-')
        val d = when (data) {
            "full" -> Repo.demo(c, 0, NOW)
            "few" -> { val db = androidx.room.Room.inMemoryDatabaseBuilder(c, Db::class.java).allowMainThreadQueries().build(); Importer(db).import("demo", few(c)); Repo.load(db.dao(), NOW, 0) }
            else -> Repo.load(androidx.room.Room.inMemoryDatabaseBuilder(c, Db::class.java).allowMainThreadQueries().build().dao(), NOW, 0)
        }
        val s = Settings(lang = lang, theme = theme, demo = data == "full", goal = 8000, medAt = listOf(480, 1290), moodAsk = 2)
        val day = if (page.endsWith("_past")) d.asOf(d.today - 2).today else -1
        rule.setContent { AppTheme(s) {
            if (page.startsWith("form_")) androidx.compose.material3.Surface(color = LocalInk.current.bg, contentColor = LocalInk.current.ink) { EntryForm(d, Draft(if (page == "form_mood") "mood" else "log", page.removePrefix("form_"), if (page == "form_med") null else d.entries.last { it.e.type == if (page == "form_mood") "mood" else "log" }), 1190, 600, { _, _ -> }, {}, {}) }
            else Root(s, d, page.removeSuffix("_past"), day)
        } }
        rule.onRoot().captureRoboImage("build/shots/$page-$mode.png")
    }

    /** Three days of the sample as if they had just been recorded, one minute in ten by day. */
    private fun few(c: android.content.Context): com.wearlab.common.daily.Segment {
        val seg = java.util.zip.GZIPInputStream(c.assets.open("demo.wlz")).bufferedReader().useLines { com.wearlab.common.daily.DailyFormat.parse(it) }; val from = 54 * 1440L; val shift = Repo.dayStarts(NOW, 3)[0] / 60_000 - from
        return com.wearlab.common.daily.Segment("x", "x", 0, seg.minutes.filter { it.min >= from }.map { r -> r.copy(min = r.min + shift, hr = if (r.min % 1440 > 540 && r.min % 10 != 0L) Double.NaN else r.hr) }, emptyList(), emptyList(), emptyList(), 0)
    }

    companion object {
        const val NOW = 1798042800000L
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1}") fun all() = listOf("today", "heart", "sleep", "activity", "mind", "trends", "research", "settings", "battery").flatMap { p -> listOf("fa-light-full", "en-dark-full", "fa-dark-few").map { arrayOf(p, it) } } + listOf("today_past", "sleep_past", "activity_past", "form_med", "form_note", "form_mood").flatMap { p -> listOf("fa-light-full", "en-dark-full").map { arrayOf(p, it) } } + listOf(arrayOf("today", "fa-light-none"), arrayOf("research", "en-light-none"))
    }
}
