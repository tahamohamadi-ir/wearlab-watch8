package com.wearlab.watch.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wearlab.common.Words
import com.wearlab.common.daily.Daily
import com.wearlab.common.daily.Judged

/** One daily measure: its name, the axis of the range bar, and how a value is written. */
enum class Metric(val key: String, private val f: String, private val e: String, val unit: String, val lo: Double, val hi: Double, val digits: Int = 0) {
    REST_HR("rest_hr", "ضربان استراحت", "Resting heart rate", "bpm", 38.0, 90.0),
    NIGHT_HR("night_hr", "ضربان شبانه", "Overnight heart rate", "bpm", 38.0, 90.0),
    HRV("hrv", "تغییرپذیری ضربان، شبانه", "Overnight heart rate variability", "ms", 5.0, 90.0),
    SKIN("skin_temp", "دمای پوست شبانه", "Overnight skin temperature", "°C", 31.0, 37.0, 1),
    SLEEP("sleep_min", "مدت خواب", "Time asleep", "", 240.0, 600.0),
    STEPS("steps", "قدم", "Steps", "", 0.0, 20000.0);

    fun title(w: Words) = w(f, e)
    fun value(w: Words, v: Double) = if (this == SLEEP) w.dur(Math.round(v).toInt()) else w.num(v, digits)
    fun full(w: Words, v: Double) = value(w, v) + if (unit.isEmpty()) "" else " \u2066$unit\u2069"
}

fun stateWord(w: Words, s: Daily.State) = when (s) {
    Daily.State.ABOVE -> w("بالاتر از معمول", "above your usual"); Daily.State.BELOW -> w("پایین‌تر از معمول", "below your usual")
    Daily.State.USUAL -> w("مثل همیشه", "as usual"); else -> ""
}

@Composable fun Muted(s: String, m: Modifier = Modifier, size: Int = 15) = Text(s, m, color = LocalInk.current.mute, fontSize = size.sp, lineHeight = (size * 1.7f).sp)
@Composable fun Headline(s: String) = Text(s, Modifier.padding(vertical = 4.dp).semantics { heading() }, fontSize = 25.sp, lineHeight = 34.sp, fontWeight = FontWeight.ExtraBold)
@Composable fun H3(s: String) = Text(s, Modifier.padding(top = 26.dp, bottom = 6.dp).semantics { heading() }, fontSize = 17.sp, fontWeight = FontWeight.Bold)

@Composable
fun Caption(title: String, value: AnnotatedString) = Row(Modifier.fillMaxWidth().padding(top = 22.dp), Arrangement.SpaceBetween, Alignment.Bottom) {
    Text(title, Modifier.weight(1f).semantics { heading() }, fontSize = 17.sp, fontWeight = FontWeight.Bold)
    Text(value, color = LocalInk.current.mute, fontSize = 15.sp)
}

@Composable
fun strong(before: String, v: String, after: String = "") = buildAnnotatedString { append(before); withStyle(SpanStyle(color = LocalInk.current.ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)) { append(v) }; append(after) }

@Composable fun Rule() = Box(Modifier.fillMaxWidth().height(1.dp).background(LocalInk.current.line))

