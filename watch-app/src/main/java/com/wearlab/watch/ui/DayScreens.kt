package com.wearlab.watch.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Text
import com.wearlab.common.Words
import com.wearlab.common.daily.Daily
import com.wearlab.common.daily.MinuteRow
import com.wearlab.watch.daily.DailyUi
import com.wearlab.watch.daily.PhoneSummary
import com.wearlab.watch.tile.HeartNow
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

val Track = Color(0xFF23383F); val SleepC = Color(0xFF7A88E0); val ActC = Color(0xFF00A3A3); val MoodC = Color(0xFFB8901F); val OutC = Color(0xFFFF7A8E); val Mute = Color(0xFF9DB3B8)

/** The day wrapped around the bezel: midnight at the top, clockwise. */
internal fun DrawScope.ring(fromMin: Float, toMin: Float, c: Color, w: Float = 9.dp.toPx()) {
    val pad = 5.dp.toPx() + 4.5f.dp.toPx()
    drawArc(c, fromMin / 1440f * 360f - 90f, maxOf(1.2f, (toMin - fromMin) / 1440f * 360f), false, Offset(pad, pad), Size(size.width - 2 * pad, size.height - 2 * pad), style = Stroke(w))
}

@Composable
internal fun Face(w: Words, modifier: Modifier = Modifier, draw: DrawScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) = Box(modifier.fillMaxSize().background(Color.Black), Alignment.Center) {
    Canvas(Modifier.fillMaxSize()) { draw() }
    CompositionLocalProvider(LocalLayoutDirection provides if (w.fa) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        Column(Modifier.padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, content = content)
    }
}

@Composable
internal fun T(s: String, size: Int, color: Color = Mute, weight: FontWeight = FontWeight.Normal, lines: Int = 1) =
    Text(s, fontSize = size.sp, lineHeight = (size * 1.25f).sp, color = color, fontWeight = weight, textAlign = TextAlign.Center, maxLines = lines, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)

@Composable
internal fun Pill(label: String, color: Color = Track, ink: Color = Color.White, modifier: Modifier = Modifier, small: Boolean = false, short: Boolean = false, tight: Boolean = false, onClick: () -> Unit) =
    Box(modifier.heightIn(min = if (short) 32.dp else 40.dp).widthIn(min = if (tight) 48.dp else 64.dp).clip(RoundedCornerShape(20.dp)).background(color).clickable(onClick = onClick).padding(horizontal = if (tight) 2.dp else 8.dp), Alignment.Center) { T(label, if (tight) 11 else if (small || short) 12 else 14, ink, FontWeight.Medium, if (small) 2 else 1) }

fun DrawScope.dayRing(today: Map<Int, MinuteRow>, s: PhoneSummary?, now: Int, showNight: Boolean, workouts: List<IntArray> = emptyList()) {
    ring(0f, now.toFloat(), Track)
    if (showNight && s?.sleepStart != null && s.sleepEnd != null) ring(maxOf(0, s.sleepStart).toFloat(), s.sleepEnd.toFloat(), SleepC)
    val steps = IntArray(Daily.DAY) { today[it]?.steps ?: 0 }
    for (x in workouts) ring(x[0].toFloat(), x[1].toFloat(), ActC)
    for (b in Daily.bouts(steps, 0, Daily.DAY)) ring(b.start.toFloat(), b.end.toFloat(), ActC)
    s?.wakingBand?.let { band ->
        val hr = DoubleArray(Daily.DAY) { today[it]?.hr ?: Double.NaN }
        for (r in Daily.unexplainedRises(hr, steps, band, afterWorkouts(workouts), 0, Daily.DAY)) ring(r.start.toFloat(), (r.start + r.minutes).toFloat(), OutC)
    }
    val a = (now / 1440f * 2 * PI - PI / 2).toFloat(); val rad = size.minDimension / 2 - 9.5f.dp.toPx()
    drawCircle(Color.White, 5.5f.dp.toPx(), Offset(center.x + rad * cos(a), center.y + rad * sin(a)))
}

/** Minutes in which a raised heart rate has a known reason: a workout and the half hour after it. */
fun afterWorkouts(x: List<IntArray>) = BooleanArray(Daily.DAY) { m -> x.any { m >= it[0] && m < it[1] + 30 } }

