package com.wearlab.watch

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.wearlab.common.Words
import com.wearlab.common.daily.*
import com.wearlab.watch.daily.DailyUi
import com.wearlab.watch.daily.Phase
import com.wearlab.watch.daily.PhoneSummary
import com.wearlab.watch.daily.WorkoutUi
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
                "goal" -> Glance(w, u.copy(steps = 5230, battery = 63), PhoneSummary(JSONObject("""{"band":$band,"goal":8000}""")), now, ms, "d", {}, {})
                "busy" -> Glance(w, u.copy(battery = 14), s, now, ms, "d", {}, {}, if (w.fa) "دویدن  ۱۲:۰۵" else "Run  12:05")
                "run" -> WorkoutFace(w, WorkoutUi(Phase.ON, "run", ms, 1_925_000, ms, 148, 5230.0, 310.0, true), ms, {}, {}, {}, {})
                "run_paused" -> WorkoutFace(w, WorkoutUi(Phase.PAUSED, "strength", ms, 4_925_000, ms, 118, null, 310.0), ms, {}, {}, {}, {})
                "run_done" -> WorkoutFace(w, WorkoutUi(Phase.DONE, "run", result = Recorded(0, 1_900_000, "run", 1900, 5230.0, 310.0, 148.0, 171.0, emptyList())), ms, {}, {}, {}, {})
                "run_failed" -> WorkoutFace(w, WorkoutUi(Phase.FAILED, other = true), ms, {}, {}, {}, {})
                "focus" -> FocusFace(w, null, 60, null, {}, {})
                "focus_on" -> FocusFace(w, 1112, 1500, null, {}, {})
                "breathe" -> BreatheFace(w, false, true, 0f, 0, null, null, false) {}
                "breathe_on" -> BreatheFace(w, true, true, .7f, 80, 78, null, false) {}
                "breathe_done" -> BreatheFace(w, false, true, 0f, 0, 78, 71, true) {}
                "battery" -> BatteryFace(w, u.copy(rate = 2.4, saving = true), 46, DailyPlan()) {}
                "night_none" -> Night(w, null)
            }
        }
        rule.onRoot().captureRoboImage("build/shots/$face-$lang.png")
    }

    companion object { @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1}") fun all() = listOf("glance", "glance_new", "glance_off", "mood", "ask", "log", "log_meds", "night", "night_none", "goal", "busy", "run", "run_paused", "run_done", "run_failed", "focus", "focus_on", "breathe", "breathe_on", "breathe_done", "battery").flatMap { f -> listOf("fa", "en").map { arrayOf(f, it) } } }
}