/** Value, own range as a bar, the value as a dot. Before two weeks of nights it says how far the learning is. */
@Composable
fun MetricRow(m: Metric, j: Judged) {
    val w = LocalWords.current; val k = LocalInk.current; val v = j.value; val out = j.state == Daily.State.ABOVE || j.state == Daily.State.BELOW
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        Rule()
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(m.title(w), Modifier.weight(1f), fontWeight = FontWeight.Medium)
            if (v == null) Muted(w("داده‌ای نیست", "no data")) else Text(buildAnnotatedString {
                append(m.value(w, v)); if (m.unit.isNotEmpty()) withStyle(SpanStyle(fontSize = 13.sp, color = k.mute, fontWeight = FontWeight.Normal)) { append(" \u2066${m.unit}\u2069") }
            }, fontSize = if (m == Metric.SLEEP) 18.sp else 21.sp, fontWeight = FontWeight.Bold)
        }
        if (j.range.ready) {
            // the axis covers the own range and the value, so nothing sits on the edge
            val a = minOf(j.range.lo, v ?: j.range.lo); val b = maxOf(j.range.hi, v ?: j.range.hi); val pad = maxOf((b - a) * 0.35, (m.hi - m.lo) * 0.05)
            val lo = a - pad; val hi = b + pad
            Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(16.dp).drawBehind {
                fun x(q: Double) = ((q - lo) / (hi - lo)).toFloat().coerceIn(0f, 1f).let { if (layoutDirection == LayoutDirection.Rtl) 1 - it else it } * size.width
                val y = size.height / 2; drawLine(k.line, Offset(0f, y), Offset(size.width, y), 2.dp.toPx())
                val p = x(j.range.lo); val q = x(j.range.hi); drawRoundRect(k.band, Offset(minOf(p, q), y - 5.dp.toPx()), Size(Math.abs(q - p), 10.dp.toPx()), CornerRadius(5.dp.toPx()))
                if (v != null) { drawCircle(k.bg, 8.dp.toPx(), Offset(x(v), y)); drawCircle(if (out) k.out else k.ink, 6.dp.toPx(), Offset(x(v), y)) }
            })
            Muted("${w("معمول شما", "Your usual")}: ${m.value(w, j.range.lo)} ${w("تا", "to")} ${m.value(w, j.range.hi)}${if (out) w("؛ ", "; ") + stateWord(w, j.state) else if (j.growing) w(" در یک روز کامل", " in a whole day") else ""}", Modifier.padding(bottom = 12.dp), 13)
        } else Muted(w("محدوده‌ی معمول شما بعد از ${w.num(Daily.MIN_NIGHTS)} روز ساخته می‌شود؛ تا حالا ${w.num(j.range.n)}", "Your usual range appears after ${Daily.MIN_NIGHTS} days; ${j.range.n} so far"), Modifier.padding(top = 2.dp, bottom = 12.dp), 13)
    }
}

@Composable
fun Card(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).clip(RoundedCornerShape(18.dp)).background(LocalInk.current.soft).padding(16.dp), content = content)

@Composable
fun Chip(label: String, on: Boolean, onClick: () -> Unit) { val k = LocalInk.current
    Box(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp)).background(if (on) k.ink else k.bg).border(1.5.dp, if (on) k.ink else k.line, RoundedCornerShape(22.dp)).selectable(on, role = Role.Button, onClick = onClick).padding(horizontal = 15.dp), Alignment.Center) { Text(label, color = if (on) k.bg else k.ink, fontSize = 15.sp) } }

@Composable
fun Big(label: String, enabled: Boolean = true, onClick: () -> Unit) { val k = LocalInk.current
    Box(Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 50.dp).clip(RoundedCornerShape(14.dp)).background(if (enabled) k.ink else k.line).clickable(enabled, role = Role.Button, onClick = onClick), Alignment.Center) { Text(label, color = if (enabled) k.bg else k.mute, fontWeight = FontWeight.Bold) } }

@Composable
fun Line(title: String, sub: String = "", value: String = "", onClick: (() -> Unit)? = null) = Column {
    Rule()
    Row((if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).fillMaxWidth().heightIn(min = 60.dp).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title); if (sub.isNotEmpty()) Muted(sub, size = 14) }
        if (value.isNotEmpty()) Text(value, Modifier.padding(start = 12.dp), fontSize = 17.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun Toggle(title: String, sub: String, on: Boolean, onChange: (Boolean) -> Unit) { val k = LocalInk.current
    Column { Rule()
        Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).heightIn(min = 60.dp).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) { Text(title); Muted(sub, size = 14) }
            Switch(on, null, colors = SwitchDefaults.colors(checkedTrackColor = k.act, checkedThumbColor = k.bg, checkedBorderColor = k.act, uncheckedTrackColor = k.line, uncheckedThumbColor = k.mute, uncheckedBorderColor = k.line))
        } } }

@Composable
fun <T> Choice(title: String, options: List<Pair<T, String>>, now: T, onPick: (T) -> Unit) = Column {
    Rule()
    Text(title, Modifier.padding(top = 12.dp, bottom = 8.dp))
    @OptIn(ExperimentalLayoutApi::class) FlowRow(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { for ((v, t) in options) Chip(t, v == now) { onPick(v) } }
}

@Composable
fun Key(vararg items: Pair<Color, String>) = @OptIn(ExperimentalLayoutApi::class) FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
    for ((c, t) in items) Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).background(c)); Muted(t, Modifier.padding(start = 6.dp), 13) }
}

@Composable
fun Bar(vararg parts: Pair<Float, Color>) { val k = LocalInk.current
    Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp).height(14.dp).clip(RoundedCornerShape(7.dp)).background(k.soft), Arrangement.spacedBy(2.dp)) {
        val rest = 1f - parts.map { it.first }.sum()
        for ((f, c) in parts) if (f > 0.001f) Box(Modifier.weight(f).fillMaxHeight().background(c)); if (rest > 0.001f) Spacer(Modifier.weight(rest)) } }