/** Heart rate now and the day so far; the whole face opens the menu. */
@Composable
fun Glance(w: Words, u: DailyUi, s: PhoneSummary?, nowMin: Int, nowMs: Long, today: String, onMenu: () -> Unit, onTurnOn: () -> Unit, /** A workout or focus period that is running. */ busy: String? = null) {
    if (!u.on) return Face(w, draw = { ring(0f, 1440f, Track) }) {
        T("WearLab", 20, Color.White, FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        T(w("ضربان، خواب و قدم در تمام روز", "Heart, sleep and steps, all day"), 13, lines = 2)
        Spacer(Modifier.height(10.dp))
        Pill(w("روشن کردن", "Turn on"), ActC, Color(0xFF00201F), onClick = onTurnOn)
        Spacer(Modifier.height(6.dp))
        Pill(w("منو", "Menu"), onClick = onMenu)
    }
    val n = HeartNow(u, s?.band, nowMs)
    Face(w, Modifier.clickable(onClickLabel = w("منو", "Menu"), onClick = onMenu), draw = { dayRing(u.today, s, nowMin, s?.nightDate == today, u.workouts) }) {
        T(w.clock(nowMin) + (u.battery?.let { "  ·  " + w.num(it) + w("٪", "%") } ?: ""), 14, if (u.battery != null && u.battery < 20 && !u.charging) OutC else Mute)
        T(n.hr?.let { w.num(it) } ?: "–", 52, if (n.out) OutC else Color.White, FontWeight.Light)
        T(when { !u.worn -> w("روی مچ نیست", "not worn"); n.hr == null -> w("در حال اندازه‌گیری", "measuring"); else -> n.word(w) ?: w("ضربان در دقیقه", "beats per minute") }, 13)
        Spacer(Modifier.height(6.dp))
        T("${w.num(u.steps)} ${w("قدم", "steps")}", 17, Color.White, FontWeight.Bold)
        val goal = s?.goal ?: 0
        if (busy != null) T(busy, 13, MoodC) else if (goal > 0) T(if (u.steps >= goal) w("به هدف امروز رسیدید", "today’s goal reached") else w("از ${w.num(goal)}", "of ${w.num(goal)}"), 12)
    }
}

/** Three questions, bezel or +/-, about ten seconds. Nothing is preset as "answered": leaving saves nothing. */
@Composable
fun MoodCheck(w: Words, onSave: (List<Int>) -> Unit, onDone: () -> Unit) {
    val items = listOf(w("تمرکز الان؟", "Focus now?"), w("فشار الان؟", "Stress now?"), w("حال کلی؟", "Mood overall?"))
    val ends = listOf(w("پراکنده" , "scattered") to w("کاملاً متمرکز", "fully focused"), w("آرام", "calm") to w("خیلی زیاد", "very high"), w("بد", "bad") to w("عالی", "great"))
    var i by remember { mutableIntStateOf(0) }
    val v = remember { mutableStateListOf(5, 5, 5) }
    var acc by remember { mutableFloatStateOf(0f) }
    val focus = remember { FocusRequester() }; val haptic = LocalHapticFeedback.current
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    fun step(d: Int) { val x = (v[i] + d).coerceIn(0, 10); if (x != v[i]) { v[i] = x; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) } }
    Face(w, Modifier.onRotaryScrollEvent { acc += it.verticalScrollPixels; if (kotlin.math.abs(acc) > 40) { step(if (acc > 0) 1 else -1); acc = 0f }; true }.focusRequester(focus).focusable(),
        draw = { ring(0f, 1440f, Track); if (v[i] > 0) ring(0f, 144f * v[i], MoodC) }) {
        T(items[i], 16, Color.White, FontWeight.Bold)
        // the ring fills clockwise in both languages, so more is always on the right
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Round("−", w("کمتر", "less")) { step(-1) }
            Box(Modifier.width(56.dp), Alignment.Center) { T(w.num(v[i]), 46, Color.White, FontWeight.Light) }
            Round("+", w("بیشتر", "more")) { step(1) }
        } }
        T(if (v[i] <= 2) ends[i].first else if (v[i] >= 8) ends[i].second else " ", 12)
        Spacer(Modifier.height(4.dp))
        Pill(if (i < 2) w("بعدی", "Next") else w("ثبت", "Save"), MoodC, Color(0xFF1A1204)) { if (i < 2) i++ else { onSave(v.toList()); haptic.performHapticFeedback(HapticFeedbackType.LongPress); onDone() } }
    }
}

@Composable
private fun Round(s: String, label: String, onClick: () -> Unit) = Box(Modifier.size(42.dp).clip(CircleShape).background(Track).clickable(onClickLabel = label, onClick = onClick).semantics { contentDescription = label }, Alignment.Center) { T(s, 22, Color.White) }

