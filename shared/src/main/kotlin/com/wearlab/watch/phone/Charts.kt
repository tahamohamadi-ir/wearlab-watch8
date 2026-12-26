package com.wearlab.watch.phone

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wearlab.common.Words
import com.wearlab.common.daily.Daily
import com.wearlab.common.daily.Fix
import kotlin.math.abs
import kotlin.math.floor

/** Drawing in reading direction: x is measured from the reading start, so every chart mirrors itself in Persian. */
internal class Pen(val d: DrawScope, private val tm: TextMeasurer, val k: Ink) {
    val rtl = d.layoutDirection == LayoutDirection.Rtl; val w = d.size.width
    fun px(v: Dp) = with(d) { v.toPx() }
    fun x(v: Float) = if (rtl) w - v else v
    fun rect(c: Color, a: Float, y: Float, width: Float, h: Float, r: Float = 0f) = d.drawRoundRect(c, Offset(if (rtl) w - a - width else a, y), Size(width, maxOf(0f, h)), CornerRadius(r))
    fun line(c: Color, a: Float, y0: Float, b: Float, y1: Float, s: Float, dash: Boolean = false) = d.drawLine(c, Offset(x(a), y0), Offset(x(b), y1), s, pathEffect = if (dash) PathEffect.dashPathEffect(floatArrayOf(px(2.dp), px(3.dp))) else null)
    /** [at] 0 = text starts at x, 0.5 centred, 1 ends at x (in reading direction); y is the vertical middle. */
    fun text(s: String, a: Float, y: Float, at: Float = 0f, c: Color = k.mute, size: Int = 12, bold: Boolean = false) {
        val l = tm.measure(s, TextStyle(fontFamily = Vazir, fontSize = size.sp, color = c, fontWeight = if (bold) FontWeight.Medium else FontWeight.Normal), maxLines = 1)
        val left = if (rtl) w - a - l.size.width * (1 - at) else a - l.size.width * at
        d.drawText(l, topLeft = Offset(left.coerceIn(0f, maxOf(0f, w - l.size.width)), y - l.size.height / 2f))
    }
    fun path(p: List<Offset?>, c: Color, s: Float) {
        val q = Path(); var pen = false
        for (o in p) if (o == null) pen = false else { if (pen) q.lineTo(x(o.x), o.y) else q.moveTo(x(o.x), o.y); pen = true }
        d.drawPath(q, c, style = Stroke(s, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    fun dot(c: Color, a: Float, y: Float, r: Float) = d.drawCircle(c, r, Offset(x(a), y))
}

/** Own range at a moment, interpolated between the hourly values; null where an hour is not learned yet. */
fun bandAt(band: Array<DoubleArray?>, h: Double): DoubleArray? {
    val x = h - 0.5; val i = floor(x).toInt(); val f = x - i; val a = band[Math.floorMod(i, 24)]; val b = band[Math.floorMod(i + 1, 24)]
    if (a == null || b == null) return if (f < .5) a else b
    return doubleArrayOf(a[0] * (1 - f) + b[0] * f, a[1] * (1 - f) + b[1] * f)
}

private fun range(d: Data, day: IntRange): Pair<Double, Double> {
    val v = day.flatMap { x -> d.hr5(x).filter { !it.isNaN() } }; val b = d.r.band.filterNotNull()
    val lo = minOf(v.minOrNull() ?: 50.0, b.minOfOrNull { it[0] } ?: 50.0); val hi = maxOf(v.maxOrNull() ?: 110.0, b.maxOfOrNull { it[1] } ?: 110.0)
    return maxOf(30.0, lo - 5) to maxOf(lo + 40, hi + 5)
}

/** The signature of the app: one day from midnight downwards - sleep, activity and mood beside heart rate on the own range. */
@Composable
fun DayRibbon(d: Data, at: Int, onAt: (Int) -> Unit) {
    val k = LocalInk.current; val w = LocalWords.current; val tm = rememberTextMeasurer(); val t = d.today; val now = d.r.nowMin
    val hr = remember(d) { d.hr5(t) }; val (lo, hi) = remember(d) { range(d, t..t) }; val un = remember(d) { d.unworn(t) }
    val marks = d.ofDay.filter { it.e.type == "mood" || it.e.type == "log" || it.e.type == "breath" }
    Canvas(Modifier.fillMaxWidth().height(760.dp).semantics {
        contentDescription = w("نوار روز", "Day ribbon"); stateDescription = w.clock(at)
        progressBarRangeInfo = ProgressBarRangeInfo(at.toFloat(), 0f..maxOf(1, now).toFloat()); setProgress { onAt(it.toInt().coerceIn(0, now)); true }
    }.pointerInput(d) { detectTapGestures { onAt(((it.y - 8.dp.toPx()) / (size.height - 18.dp.toPx()) * 1440).toInt().coerceIn(0, maxOf(0, now - 1))) } }
        .pointerInput(d) { detectDragGesturesAfterLongPress { c, _ -> onAt(((c.position.y - 8.dp.toPx()) / (size.height - 18.dp.toPx()) * 1440).toInt().coerceIn(0, maxOf(0, now - 1))) } }) {
        val p = Pen(this, tm, k); val top = 8.dp.toPx(); val ph = (size.height - 18.dp.toPx()) / 1440f
        fun y(m: Double) = top + (m * ph).toFloat()
        val x0 = 118.dp.toPx(); val x1 = size.width - 12.dp.toPx()
        fun hx(v: Double) = x0 + ((v - lo) / (hi - lo)).coerceIn(0.0, 1.0).toFloat() * (x1 - x0)
        for (h in 0..24 step 3) { p.line(k.line, 44.dp.toPx(), y(h * 60.0), size.width, y(h * 60.0), 1.dp.toPx()); if (h < 24) p.text(w.clock(h * 60), 0f, y(h * 60.0), size = 13) }
        val a = ArrayList<Offset>(); val b = ArrayList<Offset>()
        for (q in 0..96) bandAt(d.r.band, q / 4.0)?.let { a += Offset(p.x(hx(it[1])), y(q * 15.0)); b += Offset(p.x(hx(it[0])), y(q * 15.0)) }
        if (a.size > 2) drawPath(Path().apply { moveTo(a[0].x, a[0].y); a.drop(1).forEach { lineTo(it.x, it.y) }; b.reversed().forEach { lineTo(it.x, it.y) }; close() }, k.band)
        // labels sit beside their mark, moved up or down when another one is already there
        val taken = ArrayList<Float>(); fun label(s: String, yy: Float) { val q = listOf(0f, 14f, -14f, 28f, -28f).map { yy + it.dp.toPx() }.firstOrNull { c -> taken.none { abs(it - c) < 13.dp.toPx() } } ?: return; taken += q; p.text(s, 68.dp.toPx(), q, c = k.ink, bold = true) }
        fun block(s: Int, e: Int, c: Color, label: String) { val yy = y(maxOf(0, s).toDouble()); val h = maxOf(8.dp.toPx(), (e - maxOf(0, s)) * ph); p.rect(c, 50.dp.toPx(), yy, 12.dp.toPx(), h, 4.dp.toPx()); label(label, yy + h / 2) }
        d.r.sleep[t]?.let { block(it.start, it.end, k.sleep, w("خواب", "Sleep")) }
        for (o in d.r.workouts.filter { it.day == t }) block(o.start, o.start + o.minutes, k.act, sportName(w, o.kind))
        for (e in d.ofDay) if (e.e.type == "focus") block(e.minute, e.minute + e.j.optInt("minutes"), k.mood, w("تمرکز", "Focus"))
        for (u in un) { p.rect(k.soft, x0, y(u[0].toDouble()), size.width - x0, (u[1] - u[0]) * ph); if (u[1] - u[0] >= 30) p.text(if (u[2] == 1) w("بدون داده", "no data") else w("روی مچ نبود", "not worn"), size.width - 8.dp.toPx(), y((u[0] + u[1]) / 2.0), 1f, size = 13) }
        val pts = ArrayList<Offset?>(); val out = ArrayList<Offset?>(); var last = -99
        for (i in 0 until 288) { if (hr[i].isNaN()) continue; val m = i * 5 + 2.5; val o = Offset(hx(hr[i]), y(m)); val q = bandAt(d.r.band, m / 60)
            if (i - last > 3) { pts += null; out += null }; pts += o; if (q != null && (hr[i] > q[1] || hr[i] < q[0])) out += o else out += null; last = i }
        p.path(pts, k.ink, 2.dp.toPx()); p.path(out, k.out, 3.dp.toPx())
        for (e in marks) { val yy = y(e.minute.toDouble()); val mood = e.e.type == "mood"
            p.dot(k.bg, 56.dp.toPx(), yy, 8.dp.toPx()); p.dot(if (mood) k.mood else k.ink, 56.dp.toPx(), yy, (if (mood) 7 else 5).dp.toPx())
            label(if (mood) "${w("تمرکز", "Focus")} ${w.num(e.j.optDouble("focus", 0.0))}" else markWord(w, e), yy) }
        for (r in d.r.rises) { val yy = y(r.start + r.minutes / 2.0); drawCircle(k.out, 7.dp.toPx(), Offset(p.x(56.dp.toPx()), yy), style = Stroke(2.5f.dp.toPx())); label(d.tagOf(r)?.let { tagWord(w, it.j.getString("tag")) } ?: w("؟", "?"), yy) }
        p.line(k.ink, 44.dp.toPx(), y(at.toDouble()), size.width, y(at.toDouble()), 1.5f.dp.toPx())
        hr[(at / 5).coerceIn(0, 287)].let { if (!it.isNaN()) { p.dot(k.bg, hx(it), y(at.toDouble()), 8.dp.toPx()); p.dot(k.ink, hx(it), y(at.toDouble()), 6.dp.toPx()) } }
    }
}

/** One value per day, newest at the reading end; dots outside the own range are marked. [average] draws the 7-day mean instead of the line. */
@Composable
fun DayLine(d: Data, v: List<Double?>, range: DoubleArray?, average: Boolean, sel: Int, height: Dp = 150.dp, name: String, onSel: (Int) -> Unit) {
    val k = LocalInk.current; val w = LocalWords.current; val tm = rememberTextMeasurer(); val n = minOf(42, d.n).coerceAtLeast(2); val off = d.n - n
    fun pick(px: Float, width: Float, rtl: Boolean, pad: Float, right: Float) = onSel((off + Math.round(((if (rtl) width - px else px) - pad) / (width - pad - right) * (n - 1))).coerceIn(maxOf(0, off), d.n - 1))
    Canvas(Modifier.fillMaxWidth().height(height).semantics { contentDescription = name }
        .pointerInput(d) { detectTapGestures { pick(it.x, size.width.toFloat(), layoutDirectionRtl(w), 8.dp.toPx(), 12.dp.toPx()) } }
        .pointerInput(d) { detectHorizontalDragGestures { c, _ -> c.consume(); pick(c.position.x, size.width.toFloat(), layoutDirectionRtl(w), 8.dp.toPx(), 12.dp.toPx()) } }) {
        val p = Pen(this, tm, k); val pad = 8.dp.toPx(); val right = 12.dp.toPx(); val bottom = 26.dp.toPx(); val topY = 10.dp.toPx()
        val a = List(n) { v.getOrNull(off + it) }; val all = a.filterNotNull() + (range?.toList() ?: emptyList())
        fun x(i: Int) = pad + i * (size.width - pad - right) / (n - 1)
        p.text(w.short(d.dayStart[maxOf(0, off)]), 0f, size.height - 8.dp.toPx()); p.text(d.lastDay(w), size.width, size.height - 8.dp.toPx(), 1f)
        if (all.isEmpty()) { p.text(w("هنوز داده‌ای نیست", "No data yet"), size.width / 2, size.height / 2 - 10.dp.toPx(), 0.5f, size = 14); return@Canvas }
        val mn = all.min(); val mx = all.max()
        fun y(q: Double) = topY + ((mx - q) / (mx - mn).coerceAtLeast(1e-6)).toFloat() * (size.height - bottom - topY - 6.dp.toPx())
        if (range != null) drawRect(k.band, Offset(0f, y(range[1])), Size(size.width, y(range[0]) - y(range[1])))
        val line = if (average) List(n) { i -> v.subList(maxOf(0, off + i - 6), off + i + 1).filterNotNull().let { if (it.size > 4) it.average() else null } } else a
        p.path(line.mapIndexed { i, q -> q?.let { Offset(x(i), y(it).coerceIn(0f, size.height)) } }, k.ink, if (average) 2.5f.dp.toPx() else 1.5f.dp.toPx())
        a.forEachIndexed { i, q -> if (q != null) { val o = !average && range != null && (q > range[1] || q < range[0]); p.dot(if (o) k.out else if (average) k.mute else k.ink, x(i), y(q), (if (o) 5 else if (average) 2 else 3).dp.toPx()) } }
        if (sel - off in 0 until n) p.line(k.ink, x(sel - off), 4.dp.toPx(), x(sel - off), size.height - bottom + 2.dp.toPx(), 1.dp.toPx(), true)
    }
}
private fun layoutDirectionRtl(w: Words) = w.fa

/** Last night downwards: moving minutes from the arm angle, heart rate on the own range. */
@Composable
fun NightChart(d: Data) {
    val s = d.r.sleep[d.today] ?: return; val k = LocalInk.current; val w = LocalWords.current; val tm = rememberTextMeasurer()
    val night = remember(d) { d.night(d.today)!! }; val a = s.start - 15; val b = s.end + 15; val o = d.today * Daily.DAY
    val hr = remember(d) { (a until b step 5).map { m -> (0 until 5).mapNotNull { j -> d.r.t.hr.getOrNull(o + m + j)?.takeIf { !it.isNaN() } }.let { if (it.isEmpty()) null else it.average() } } }
    val lo = minOf(hr.filterNotNull().minOrNull() ?: 45.0, d.r.band.take(9).filterNotNull().minOfOrNull { it[0] } ?: 45.0) - 3; val hi = maxOf(hr.filterNotNull().maxOrNull() ?: 75.0, d.r.band.take(9).filterNotNull().maxOfOrNull { it[1] } ?: 75.0) + 3
    Canvas(Modifier.fillMaxWidth().height(((b - a) * 0.72f).dp + 30.dp).semantics { contentDescription = w("خواب: زمان، حرکت و ضربان", "Sleep: timing, movement and heart rate") }) {
        val p = Pen(this, tm, k); val top = 30.dp.toPx(); val ph = (size.height - top) / (b - a)
        fun y(m: Int) = top + (m - a) * ph
        val x0 = size.width * 0.42f
        fun hx(v: Double) = x0 + ((v - lo) / (hi - lo)).toFloat() * (size.width - x0 - 8.dp.toPx())
        p.text(w("خواب و حرکت", "Sleep and movement"), 50.dp.toPx(), 10.dp.toPx()); p.text(w("ضربان", "Heart rate"), (x0 + size.width) / 2, 10.dp.toPx(), .5f)
        val up = ArrayList<Offset>(); val dn = ArrayList<Offset>()
        for (m in a..b step 15) bandAt(d.r.band, Math.floorMod(m, 1440) / 60.0)?.let { up += Offset(p.x(hx(it[1].coerceIn(lo, hi))), y(m)); dn += Offset(p.x(hx(it[0].coerceIn(lo, hi))), y(m)) }
        if (up.size > 2) drawPath(Path().apply { moveTo(up[0].x, up[0].y); up.drop(1).forEach { lineTo(it.x, it.y) }; dn.reversed().forEach { lineTo(it.x, it.y) }; close() }, k.band)
        for (h in Math.floorDiv(a, 60)..Math.floorDiv(b, 60)) if (h * 60 in a..b) { p.line(k.line, 44.dp.toPx(), y(h * 60), size.width, y(h * 60), 1.dp.toPx()); p.text(w.clock(h * 60), 0f, y(h * 60), size = 13) }
        p.rect(k.sleep, 50.dp.toPx(), y(s.start), 44.dp.toPx(), (s.end - s.start) * ph, 6.dp.toPx())
        for (r in night.restless) p.rect(k.bg.copy(alpha = .72f), 54.dp.toPx(), y(r[0]), 36.dp.toPx(), maxOf(1.5f.dp.toPx(), (r[1] - r[0]) * ph))
        val pts = ArrayList<Offset?>(); hr.forEachIndexed { i, v -> pts += v?.let { Offset(hx(it), y(a + i * 5 + 2)) } }; p.path(pts, k.ink, 2.dp.toPx())
    }
}

/** Bed and wake times of two weeks; even edges mean a regular rhythm. */
@Composable
fun NightsChart(d: Data) {
    val k = LocalInk.current; val w = LocalWords.current; val tm = rememberTextMeasurer(); val n = 14; val z = List(n) { d.r.sleep.getOrNull(d.n - n + it) }
    val a = minOf(-60, z.filterNotNull().minOfOrNull { it.start } ?: -60); val b = maxOf(540, z.filterNotNull().maxOfOrNull { it.end } ?: 540)
    Canvas(Modifier.fillMaxWidth().height(230.dp).semantics { contentDescription = w("ساعت خواب و بیداری، ۱۴ شب", "Bed and wake times, 14 nights") }) {
        val p = Pen(this, tm, k)
        fun y(m: Int) = 12.dp.toPx() + (m - a).toFloat() / (b - a) * (size.height - 40.dp.toPx())
        val x0 = 48.dp.toPx(); val cw = (size.width - x0) / n
        for (h in Math.floorDiv(a, 180) * 3..b / 60 step 3) if (h * 60 >= a) { p.line(k.line, x0 - 4.dp.toPx(), y(h * 60), size.width, y(h * 60), 1.dp.toPx()); p.text(w.clock(h * 60), 0f, y(h * 60), size = 13) }
        z.forEachIndexed { i, s -> if (s != null) p.rect(k.sleep.copy(alpha = if (i == n - 1) 1f else .6f), x0 + i * cw + 2.dp.toPx(), y(s.start), cw - 5.dp.toPx(), y(s.end) - y(s.start), 5.dp.toPx())
            if (i % 4 == 1 && d.n - n + i >= 0) p.text(w.short(d.dayStart[d.n - n + i]), x0 + i * cw + cw / 2, size.height - 8.dp.toPx(), .5f, size = 11) }
    }
}

@Composable
fun StepsChart(v: IntArray) {
    val k = LocalInk.current; val w = LocalWords.current; val tm = rememberTextMeasurer(); val mx = v.max()
    Canvas(Modifier.fillMaxWidth().height(170.dp).semantics { contentDescription = w("قدم در هر ساعت", "Steps per hour") }) {
        val p = Pen(this, tm, k); val base = size.height - 24.dp.toPx(); val cw = size.width / 24
        if (mx > 0) v.forEachIndexed { i, s -> if (s > 0) { val h = maxOf(2.dp.toPx(), s.toFloat() / mx * (base - 24.dp.toPx())); p.rect(k.act, i * cw + 1.5f.dp.toPx(), base - h, cw - 3.dp.toPx(), h, 4.dp.toPx()); if (s == mx) p.text(w.num(s), i * cw + cw / 2, base - h - 10.dp.toPx(), .5f, k.ink, 13, true) } }
        p.line(k.line, 0f, base, size.width, base, 1.dp.toPx()); for (h in 0..18 step 6) p.text(w.clock(h * 60), h * cw, size.height - 9.dp.toPx())
    }
}

/** Six weeks woven together: each column a day running down from midnight, colour = distance from the own usual. */
@Composable
fun Tapestry(d: Data, sleep: Boolean, sel: Int, onSel: (Int) -> Unit) {
    val k = LocalInk.current; val w = LocalWords.current; val tm = rememberTextMeasurer(); val n = 42; val tap = remember(d) { d.r.tapestry }
    Canvas(Modifier.fillMaxWidth().height(336.dp).semantics { contentDescription = w("شش هفته، ساعت به ساعت", "Six weeks, hour by hour") }.pointerInput(d) {
        fun pick(px: Float) = ((if (w.fa) size.width - px else px) - 42.dp.toPx()).let { onSel((d.n - n + (it / ((size.width - 42.dp.toPx()) / n)).toInt()).coerceIn(0, d.n - 1)) }
        detectTapGestures { pick(it.x) }
    }) {
        val p = Pen(this, tm, k); val x0 = 42.dp.toPx(); val cw = (size.width - x0) / n; val ch = (size.height - 36.dp.toPx()) / 24; val top = 4.dp.toPx(); val g = minOf(1.dp.toPx(), cw * .15f)
        for (h in 0..18 step 6) p.text(w.clock(h * 60), 0f, top + h * ch + 7.dp.toPx())
        for (c in 0 until n) { val day = d.n - n + c; val x = x0 + c * cw
            if (day < 0) { p.rect(k.soft.copy(alpha = .5f), x, top, cw - g, 24 * ch); continue }
            if (sleep) { p.rect(k.soft, x, top, cw - g, 24 * ch); fun s(a: Int, b: Int) { if (b > a) p.rect(k.sleep, x, top + a / 60f * ch, cw - g, (b - a) / 60f * ch, 2.dp.toPx()) }
                d.r.sleep[day]?.let { s(maxOf(0, it.start), it.end) }; d.r.sleep.getOrNull(day + 1)?.let { if (it.start < 0) s(1440 + it.start, minOf(1440, 1440 + it.end)) } }
            else for (h in 0 until 24) { val v = tap[day][h]; if (!v.isNaN()) p.rect(lerp(k.soft, if (v > 0) k.out else k.sleep, ((abs(v) - 2) / 13).coerceIn(0.0, 1.0).toFloat()), x, top + h * ch, cw - g, ch + .5f) }
            if (day in d.r.signDays) p.dot(k.out, x + cw / 2, size.height - 24.dp.toPx(), 3.dp.toPx())
            if (day == sel) drawRect(k.ink, Offset(if (p.rtl) size.width - x - cw else x, 1f), Size(cw, 24 * ch + 2 * top), style = Stroke(1.5f.dp.toPx()))
        }
        p.text(w.short(d.dayStart[maxOf(0, d.n - n)]), x0 + maxOf(0, n - d.n) * cw, size.height - 8.dp.toPx(), if (d.n >= n) 0f else .5f); p.text(d.lastDay(w), size.width, size.height - 8.dp.toPx(), 1f)
    }
}

@Composable
fun WorkoutLine(hr: List<Double>) { val k = LocalInk.current; val tm = rememberTextMeasurer(); val v = hr.filter { !it.isNaN() }; if (v.size < 3) return
    Canvas(Modifier.fillMaxWidth().height(90.dp)) { val p = Pen(this, tm, k); val mn = v.min(); val mx = v.max(); var last = -99; val pts = ArrayList<Offset?>()
        hr.forEachIndexed { i, q -> if (!q.isNaN()) { if (i - last > 5) pts += null; pts += Offset(i.toFloat() / (hr.size - 1) * size.width, 6.dp.toPx() + ((mx - q) / (mx - mn).coerceAtLeast(1.0)).toFloat() * (size.height - 12.dp.toPx())); last = i } }
        p.path(pts, k.out, 2.5f.dp.toPx()) } }

/** The route as a line only: no map is loaded, so no place leaves the phone. North is up, also in Persian. */
@Composable
fun RouteLine(r: List<Fix>) { val k = LocalInk.current; val w = LocalWords.current; val tm = rememberTextMeasurer(); if (r.size < 2) return
    Canvas(Modifier.fillMaxWidth().height(200.dp).semantics { contentDescription = w("خط مسیر، شمال بالا", "Route, north up") }) {
        val f = kotlin.math.cos(Math.toRadians(r[0].lat)); val m = 111_195.0 // metres per degree
        val xs = r.map { (it.lon - r[0].lon) * f * m }; val ys = r.map { (r[0].lat - it.lat) * m }; val pad = 14.dp.toPx(); val foot = 20.dp.toPx()
        val s = minOf((size.width - 2 * pad) / (xs.max() - xs.min()).coerceAtLeast(20.0), (size.height - 2 * pad - foot) / (ys.max() - ys.min()).coerceAtLeast(20.0)).toFloat()
        val ox = (size.width - (xs.max() - xs.min()).toFloat() * s) / 2; val oy = pad + (size.height - 2 * pad - foot - (ys.max() - ys.min()).toFloat() * s) / 2
        val p = xs.indices.map { Offset(ox + (xs[it] - xs.min()).toFloat() * s, oy + (ys[it] - ys.min()).toFloat() * s) }
        drawPath(Path().apply { moveTo(p[0].x, p[0].y); p.drop(1).forEach { lineTo(it.x, it.y) } }, k.act, style = Stroke(3.5f.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(k.soft, 7.dp.toPx(), p[0]); drawCircle(k.act, 5.dp.toPx(), p[0]); drawCircle(k.soft, 7.dp.toPx(), p.last()); drawCircle(k.ink, 5.dp.toPx(), p.last())
        val bar = listOf(20, 50, 100, 200, 500, 1000, 2000, 5000, 10_000, 20_000).lastOrNull { it * s < size.width / 3 } ?: 20
        drawLine(k.mute, Offset(pad, size.height - 6.dp.toPx()), Offset(pad + bar * s, size.height - 6.dp.toPx()), 2.dp.toPx())
        val t = tm.measure(if (bar < 1000) w("${w.num(bar)} متر", "$bar m") else w("${w.num(bar / 1000)} کیلومتر", "${bar / 1000} km"), TextStyle(fontFamily = Vazir, fontSize = 12.sp, color = k.mute)); drawText(t, topLeft = Offset(pad + bar * s + 8.dp.toPx(), size.height - 6.dp.toPx() - t.size.height / 2f))
    }
}
