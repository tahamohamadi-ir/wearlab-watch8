package com.wearlab.watch.phone

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wearlab.common.Words
import com.wearlab.common.daily.Daily
import com.wearlab.common.daily.DailyPlan
import com.wearlab.common.daily.Power

fun modeName(w: Words, m: DailyPlan.Mode) = when (m) { DailyPlan.Mode.SAVER -> w("کم‌مصرف", "Saver"); DailyPlan.Mode.BALANCED -> w("متعادل", "Balanced"); DailyPlan.Mode.DETAIL -> w("دقیق", "Detailed") }
private fun modeNote(w: Words, m: DailyPlan.Mode) = when (m) {
    DailyPlan.Mode.SAVER -> w("روز هر ۳۰ دقیقه یک بار ضربان؛ رسانایی پوست اندازه‌گیری نمی‌شود.", "By day, heart rate once every 30 minutes; skin conductance is not measured.")
    DailyPlan.Mode.BALANCED -> w("روز هر ۱۰ دقیقه یک بار ضربان و رسانایی پوست.", "By day, heart rate and skin conductance once every 10 minutes.")
    DailyPlan.Mode.DETAIL -> w("روز هر ۵ دقیقه یک بار؛ بیشترین مصرف.", "By day, once every 5 minutes; uses the most battery.")
} + w(" شب در هر سه حالت یکسان است تا شب‌ها قابل‌مقایسه بمانند.", " Nights are the same in all three, so they stay comparable.")

/** How long the watch lasts, from what it recorded itself, and the one choice that changes it. */
@Composable
fun BatteryScreen(d: Data?, s: Settings, a: Act) { val w = LocalWords.current; val plan = DailyPlan(s.night, s.day, mode = DailyPlan.Mode.of(s.mode))
    val lv = d?.r?.t?.battery; val now = d?.let { it.today * Daily.DAY + it.r.nowMin - 1 } ?: -1
    val last = if (lv == null) null else (now downTo maxOf(0, now - 1440)).firstOrNull { lv[it] >= 0 }
    if (lv == null || last == null) { Headline(w("باتری ساعت", "Watch battery")); Muted(w("ساعت در یک روز گذشته میزان باتری را نفرستاده است.", "The watch has not sent its battery level in the past day.")) }
    else { val level = lv[last]; val rate = Power.rate(lv, last)
        Muted(w("باتری ساعت در ${w.clock(last % Daily.DAY)}", "Watch battery at ${w.clock(last % Daily.DAY)}"))
        Headline(w("${w.num(level)}٪", "$level%") + (rate?.let { w("، حدود ${w.num(Power.hoursLeft(level, it))} ساعت دیگر", ", about ${w.num(Power.hoursLeft(level, it))} h left") } ?: ""))
        Muted(rate?.let { w("با سرعت چند ساعت گذشته: ${w.num(it, 1)}٪ در ساعت.", "At the pace of the past hours: ${w.num(it, 1)}% per hour.") } ?: w("تخمین وقتی می‌آید که ساعت دست‌کم یک ساعت دور از شارژر بوده باشد.", "An estimate appears once the watch has been off the charger for at least an hour."))
        BatteryChart(d, last)
        val from = maxOf(0, last - 7 * Daily.DAY); val nt = Power.drain(lv, from, last) { plan.isNight(it % Daily.DAY) }; val dy = Power.drain(lv, from, last) { !plan.isNight(it % Daily.DAY) }
        if (nt != null || dy != null) { H3(w("مصرف در هفت روز گذشته", "Use over the past seven days"))
            dy?.let { Line(w("روز", "Day"), value = w("${w.num(it, 1)}٪ در ساعت", "${w.num(it, 1)}% per hour")) }; nt?.let { Line(w("شب، ۲۲ تا ۹", "Night, 22:00 to 9:00"), value = w("${w.num(it, 1)}٪ در ساعت", "${w.num(it, 1)}% per hour")) }
            if (nt != null && dy != null) Line(w("یک شبانه‌روز کامل", "A whole day and night"), w("از همین دو عدد حساب شده", "computed from these two"), w("${w.num(nt * 11 + dy * 13)}٪", "${w.num(nt * 11 + dy * 13)}%")) }
    }
    if (d?.viewer == true) return
    Spacer(Modifier.height(16.dp)); Choice(w("حالت اندازه‌گیری", "Measuring mode"), DailyPlan.Mode.entries.map { it.key to modeName(w, it) }, s.mode) { a.settings(s.copy(mode = it)) }
    Muted(modeNote(w, plan.mode), size = 14)
    Card { Text(w("چه چیزی خودکار است", "What happens by itself"), fontWeight = FontWeight.Bold)
        Muted(w("اگر باتری تا صبح نمی‌کشد، ساعت روز را کمتر اندازه می‌گیرد تا شب از دست نرود. زیر ۲۰٪ سنسور نوری خاموش می‌شود؛ قدم و حرکت ادامه دارد. وقتی ساعت روی مچ نیست تقریباً چیزی مصرف نمی‌شود.", "If the battery would not last until morning, the watch measures the day less so the night is not lost. Below 20% the optical sensor rests; steps and movement go on. Off the wrist almost nothing is used."), size = 14)
        Text(w("بزرگ‌ترین صرفه‌جویی معمولاً بیرون از این اپ است", "The largest saving is usually outside this app"), Modifier.padding(top = 10.dp), fontWeight = FontWeight.Bold)
        Muted(w("صفحه‌ی همیشه‌روشن معمولاً از خود پایش بیشتر مصرف می‌کند. روی ساعت: تنظیمات، صفحه‌نمایش، Always On Display.", "The always-on display usually uses more than the monitoring. On the watch: Settings, Display, Always On Display."), size = 14) }
}

/** Two days of the level; charging in the activity colour, gaps stay gaps. */
@Composable
private fun BatteryChart(d: Data, end: Int) { val k = LocalInk.current; val w = LocalWords.current; val tm = rememberTextMeasurer(); val lv = d.r.t.battery; val a = end - 2 * Daily.DAY
    Canvas(Modifier.fillMaxWidth().padding(top = 14.dp).height(170.dp).semantics { contentDescription = w("باتری ساعت، دو روز", "Watch battery, two days") }) {
        val p = Pen(this, tm, k); val x0 = 40.dp.toPx(); val base = size.height - 24.dp.toPx(); val top = 8.dp.toPx()
        fun x(i: Int) = x0 + (i - a).toFloat() / (2 * Daily.DAY) * (size.width - x0 - 6.dp.toPx())
        fun y(v: Int) = base - v / 100f * (base - top)
        for (v in listOf(0, 50, 100)) { p.line(k.line, x0, y(v), size.width, y(v), 1.dp.toPx()); p.text(w.num(v), 0f, y(v)) }
        for (i in a..end) if (Math.floorMod(i, 720) == 0) p.text(if (Math.floorMod(i, Daily.DAY) == 0) w.short(d.dayStart[Math.floorDiv(i, Daily.DAY).coerceIn(0, d.n)]).let { s -> if (i < 0) "" else s } else w.clock(720), x(i), size.height - 8.dp.toPx(), .5f, size = 11)
        var q = -1; for (i in maxOf(0, a)..end) if (lv[i] >= 0) { if (q >= 0 && i - q <= 40) p.line(if (lv[i] > lv[q]) k.act else k.ink, x(q), y(lv[q]), x(i), y(lv[i]), 2.5f.dp.toPx()); q = i }
        if (q >= 0) p.dot(k.ink, x(q), y(lv[q]), 4.dp.toPx())
    }
    Key(k.act to w("در حال شارژ", "charging"))
}
