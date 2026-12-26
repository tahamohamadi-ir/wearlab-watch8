package com.wearlab.watch.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wearlab.common.Words
import com.wearlab.common.daily.DailyPlan
import com.wearlab.common.daily.Power
import com.wearlab.common.daily.Recorded
import com.wearlab.watch.daily.*
import kotlinx.coroutines.delay

private val Ink = Color(0xFF00201F)

fun sportWord(w: Words, k: String) = when (k) { "walk" -> w("پیاده‌روی", "Walk"); "run" -> w("دویدن", "Run"); "bike" -> w("دوچرخه", "Cycling"); "strength" -> w("قدرتی", "Strength"); else -> w("ورزش دیگر", "Other") }
fun modeWord(w: Words, m: DailyPlan.Mode) = when (m) { DailyPlan.Mode.SAVER -> w("کم‌مصرف", "Saver"); DailyPlan.Mode.BALANCED -> w("متعادل", "Balanced"); DailyPlan.Mode.DETAIL -> w("دقیق", "Detail") }

fun hms(w: Words, sec: Int) = (if (sec >= 3600) w.num(sec / 3600) + ":" + w.two(sec / 60 % 60) else w.num(sec / 60)) + ":" + w.two(sec % 60)
private fun km(w: Words, m: Double) = "\u2066${w.num(m / 1000, 2)}\u2069 " + w("کیلومتر", "km")

/** A second-by-second clock for the running faces. */
@Composable private fun ticking(on: Boolean): Long { var t by remember { mutableLongStateOf(System.currentTimeMillis()) }; LaunchedEffect(on) { while (on) { t = System.currentTimeMillis(); delay(1000 - t % 1000) } }; return t }

@Composable
fun WorkoutFace(w: Words, u: WorkoutUi, now: Long, onPause: () -> Unit, onResume: () -> Unit, onStop: () -> Unit, onDone: () -> Unit) {
    val sec = u.activeSec(now)
    when (u.phase) {
        Phase.FAILED -> Face(w, draw = { ring(0f, 1440f, Track) }) {
            T(w("شروع نشد", "Could not start"), 17, Color.White, FontWeight.Bold)
            T(if (u.other) w("یک اپ دیگر یا ضبط پژوهشی سنسورها را دارد. اول آن را تمام کنید.", "Another app or a research recording has the sensors. End it first.") else w("سرویس سلامت ساعت جواب نداد. دوباره امتحان کنید.", "The watch's health service did not answer. Try again."), 13, lines = 4)
            Spacer(Modifier.height(8.dp)); Pill(w("بستن", "Close"), onClick = onDone) }
        Phase.DONE -> { val r = u.result; Face(w, draw = { ring(0f, 1440f, if (r == null) Track else ActC) }) {
            if (r == null) { T(w("ثبت نشد", "Not saved"), 17, Color.White, FontWeight.Bold); T(w("کمتر از یک دقیقه بود.", "It was under a minute."), 13, lines = 2) }
            else { T("${sportWord(w, r.kind)}${w("، ثبت شد", ", saved")}", 14); T(hms(w, r.activeSec), 38, Color.White, FontWeight.Light)
                r.meters?.takeIf { it >= 50 }?.let { T(km(w, it), 15, Color.White) }; r.hrMean?.let { T(w("میانگین ضربان ", "average heart rate ") + w.num(it), 13) }; r.kcal?.let { T("${w.num(it)} kcal", 13) } }
            Spacer(Modifier.height(6.dp)); Pill(w("بستن", "Close"), onClick = onDone) } }
        else -> Face(w, draw = { ring(0f, 1440f, Track); if (u.phase == Phase.ON) ring(0f, maxOf(4f, sec % 3600 / 3600f * 1440f), ActC) }) {
            T(when { u.phase == Phase.STARTING -> w("در حال شروع", "Starting"); u.phase == Phase.SAVING -> w("در حال ذخیره", "Saving"); u.phase == Phase.PAUSED -> w("مکث", "Paused"); u.gps == false -> w("در جست‌وجوی GPS", "Searching for GPS"); else -> sportWord(w, u.kind) }, 13, if (u.phase == Phase.PAUSED) MoodC else Mute)
            T(hms(w, sec), 40, Color.White, FontWeight.Light)
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { Cell(u.hr?.let { w.num(it) } ?: "–", w("ضربان", "bpm")); if (Recorded.outdoor(u.kind)) Cell(u.meters?.let { w.num(it / 1000, 2) } ?: "–", w("کیلومتر", "km")) else Cell(u.kcal?.let { w.num(it) } ?: "–", "kcal") }
            Spacer(Modifier.height(6.dp))
            if (u.phase == Phase.ON) Pill(w("مکث", "Pause"), onClick = onPause)
            // ending needs the pause first, so a brush of the sleeve does not end a run
            if (u.phase == Phase.PAUSED) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Pill(w("ادامه", "Resume"), ActC, Ink, small = true, onClick = onResume); Pill(w("پایان", "End"), small = true, onClick = onStop) }
        }
    }
}