/** Shown when heart rate stayed above the own range without activity. */
@Composable
fun AskRise(w: Words, r: Daily.Rise?, onTag: (String) -> Unit, onLater: () -> Unit) {
    if (r == null) return Face(w, draw = { ring(0f, 1440f, Track) }) { T(w("سؤالی نمانده", "Nothing to answer"), 15, Color.White); Spacer(Modifier.height(8.dp)); Pill(w("بستن", "Close"), onClick = onLater) }
    Face(w, draw = { ring(0f, 1440f, Track); ring(r.start.toFloat(), (r.start + r.minutes).toFloat(), OutC) }) {
        T(w("از ${w.clock(r.start)} بالاتر از معمول", "above usual since ${w.clock(r.start)}"), 12)
        T(w("چه خبر است؟", "What’s going on?"), 17, Color.White, FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        for (row in listOf(listOf("work" to w("کار", "Work"), "worry" to w("نگرانی", "Worry")), listOf("coffee" to w("قهوه", "Coffee"), "unsure" to w("نمی‌دانم", "Not sure"))))
            Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { for ((k, t) in row) Pill(t, modifier = Modifier.width(70.dp)) { onTag(k) } }
    }
}

/** One tap = saved with the time of the tap; a wrong tap can be taken back. A mark is an empty note to be filled in on the phone. */
@Composable
fun QuickLog(w: Words, meds: List<String>, onLog: (String, String?) -> com.wearlab.common.daily.DayEvent, onUndo: (com.wearlab.common.daily.DayEvent) -> Unit, onDone: () -> Unit) {
    var saved by remember { mutableStateOf<Pair<com.wearlab.common.daily.DayEvent, String>?>(null) }; val haptic = LocalHapticFeedback.current
    saved?.let { (e, label) ->
        LaunchedEffect(e) { kotlinx.coroutines.delay(8_000); onDone() }
        val c = java.util.Calendar.getInstance().apply { timeInMillis = e.utcMs }; val m = c[java.util.Calendar.HOUR_OF_DAY] * 60 + c[java.util.Calendar.MINUTE]
        return Face(w, draw = { ring(0f, 1440f, Track); ring(maxOf(0f, m - 6f), m + 6f, Color.White) }) {
            T(w("ثبت شد", "Saved"), 15); T(label, 20, Color.White, FontWeight.Bold); T(w.clock(m), 15, Color.White)
            Spacer(Modifier.height(10.dp))
            Pill(w("پس گرفتن", "Undo")) { onUndo(e); saved = null }
        }
    }
    val items = (meds.take(2).map { Triple("med", it as String?, it) }.ifEmpty { listOf(Triple("med", null, w("دارو", "Med"))) }) + listOf(Triple("caffeine", null, w("قهوه", "Coffee")), Triple("note", null, w("نشانه", "Mark")))
    Face(w, draw = { ring(0f, 1440f, Track) }) {
        T(w("چه چیزی ثبت شود؟", "Log what?"), 16, Color.White, FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        for (row in items.chunked(2)) Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((kind, name, label) in row) Pill(label, modifier = Modifier.width(70.dp), small = name != null) { saved = onLog(kind, name) to label; haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
        }
        T(w("نشانه را روی گوشی کامل کنید", "Fill in a mark on the phone"), 11)
    }
}

/** Last night, once the phone has analysed it. */
@Composable
fun Night(w: Words, s: PhoneSummary?) {
    val a = s?.sleepStart; val b = s?.sleepEnd; val m = s?.asleepMin
    if (a == null || b == null || m == null) return Face(w, draw = { ring(0f, 1440f, Track) }) {
        T(w("هنوز شبی نیست", "No night yet"), 17, Color.White, FontWeight.Bold)
        T(w("ساعت را شب ببندید؛ صبح بعد از ارسال به گوشی اینجا می‌آید.", "Wear the watch at night; it appears here after the morning sync."), 13, lines = 4)
    }
    Face(w, draw = { ring(0f, 1440f, Track); ring(a.toFloat(), b.toFloat(), SleepC) }) {
        T(w("خواب", "Asleep"), 15)
        T("${w.num(m / 60)}:${w.two(m % 60)}", 42, Color.White, FontWeight.Light)
        T(when (s.sleepState) { "above" -> w("بیشتر از معمول", "more than usual"); "below" -> w("کمتر از معمول", "less than usual"); "usual" -> w("مثل همیشه", "as usual"); else -> "${w.clock(a)} – ${w.clock(b)}" }, 13)
        Spacer(Modifier.height(8.dp))
        s.nightHr?.let { T("${w("ضربان شبانه", "Night heart rate")} ${w.num(it)}", 13, Color.White) }
        s.hrv?.let { T("HRV ${w.num(it)} ms", 13, Color.White) }
    }
}
