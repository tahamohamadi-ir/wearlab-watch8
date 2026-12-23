package com.wearlab.watch

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.wearlab.common.Words
import com.wearlab.common.daily.*
import com.wearlab.watch.daily.DailyUi
import com.wearlab.watch.daily.PhoneSummary
import com.wearlab.watch.ui.*
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Watch8 40 mm is 438 px at 340 dpi (about 206 dp); every everyday face in both languages. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w206dp-h206dp-small-notlong-round-watch-340dpi")
class ShotsTest(private val face: String, private val lang: String) {
    @get:Rule val rule = createComposeRule()

    @Test fun shot() {
        val w = Words(lang == "fa"); val now = 18 * 60 + 40; val ms = System.currentTimeMillis()
        val band = (0 until 24).joinToString(",", "[", "]") { "[52,${if (it < 9) 66 else 82}]" }
        val s = PhoneSummary(JSONObject("""{"band":$band,"night_date":"d","sleep_start":18,"sleep_end":420,"asleep_min":396,"night_hr":56,"hrv":42,"sleep_state":"usual"}"""))
        val today = HashMap<Int, MinuteRow>()
        for (m in 0 until now) today[m] = MinuteRow(m.toLong(), true, if (m in 888..922) 104.0 else 64.0, 5, if (m in 498..523) 110 else if (m in 1020..1057) 158 else 0)
        val u = DailyUi(true, 71, ms, true, 11240, "day", null, today, Daily.Rise(888, 35, 22.0))
        rule.setContent {
            when (face) {
                "glance" -> Glance(w, u, s, now, ms, "d", {}, {})
                "glance_new" -> Glance(w, DailyUi(true, today = today.filterKeys { it > 1000 }, steps = 340), null, now, ms, "d", {}, {})
                "glance_off" -> Glance(w, DailyUi(), null, now, ms, "d", {}, {})
                "mood" -> MoodCheck(w, {}, {})
                "ask" -> AskRise(w, u.rise, {}, {})
                "log" -> QuickLog(w, emptyList(), { _, _ -> DayEvent(0, "log", "{}") }, {}, {})
                "log_meds" -> QuickLog(w, listOf("Ritalin 10", "Vitamin D"), { _, _ -> DayEvent(0, "log", "{}") }, {}, {})
                "night" -> Night(w, s)
                "night_none" -> Night(w, null)
            }
        }
        rule.onRoot().captureRoboImage("build/shots/$face-$lang.png")
    }

    companion object { @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1}") fun all() = listOf("glance", "glance_new", "glance_off", "mood", "ask", "log", "log_meds", "night", "night_none").flatMap { f -> listOf("fa", "en").map { arrayOf(f, it) } } }
}