@Composable private fun Cell(v: String, label: String) = Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) { T(v, 20, Color.White, FontWeight.Bold); T(label, 11) }

@Composable
fun WorkoutHost(w: Words, onDone: () -> Unit) { val u by Workouts.ui.collectAsState(); val now = ticking(u.running)
    WorkoutFace(w, u, now, Workouts::pause, Workouts::resumeNow, Workouts::stop) { Workouts.done(); onDone() } }

/** [left] in seconds; null = nothing running. */
@Composable
fun FocusFace(w: Words, left: Int?, total: Int, doneMin: Int?, onStart: (Int) -> Unit, onEnd: () -> Unit) {
    if (left == null) Face(w, draw = { ring(0f, 1440f, Track); if (doneMin != null) ring(0f, 1440f, MoodC) }) {
        T(if (doneMin == null) w("زمان تمرکز", "Focus time") else w("${w.num(doneMin)} دقیقه ثبت شد", "$doneMin minutes saved"), 17, Color.White, FontWeight.Bold)
        T(w("پایانش را با لرزش می‌گوید", "It ends with a vibration"), 12, lines = 2); Spacer(Modifier.height(10.dp))
        for (row in listOf(listOf(10, 25), listOf(45, 60))) Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (m in row) Pill(w("${w.num(m)} دقیقه", "$m min"), modifier = Modifier.width(66.dp), small = true) { onStart(m) } }
    } else Face(w, draw = { ring(0f, 1440f, Track); ring(0f, 1440f * left / total, MoodC) }) {
        T(w("تمرکز", "Focus"), 14); T(hms(w, left), 42, Color.White, FontWeight.Light); T(w("می‌توانید ساعت را رها کنید", "You can let the watch sleep"), 12, lines = 2)
        Spacer(Modifier.height(8.dp)); Pill(w("پایان", "End"), onClick = onEnd)
    }
}

@Composable
fun FocusHost(w: Words) { val c = LocalContext.current; var run by remember { mutableStateOf(Focus.now(c)) }; var done by remember { mutableStateOf<Int?>(null) }; val now = ticking(run != null)
    val r = run; val left = r?.let { ((it.endMs - now + 999) / 1000).toInt() }
    LaunchedEffect(left != null && left <= 0) { if (r != null && left!! <= 0) { Focus.end(c); Notices.buzz(c, 400); done = r.minutes; run = null } }
    FocusFace(w, left?.coerceAtLeast(0), (r?.minutes ?: 1) * 60, done, { run = Focus.start(c, it); done = null }) { val m = ((System.currentTimeMillis() - r!!.startMs) / 60_000).toInt(); Focus.end(c); done = m.takeIf { it > 0 }; run = null }
}

/** [size] 0..1 = how far breathed in. */
@Composable
fun BreatheFace(w: Words, on: Boolean, inhale: Boolean, size: Float, left: Int, from: Int?, to: Int?, finished: Boolean, onStart: () -> Unit) {
    Face(w, draw = { ring(0f, 1440f, Track); if (on) { ring(0f, 1440f * left / BREATHE_SEC, SleepC); drawCircle(SleepC.copy(alpha = .35f), (30 + 50 * size).dp.toPx(), Offset(center.x, center.y)) } }) {
        if (on) { T(if (inhale) w("دم", "Breathe in") else w("بازدم", "Breathe out"), 20, Color.White, FontWeight.Bold); return@Face }
        T(if (finished) w("تمام شد", "Done") else w("تنفس آرام", "Slow breathing"), 18, Color.White, FontWeight.Bold)
        if (finished && from != null && to != null) { T("\u2066${w.num(from)} → ${w.num(to)}\u2069", 28, Color.White, FontWeight.Light); T(w("ضربان، پیش و پس از تمرین", "heart rate before and after"), 12, lines = 2) }
        else T(w("دو دقیقه، ۵ ثانیه دم و ۵ ثانیه بازدم، با لرزش", "Two minutes, 5 s in and 5 s out, with vibration"), 13, lines = 3)
        Spacer(Modifier.height(8.dp)); Pill(if (finished) w("دوباره", "Again") else w("شروع", "Start"), SleepC, Color(0xFF0B0F2A), onClick = onStart)
    }
}
const val BREATHE_SEC = 120

@Composable
fun BreatheHost(w: Words) { val c = LocalContext.current; val view = LocalView.current; var startMs by remember { mutableLongStateOf(0L) }; var from by remember { mutableStateOf<Int?>(null) }; var to by remember { mutableStateOf<Int?>(null) }; var finished by remember { mutableStateOf(false) }
    val u by DailyEngine.ui.collectAsState(); val size = remember { Animatable(0f) }; var inhale by remember { mutableStateOf(true) }; val now = ticking(startMs > 0); val fresh = { u.hr?.takeIf { System.currentTimeMillis() - u.hrAtMs < 30_000 } }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { DailyEngine.look(true); onPauseOrDispose { DailyEngine.look(false) } } // the sensor measures while this is open
    DisposableEffect(startMs > 0) { view.keepScreenOn = startMs > 0; onDispose { view.keepScreenOn = false } }
    LaunchedEffect(startMs) { if (startMs == 0L) return@LaunchedEffect
        from = fresh(); size.snapTo(0f)
        repeat(BREATHE_SEC / 10) { inhale = true; Notices.buzz(c, 70); size.animateTo(1f, tween(5_000, easing = FastOutSlowInEasing)); inhale = false; Notices.buzz(c, 35); size.animateTo(0f, tween(5_000, easing = FastOutSlowInEasing)) }
        to = fresh(); DailyEngine.keep(c, com.wearlab.common.daily.DayEvent(startMs, "breath", org.json.JSONObject().put("sec", BREATHE_SEC).apply { from?.let { put("hr_from", it) }; to?.let { put("hr_to", it) } }.toString()))
        Notices.buzz(c, 250); finished = true; startMs = 0 }
    BreatheFace(w, startMs > 0, inhale, size.value, (BREATHE_SEC - (now - startMs) / 1000).toInt().coerceIn(0, BREATHE_SEC), from, to, finished) { finished = false; startMs = System.currentTimeMillis() }
}

/** Level, how long it lasts, and the three ways to measure. */
@Composable
fun BatteryFace(w: Words, u: DailyUi, level: Int, plan: DailyPlan, onMode: (DailyPlan.Mode) -> Unit) {
    Face(w, draw = { ring(0f, 1440f, Track); ring(0f, 14.4f * level, if (level < plan.lowBattery) OutC else ActC) }) {
        T(w.num(level) + w("٪", "%"), 34, Color.White, FontWeight.Light)
        T(when { u.charging -> w("در حال شارژ", "Charging"); u.rate == null -> w("تخمین بعد از یک ساعت", "Estimate after an hour"); else -> Power.hoursLeft(level, u.rate).let { h -> w("حدود ${w.num(h)} ساعت دیگر", "about ${w.num(h)} h left") } }, 13)
        if (u.saving) T(w("روز کمتر اندازه می‌گیرد تا شب بماند", "Measuring less by day to keep the night"), 11, MoodC, lines = 2)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { for (m in DailyPlan.Mode.entries) Pill(modeWord(w, m), if (m == plan.mode) ActC else Track, if (m == plan.mode) Ink else Color.White, Modifier.width(50.dp), short = true, tight = true) { onMode(m) } }
        T(w("روز، هر ${w.num(plan.everyMin(u.saving))} دقیقه", "by day, every ${plan.everyMin(u.saving)} min"), 12)
    }
}
