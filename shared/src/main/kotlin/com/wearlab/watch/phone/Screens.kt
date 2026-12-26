package com.wearlab.watch.phone

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wearlab.common.Words
import com.wearlab.common.daily.Daily
import com.wearlab.common.daily.Daily.State
import com.wearlab.common.daily.DailyPlan
import com.wearlab.common.daily.Workout
import kotlin.math.abs
import kotlin.math.roundToInt

class Act(
    val go: (String) -> Unit, val tag: (Data, Daily.Rise, String) -> Unit, val mood: (Int, Int, Int) -> Unit, val day: (Int) -> Unit, val pull: () -> Unit, val settings: (Settings) -> Unit,
    val backup: () -> Unit, val restore: () -> Unit, val deleteAll: () -> Unit, val export: () -> Unit = {},
)

val TAGS = listOf("coffee" to ("قهوه" to "Coffee"), "work" to ("کار فشرده" to "Busy work"), "worry" to ("نگرانی" to "Worry"), "heat" to ("گرما" to "Heat"), "good" to ("خبر خوب" to "Good news"), "unsure" to ("یادم نیست" to "Not sure"))
fun tagWord(w: Words, k: String) = TAGS.firstOrNull { it.first == k }?.second?.let { w(it.first, it.second) } ?: k

/** One sentence from the verdicts: what left the own range, or that nothing did. Null while nothing can be judged. */
fun verdict(w: Words, d: Data, ms: List<Metric>): String? {
    val j = ms.associateWith { d.r.judged.getValue(it.key) }; val judged = j.filterValues { it.state in setOf(State.USUAL, State.ABOVE, State.BELOW) }
    if (judged.isEmpty()) return null
    val out = judged.filterValues { it.state != State.USUAL }.entries.toList()
    val some = judged.size < ms.size // what was not measured, or is still being learned, is not called usual
    if (out.isEmpty()) return if (some) w("آنچه اندازه‌گیری شد مثل همیشه بود.", "What was measured was as usual.") else if (d.past) w("خواب و بدن شما آن شب مثل همیشه بود.", "Your sleep and body that night were as usual.") else w("خواب و بدن شما دیشب مثل همیشه بود.", "Your sleep and body last night were as usual.")
    return out.mapIndexed { i, (m, v) -> (if (i == 0 || w.fa) m.title(w) else m.title(w).replaceFirstChar { it.lowercase() }) + " " + stateWord(w, v.state) }.joinToString(w("، ", ", ")) + if (out.size == judged.size) "." else if (some) w("؛ بقیه‌ی اندازه‌ها مثل همیشه.", "; the other measured values as usual.") else w("؛ بقیه مثل همیشه.", "; the rest as usual.")
}

private fun learning(w: Words, d: Data) = w("محدوده‌ی معمول شما بعد از ${w.num(Daily.MIN_NIGHTS)} شب ساخته می‌شود. ${if (d.past) "تا آن روز" else "تا حالا"} ${w.num(d.nights)} شب.", "Your usual range appears after ${Daily.MIN_NIGHTS} nights. ${d.nights} ${if (d.past) "by that day" else "so far"}.")

@Composable
fun Empty(a: Act, s: Settings) { val w = LocalWords.current
    Muted(w("اپ گوشی آماده است", "The phone app is ready")); Headline(w("هنوز چیزی از ساعت نرسیده", "Nothing has arrived from the watch yet"))
    Muted(w("روی ساعت WearLab را باز کنید و «روشن کردن» را بزنید. ساعت خودش هر یک ساعت داده را می‌فرستد؛ برای همین الان، در منوی ساعت «ارسال به گوشی» را بزنید.", "Open WearLab on the watch and tap Turn on. The watch sends by itself about every hour; to do it now, tap Send to phone in the watch menu."))
    Big(w("دیدن اپ با داده‌ی نمونه", "See the app with sample data")) { a.settings(s.copy(demo = true)) }
    Muted(w("داده‌ی نمونه شبیه‌سازی است و با داده‌ی شما قاطی نمی‌شود.", "Sample data are simulated and never mixed with yours."), Modifier.padding(top = 10.dp), 14)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Today(d: Data, a: Act, pull: PullUi, at: Int, onAt: (Int) -> Unit, open: (Draft) -> Unit) { val w = LocalWords.current; val k = LocalInk.current; val r = d.r; val rise = r.rises.lastOrNull()
    val sum = verdict(w, d, listOf(Metric.SLEEP, Metric.NIGHT_HR, Metric.HRV, Metric.SKIN))
    Headline(when {
        !d.hasToday -> if (d.past) w("از این روز داده‌ای نیست", "No data from this day") else w("امروز هنوز داده‌ای نرسیده", "Nothing from today yet")
        rise != null -> w("ساعت ${w.clock(rise.start)} ضربانتان بدون فعالیت بالا رفت", "At ${w.clock(rise.start)} your heart rate rose without activity")
        sum == null -> w("در حال شناختن معمول شما", "Learning what is usual for you")
        else -> sum
    })
    Muted(when {
        !d.hasToday -> if (d.past) w("ساعت در این روز چیزی ثبت نکرده یا هنوز نفرستاده است.", "The watch recorded nothing on this day or has not sent it.") else w("با رسیدن داده‌ی ساعت این صفحه پر می‌شود.", "This page fills when the watch sends.")
        rise != null -> w("${w.num(rise.minutes)} دقیقه، حدود ${w.num(rise.aboveBpm)} ضربان بالاتر از معمول آن ساعت. ", "${rise.minutes} minutes, about ${w.num(rise.aboveBpm)} beats above your usual for that hour. ") + (sum ?: "")
        sum == null -> learning(w, d)
        d.past -> w("ساعت ${w.num(r.wornShare[d.today] * 100)}٪ این روز روی مچ بود.", "The watch was worn for ${w.num(r.wornShare[d.today] * 100)}% of this day.")
        else -> w("داده تا ${w.clock(r.nowMin - 1)} رسیده؛ ساعت ${w.num(r.wornShare[d.today] * 100)}٪ این مدت روی مچ بود.", "Data up to ${w.clock(r.nowMin - 1)}; the watch was worn for ${w.num(r.wornShare[d.today] * 100)}% of that time.")
    }, Modifier.padding(bottom = 6.dp))
    if (!d.past && !d.demo && !d.viewer) WatchLine(d, pull, System.currentTimeMillis(), { a.go("battery") }, a.pull)
    if (!d.viewer) for (x in r.rises.filter { d.tagOf(it) == null }.takeLast(2)) Card {
        Text(w("ساعت ${w.clock(x.start)} چه خبر بود؟", "What was going on at ${w.clock(x.start)}?"), fontWeight = FontWeight.Bold)
        FlowRow(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { for ((key, t) in TAGS) Chip(w(t.first, t.second), false) { a.tag(d, x, key) } }
        if (d.demo) Muted(w("در حالت نمونه ثبت نمی‌شود.", "Nothing is saved in sample mode."), Modifier.padding(top = 8.dp), 14)
    }
    val hr = remember(d) { d.hr5(d.today) }; val v = hr[(at / 5).coerceIn(0, 287)]; val b = bandAt(r.band, at / 60.0); val o = b != null && !v.isNaN() && (v.roundToInt() > b[1].roundToInt() || v.roundToInt() < b[0].roundToInt()) // as shown, so 64 is never "outside 64 to 77"
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(w.num(v), Modifier.widthIn(min = 76.dp), fontSize = 40.sp, lineHeight = 48.sp, fontWeight = FontWeight.Light, color = if (o) k.out else k.ink)
        Column { Text(w.clock(at), fontWeight = FontWeight.Bold); Muted((if (v.isNaN()) w("اندازه‌گیری نشده", "not measured") else w("ضربان در دقیقه", "beats per minute")) + (b?.let { w("، معمول این ساعت ", ", usual now ") + w.num(it[0]) + w(" تا ", "–") + w.num(it[1]) } ?: ""), size = 13) }
    }
    DayRibbon(d, at, onAt)
    if (b != null) Key(k.band to w("محدوده‌ی معمول شما", "your usual range"), k.out to w("خارج از معمول", "outside usual"))
    EntryList(d, open)
    H3(if (d.past) w("این روز نسبت به معمول شما تا آن وقت", "This day against your usual until then") else w("امروز نسبت به خودتان", "Today against your own usual"))
    for (m in listOf(Metric.SLEEP, Metric.NIGHT_HR, Metric.HRV, Metric.STEPS)) MetricRow(m, r.judged.getValue(m.key))
    d.calories?.let { Line(if (d.past) w("کالری این روز", "Energy of this day") else w("کالری امروز", "Energy today"), w("برآورد Health Services ساعت", "Estimated by the watch's Health Services"), "${w.num(it)} kcal") }
}

@Composable
private fun TrendCap(d: Data, title: String, v: List<Double?>, sel: Int, m: Metric) { val w = LocalWords.current; val x = v[sel]; Caption(title, strong(w.short(d.dayStart[sel]) + "  ", if (x == null) "–" else m.full(w, x))) }

@Composable
fun Heart(d: Data) { val w = LocalWords.current; val r = d.r; val h = r.hrvTrend; var sel by remember(d.n) { mutableIntStateOf(d.today) }
    Muted(if (d.past) w("شش هفته تا ${w.short(d.dayStart[d.today])}", "Six weeks up to ${w.short(d.dayStart[d.today])}") else w("شش هفته‌ی گذشته", "The past six weeks"))
    val wf = if (d.past) "در آن هفته" else "این هفته"; val we = if (d.past) "that week" else "this week"
    Headline(when (h.state) { State.USUAL -> w("HRV $wf در محدوده‌ی همیشگی است", "Your HRV is in its usual range $we"); State.ABOVE -> w("HRV $wf بالاتر از معمول شماست", "Your HRV is above your usual $we")
        State.BELOW -> w("HRV $wf پایین‌تر از معمول شماست", "Your HRV is below your usual $we"); else -> w("برای دیدن روند HRV چند شب دیگر لازم است", "A few more nights are needed to see an HRV trend") })
    if (h.state == State.LEARNING) Muted(learning(w, d)) else if (r.signDays.isNotEmpty()) Muted(r.signDays.last().let { x -> w("در ${w.short(d.dayStart[x])} دو شب پیاپی چند نشانه با هم از معمول بیرون رفت.", "Around ${w.short(d.dayStart[x])} several signs left your usual on two nights in a row.") + if (d.viewer) "" else w(" جزئیات در روندها.", " Details are in Trends.") })
    val nr = r.judged.getValue("night_hr").range
    TrendCap(d, w("ضربان شبانه", "Overnight heart rate"), r.nightHr, sel, Metric.NIGHT_HR); DayLine(d, r.nightHr, if (nr.ready) doubleArrayOf(nr.lo, nr.hi) else null, false, sel, name = w("ضربان شبانه، روز به روز", "Overnight heart rate by day")) { sel = it }
    TrendCap(d, w("تغییرپذیری ضربان (HRV)", "Heart rate variability"), r.hrv, sel, Metric.HRV); DayLine(d, r.hrv, if (h.state != State.LEARNING) doubleArrayOf(h.lo, h.hi) else null, true, sel, name = w("HRV، روز به روز", "HRV by day")) { sel = it }
    if (h.state != State.LEARNING) Muted(w("خط پررنگ میانگین ۷ شب است: ${w.num(h.weekMs)} میلی‌ثانیه. یک شبِ تنها معنای زیادی ندارد؛ تغییر وقتی مهم است که میانگین از باند بیرون برود.", "The bold line is the 7-night average: ${w.num(h.weekMs)} ms. One night alone means little; a change matters when the average leaves the band."), size = 14)
    H3(if (d.past) w("آن شب", "That night") else w("دیشب", "Last night")); for (m in listOf(Metric.REST_HR, Metric.NIGHT_HR, Metric.HRV)) MetricRow(m, r.judged.getValue(m.key))
    Card { Muted(w("این‌ها از سنسور نوری مچ می‌آیند، نه نوار قلب. اپ ریتم نامنظم را تشخیص نمی‌دهد.", "These come from the optical wrist sensor, not an ECG. The app does not detect irregular rhythms."), size = 14) }
}

@Composable
fun SleepScreen(d: Data) { val w = LocalWords.current; val r = d.r; val s = r.sleep[d.today]; val j = r.judged.getValue("sleep_min")
    if (s == null) { Headline((if (d.past) w("خوابی برای آن شب ثبت نشده", "No sleep recorded for that night") else w("خوابی برای دیشب ثبت نشده", "No sleep recorded for last night"))); Muted(w("برای تشخیص خواب، ساعت باید شب روی مچ باشد و دست‌کم دو ساعت بی‌حرکتی ببیند.", "To find sleep the watch must be worn at night and see at least two still hours.")) }
    else {
        Headline(w.dur(s.asleepMin) + (stateWord(w, j.state).let { if (it.isEmpty()) w(" خواب", " asleep") else w(" خواب، $it", " asleep, $it") }))
        Muted(w("از ${w.clock(s.start)} تا ${w.clock(s.end)}. زمان خواب از بی‌حرکتی و زاویه‌ی دست برآورد شده و هنوز روی شب‌های واقعی شما سنجیده نشده است. مراحل خواب هنوز وصل نیست.", "From ${w.clock(s.start)} to ${w.clock(s.end)}. Timing is estimated from stillness and arm angle and has not been checked on your real nights yet. Sleep stages are not connected yet."))
        Spacer(Modifier.height(8.dp)); NightChart(d); Key(LocalInk.current.sleep to w("بی‌حرکت", "still"), LocalInk.current.band to w("ضربان معمول", "usual heart rate"))
    }
    H3(if (d.past) w("بدن شما آن شب", "Your body that night") else w("بدن شما دیشب", "Your body last night")); for (m in listOf(Metric.NIGHT_HR, Metric.HRV, Metric.SKIN)) MetricRow(m, r.judged.getValue(m.key))
    H3(w("نظم خواب، ۱۴ شب", "Sleep regularity, 14 nights"))
    r.sri?.let { Row(verticalAlignment = Alignment.CenterVertically) { Text(w.num(it), fontSize = 48.sp, lineHeight = 58.sp, fontWeight = FontWeight.Light); Muted(w("از ۱۰۰؛ ۱۰۰ یعنی هر شب دقیقاً یک ساعت", "of 100; 100 means the same times every night"), Modifier.padding(start = 12.dp), 14) } }
        ?: Muted(w("بعد از حدود یک هفته داده‌ی پیوسته محاسبه می‌شود.", "Computed after about a week of continuous data."))
    NightsChart(d)
    val wk = r.sleepMin.takeLast(7).filterNotNull(); if (wk.size >= 3) { H3(if (d.past) w("هفت شب تا این روز", "Seven nights up to this day") else w("این هفته", "This week")); val m = wk.average().roundToInt(); val med = j.range.median
        Muted(w("میانگین ${w.dur(m)} در شب", "${w.dur(m)} a night on average") + if (med.isNaN()) "." else abs(m - med.roundToInt()).let { x -> if (x < 5) w("، مثل معمول خودتان.", ", like your usual.") else if (m < med) w("، ${w.dur(x)} کمتر از معمول خودتان.", ", ${w.dur(x)} less than your usual.") else w("، ${w.dur(x)} بیشتر از معمول خودتان.", ", ${w.dur(x)} more than your usual.") }) }
}

@Composable
fun Activity(d: Data, goal: Int = 0) { val w = LocalWords.current; val k = LocalInk.current; val r = d.r; val st = r.steps[d.today]; val wk = r.active.takeLast(7); val mo = wk.sumOf { it.moderate }; val vi = wk.sumOf { it.vigorous * 2 }; val tw = r.workouts.filter { it.day == d.today }
    val list = r.workouts.takeLast(6).reversed(); var open by remember(d) { mutableIntStateOf(list.indexOfFirst { it.day == d.today && it.rec != null }) } // one started today is open at once
    Headline((st?.let { w("${w.num(it)} قدم", "${w.num(it)} steps") } ?: (if (d.past) w("از این روز قدمی ثبت نشده", "No steps recorded this day") else w("هنوز قدمی برای امروز نیست", "No steps for today yet"))) + when { tw.isEmpty() -> ""; tw.all { it.kind == "run" } && tw.size == 1 -> w(" و یک دویدن", " and a run"); tw.all { it.kind == "walk" } -> w(" و ${w.num(tw.size)} پیاده‌روی", if (tw.size == 1) " and a walk" else " and ${tw.size} walks"); else -> w(" و ${w.num(tw.size)} ورزش", if (tw.size == 1) " and a workout" else " and ${tw.size} workouts") })
    if (goal > 0 && st != null) { Bar((st / goal).toFloat().coerceIn(0f, 1f) to k.act); Muted(if (st >= goal) w("از هدف ${w.num(goal)} قدم گذشت.", "Past your goal of ${w.num(goal)} steps.") else w("${w.num(goal - st)} قدم تا هدف ${w.num(goal)}", "${w.num(goal - st)} steps to your goal of ${w.num(goal)}"), size = 14) }
    r.judged.getValue("steps").let { if (it.range.ready) Muted(w("یک روز معمولی شما ${w.num(Math.round(it.range.median / 100) * 100.0)} قدم است.", "An ordinary day of yours has ${w.num(Math.round(it.range.median / 100) * 100.0)} steps.")) }
    StepsChart(remember(d) { d.stepsByHour(d.today) })
    val tot = maxOf(150, mo + vi).toFloat()
    Caption(w("دقیقه‌های فعال، ۷ روز", "Active minutes, 7 days"), strong("", w.num(mo + vi), w(" از ۱۵۰", " of 150"))); Bar(mo / tot to k.act, vi / tot to k.sleep)
    Key(k.act to w("متوسط ", "moderate ") + w.num(mo), k.sleep to w("شدید، دو برابر حساب می‌شود ", "vigorous, counted double ") + w.num(vi))
    Muted(w("مرز ۱۵۰ دقیقه در هفته توصیه‌ی سازمان جهانی بهداشت است. دقیقه‌ها از سرعت قدم حساب می‌شوند، پس دوچرخه و وزنه در آن نیست، حتی اگر روی ساعت ثبتشان کرده باشید.", "150 minutes a week is the World Health Organization guideline. Minutes are counted from step rate, so cycling and weights are not included, even when recorded on the watch."), Modifier.padding(top = 6.dp), 14)
    if (d.n >= 28) { val l7 = r.load.takeLast(7).average(); val l28 = r.load.takeLast(28).average()
        Caption(w("بار تمرین", "Training load"), strong("", w.num(l7), w(" در روز، این ۷ روز", " a day, these 7 days")))
        Muted(w("میانگین چهار هفته ${w.num(l28)} است. ", "Your four-week average is ${w.num(l28)}. ") + if (l28 < 1) "" else if (abs(l7 / l28 - 1) < .2) w("این هفته شبیه همیشه است.", "This week is much like usual.") else if (l7 < l28) w("این هفته سبک‌تر است.", "This week is lighter.") else w("این هفته سنگین‌تر است.", "This week is heavier."), size = 14) }
    H3(w("ورزش‌ها", "Workouts"))
    if (list.isEmpty()) Muted(w("راه رفتنِ ده دقیقه یا بیشتر خودش اینجا می‌آید. برای مسافت و مسیر، ورزش را از منوی ساعت شروع کنید.", "Walking for ten minutes or more appears here by itself. For distance and route, start a workout in the watch menu."))
    list.forEachIndexed { i, x -> Line("${sportName(w, x.kind)}${w("، ", ", ")}${x.rec?.meters?.takeIf { it >= 50 }?.let { distance(w, it) } ?: w.dur(x.minutes)}", (if (x.day == d.today && !d.past) w("امروز", "Today") else w.weekday(d.dayStart[x.day])) + " " + w.clock(x.start) + if (x.rec == null) w("، از روی قدم‌ها", ", found from steps") else "", if (x.hrMean.isNaN()) "" else "${w.num(x.hrMean)} bpm") { open = if (open == i) -1 else i }; if (open == i) WorkoutCard(x, d) }
}

@Composable
private fun WorkoutCard(x: Workout, d: Data) { val w = LocalWords.current; val k = LocalInk.current; Card {
    x.rec?.let { r -> if (r.route.size > 1) { RouteLine(r.route); Muted(w("فقط خط مسیر؛ نقشه‌ای از اینترنت گرفته نمی‌شود.", "The route line only; no map is loaded from the internet."), Modifier.padding(bottom = 6.dp), 13) }
        Text(listOfNotNull(w("زمان ", "Time ") + w.dur((r.activeSec + 30) / 60), r.pace?.let { p -> val q = p.roundToInt(); if (r.kind == "bike") w("سرعت ${w.num(3600 / p, 1)} کیلومتر در ساعت", "speed ${w.num(3600 / p, 1)} km/h") else w("هر کیلومتر ${w.num(q / 60)}:${w.two(q % 60)}", "${q / 60}:${w.two(q % 60)} per km") }, r.kcal?.let { "\u2066${w.num(it)} kcal\u2069" }).joinToString(w("، ", ", ")), fontSize = 15.sp) }
    if (x.hr.count { !it.isNaN() } < 3) Muted(w("ضربان این تمرین اندازه‌گیری نشده است.", "Heart rate was not measured during this one."), size = 14)
    else { WorkoutLine(x.hr); val t = maxOf(1, x.zones.sum()).toFloat()
        Muted("${w("بیشینه", "Max")} ${w.num(x.hrMax)} bpm   ${w("بار", "Load")} ${w.num(x.load)}", size = 14)
        if (x.zones.sum() > 0) { Bar(*x.zones.mapIndexed { i, z -> z / t to androidx.compose.ui.graphics.lerp(k.band, k.out, (i + 1) / 5f) }.toTypedArray()); Muted(x.zones.withIndex().filter { it.value > 0 }.joinToString("   ") { "${w("ناحیه‌ی", "Zone")} ${w.num(it.index + 1)}: ${w.dur(it.value)}" }, size = 13) }
        if (!d.hrMaxSet) Muted(w("ناحیه‌ها با بیشینه‌ی فرضی ۱۹۰ حساب شده‌اند؛ مقدار خودتان را در تنظیمات بگذارید.", "Zones assume a maximum of 190; set your own in Settings."), Modifier.padding(top = 4.dp), 13) } } }

@Composable
fun Mind(d: Data, a: Act) { val w = LocalWords.current; val names = listOf(w("تمرکز", "Focus"), w("فشار", "Stress"), w("حال", "Mood")); val v = rememberSaveable { mutableStateOf(listOf(5, 5, 5)) }; var saved by rememberSaveable { mutableStateOf(false) }; var sel by remember(d.n) { mutableIntStateOf(d.today) }; val k = LocalInk.current
    if (d.viewer) Headline(w("حال و تمرکز", "Mood and focus")) else {
    Muted(w.date(d.dayStart[d.today])); Headline(w("الان چطورید؟", "How are you right now?")); Muted(w("سه لغزنده، حدود ده ثانیه. روزی که ثبت نمی‌کنید فقط خالی می‌ماند.", "Three sliders, about ten seconds. A day you skip simply stays blank."))
    names.forEachIndexed { i, n -> Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.SpaceBetween) { Text(n); Text(w.num(v.value[i]), fontSize = 22.sp, fontWeight = FontWeight.Bold) }
        Slider(v.value[i].toFloat(), { x -> v.value = v.value.toMutableList().also { it[i] = x.roundToInt() }; saved = false }, Modifier.semantics { contentDescription = n }, valueRange = 0f..10f, steps = 9, colors = SliderDefaults.colors(thumbColor = k.mood, activeTrackColor = k.mood, inactiveTrackColor = k.line, activeTickColor = k.mood, inactiveTickColor = k.line)) }
    Big(if (saved) w("ثبت شد", "Saved") else w("ثبت", "Save"), !saved && !d.demo) { a.mood(v.value[0], v.value[1], v.value[2]); saved = true }
    if (saved) Muted(w("برای اصلاح یا حذف: صفحه‌ی امروز، ثبت‌های امروز.", "To correct or delete it: Today, Today’s entries."), Modifier.padding(top = 6.dp), 14)
    if (d.demo) Muted(w("در حالت نمونه ثبت نمی‌شود.", "Nothing is saved in sample mode."), Modifier.padding(top = 6.dp), 14)
    }
    val f = d.mood["focus"] ?: List(d.n) { null }
    Caption(w("تمرکز، شش هفته", "Focus, six weeks"), strong(w.short(d.dayStart[sel]) + "  ", f[sel]?.let { w.num(it, 1) } ?: "–")); DayLine(d, f, null, true, sel, 120.dp, w("تمرکز، روز به روز", "Focus by day")) { sel = it }
    val ft = d.entries.filter { it.e.type == "focus" && it.day in d.today - 6..d.today }
    if (ft.isNotEmpty()) Line(w("زمان تمرکز، ۷ روز", "Focus time, 7 days"), w("${w.num(ft.size)} بار", if (ft.size == 1) "once" else "${ft.size} times"), w.dur(ft.sumOf { it.j.optInt("minutes") }))
    H3(w("چه چیزهایی با هم می‌آیند", "What goes together")); val days = f.count { it != null }
    if (d.r.together.isEmpty()) Muted(if (days < 21) w("بعد از ۲۱ روز ثبت حال محاسبه می‌شود؛ تا حالا ${w.num(days)}.", "Computed after 21 days with a mood check; $days so far.") else w("در داده‌ی شما هنوز رابطه‌ی روشنی دیده نمی‌شود. این هم یک نتیجه است.", "No clear relation shows in your data yet. That is a result too."))
    else { Muted(w("از ${w.num(days)} روز و ${w.num(d.r.together[0].tested)} جفت بررسی‌شده. هم‌زمانی است، نه علت؛ و از هر ده مورد حدود یکی ممکن است تصادفی باشد.", "From $days days and ${d.r.together[0].tested} pairs tested. Together, not because of; about one in ten may be chance."), Modifier.padding(bottom = 6.dp), 14)
        for (t in d.r.together) { val x = when (t.x) { "sleep_min" -> w("خواب بیشتر", "sleeping longer"); "hrv" -> w("HRV بالاتر", "higher HRV"); "night_hr" -> w("ضربان شبانه‌ی بالاتر", "a higher overnight heart rate"); "bedtime" -> w("دیرتر خوابیدن", "going to bed later"); "skin_temp" -> w("دمای پوست بالاتر", "a higher skin temperature"); else -> w("قدم بیشترِ روز قبل", "more steps the day before") }
            val y = when (t.y) { "focus" -> w("تمرکز", "focus"); "mood" -> w("حال", "mood"); "fatigue" -> w("خستگی", "fatigue"); else -> w("فشار", "stress") }
            Line(w("با $x، $y ${if (t.rho > 0) "بالاتر" else "پایین‌تر"} است", "With $x, $y is ${if (t.rho > 0) "higher" else "lower"}"), (if (abs(t.rho) > .6) w("رابطه‌ی قوی", "strong") else if (abs(t.rho) > .4) w("رابطه‌ی متوسط", "moderate") else w("رابطه‌ی ضعیف", "weak")) + w("، ", ", ") + "\u2066ρ = ${w.num(t.rho, 2)}\u2069") } }
    if (!d.viewer) { H3(w("آزمون‌های کوتاه", "Short tasks")); Line("Stroop · CPT", w("روی ساعت: منو، پژوهش، Attention study؛ ۱۳ دقیقه", "On the watch: Menu, Research, Attention study; 13 minutes")) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Trends(d: Data, a: Act) { val w = LocalWords.current; val k = LocalInk.current; val r = d.r; var sleep by rememberSaveable { mutableStateOf(false) }; var sel by remember(d.n) { mutableIntStateOf(r.signDays.lastOrNull() ?: d.today) }
    Muted("${w.short(d.dayStart[maxOf(0, d.n - 42)])} ${w("تا", "to")} ${w.short(d.dayStart[d.today])}"); Headline(w("شش هفته در یک نگاه", "Six weeks in one piece"))
    Muted(w("هر ستون یک روز است و از نیمه‌شب پایین می‌آید. رنگ، فاصله از معمول خودتان را نشان می‌دهد. یک روز را لمس کنید.", "Each column is one day running down from midnight. Colour shows the distance from your own usual. Tap a day."))
    FlowRow(Modifier.padding(vertical = 10.dp), Arrangement.spacedBy(8.dp)) { Chip(w("ضربان", "Heart rate"), !sleep) { sleep = false }; Chip(w("خواب", "Sleep"), sleep) { sleep = true } }
    Tapestry(d, sleep, sel) { sel = it }
    if (sleep) Key(k.sleep to w("خواب", "asleep")) else Key(k.sleep to w("پایین‌تر از معمول", "below usual"), k.out to w("بالاتر از معمول", "above usual"))
    val sign = sel in r.signDays
    Card { Text(w.date(d.dayStart[sel]), fontWeight = FontWeight.Bold)
        if (sign) Text(w("برای دومین شب پیاپی دست‌کم دو تا از این‌ها از معمول بیرون بود: ضربان شبانه بالاتر، HRV پایین‌تر، دمای پوست بالاتر.", "For a second night at least two of these left your usual: higher overnight heart rate, lower HRV, higher skin temperature."), Modifier.padding(vertical = 4.dp))
        Muted(listOf(Metric.SLEEP to r.sleepMin, Metric.NIGHT_HR to r.nightHr, Metric.HRV to r.hrv, Metric.STEPS to r.steps).joinToString("\n") { (m, v) -> "${m.title(w)}: ${v[sel]?.let { m.full(w, it) } ?: "–"}" }, size = 14)
        if (sign) Muted(w("این یک تشخیص نیست. اگر حالتان خوب نبود یا ادامه پیدا کرد، با پزشک صحبت کنید.", "This is not a diagnosis. If you felt unwell or it continues, talk to a doctor."), Modifier.padding(top = 6.dp), 14)
        Row(Modifier.padding(top = 10.dp)) { Chip(w("باز کردن این روز", "Open this day"), false) { a.day(sel) } } }
    H3(w("مرور هفته", "Week in review"))
    for ((m, v) in listOf(Metric.SLEEP to r.sleepMin, Metric.NIGHT_HR to r.nightHr, Metric.HRV to r.hrv, Metric.STEPS to r.steps.dropLast(1))) { val x = v.takeLast(7).filterNotNull(); val y = v.dropLast(7).takeLast(7).filterNotNull()
        if (x.size < 3) Line(m.title(w), w("این هفته داده‌ی کافی ندارد", "not enough data this week")) else { val p = if (y.size < 3) null else (x.average() / y.average() - 1) * 100
            Line(m.title(w), if (p == null) w("هفته‌ی قبل داده‌ی کافی ندارد", "not enough data last week") else w("هفته‌ی قبل ", "last week ") + m.full(w, y.average()) + if (abs(p) < 3) w("، تقریباً بدون تغییر", ", about the same") else if (p > 0) w("، ${w.num(p)}٪ بیشتر", ", ${w.num(p)}% more") else w("، ${w.num(-p)}٪ کمتر", ", ${w.num(-p)}% less"), m.full(w, x.average())) } }
}

class SessionRow(val id: String, val ok: Int, val of: Int, val kb: Long)

@Composable
fun Research(d: Data?, sessions: List<SessionRow>?, none: String? = null) { val w = LocalWords.current; val k = LocalInk.current
    Muted(w("پژوهش", "Research")); Headline(w("کیفیت داده و ضبط‌ها", "Data quality and recordings"))
    if (d != null) { H3(w("سهم زمانی که ساعت روی مچ بود", "Share of the day the watch was worn"))
        for (x in maxOf(0, d.n - 7) until d.n) { val v = d.r.wornShare[x]; Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) { Muted(w.short(d.dayStart[x]), Modifier.width(92.dp), 13); Box(Modifier.weight(1f)) { Bar(v.toFloat() to k.act) }; Muted(w.num(v * 100) + w("٪", "%"), Modifier.width(52.dp).padding(start = 10.dp), 13) } }
        d.night(d.today)?.let { q -> H3(if (d.past) w("آخرین شب", "The last night") else w("دیشب", "Last night")); Line(w("دقیقه‌های دارای ضربان", "Minutes with heart rate"), value = w.num(q.hrShare * 100) + w("٪", "%")); Line(w("قطعه‌های ۵ دقیقه‌ای قابل‌استفاده برای HRV", "5-minute segments usable for HRV"), value = "${w.num(q.hrvSegments)} ${w("از", "of")} ${w.num(q.hrvPossible)}") }
        d.lastImport?.takeIf { !d.demo }?.let { Line(w("آخرین دریافت از ساعت", "Last received from the watch"), w.date(it)) } }
    H3(w("ضبط‌های پژوهشی رسیده", "Research recordings received"))
    when { sessions == null -> Muted(w("در حال بررسی checksumها", "Checking checksums")); sessions.isEmpty() -> Muted(none ?: w("ضبط‌ها روی ساعت از منو، پژوهش شروع می‌شوند و با «ارسال به گوشی» اینجا می‌آیند.", "Recordings start on the watch under Menu, Research and arrive here with Send to phone."))
        else -> for (s in sessions) Line("\u2066${s.id}\u2069", when { s.of == 0 -> w("فهرست فایل‌ها نرسیده", "file list missing"); s.ok == s.of -> w("کامل و درست، ${w.num(s.of)} فایل، ${w.num(s.kb / 1024.0, 1)} MB", "complete and verified, ${s.of} files, ${w.num(s.kb / 1024.0, 1)} MB"); else -> w("ناقص: ${w.num(s.ok)} از ${w.num(s.of)} فایل. دوباره از ساعت بفرستید.", "incomplete: ${s.ok} of ${s.of} files. Send again from the watch.") }) }
}

@Composable
fun SettingsScreen(s: Settings, a: Act) { val w = LocalWords.current; val mode = DailyPlan.Mode.of(s.mode); var ask by remember { mutableStateOf(false) }
    Headline(w("تنظیمات", "Settings")); H3(w("نمایش", "Display"))
    Choice(w("زبان", "Language"), listOf("auto" to w("مثل گوشی", "Like the phone"), "fa" to "فارسی", "en" to "English"), s.lang) { a.settings(s.copy(lang = it)) }
    Choice(w("رنگ زمینه", "Appearance"), listOf("auto" to w("مثل گوشی", "Like the phone"), "light" to w("روشن", "Light"), "dark" to w("تیره", "Dark")), s.theme) { a.settings(s.copy(theme = it)) }
    H3(w("پایش روی ساعت", "Monitoring on the watch"))
    Toggle(w("شب: ضربان و HRV پیوسته", "Night: continuous heart rate and HRV"), w("از ۲۲ تا ۹؛ برای مقایسه‌ی شب‌ها لازم است", "22:00 to 9:00; needed to compare nights"), s.night) { a.settings(s.copy(night = it)) }
    Toggle(w("روز: ضربان و رسانایی پوست", "Day: heart rate and skin conductance"), w("یک دقیقه در هر ${w.num(mode.everyMin)} دقیقه؛ زیر ۲۰٪ باتری متوقف می‌شود", "One minute in ${mode.everyMin}; pauses below 20% battery"), s.day) { a.settings(s.copy(day = it)) }
    Line(w("باتری و حالت اندازه‌گیری", "Battery and measuring mode"), w("مصرف، تخمین و صرفه‌جویی", "Use, estimate and saving"), modeName(w, mode)) { a.go("battery") }
    H3(w("هدف و یادآور", "Goal and reminders")); Muted(w("یادآورها روی ساعت می‌آیند، وقتی پایش روزانه روشن است. همه از اول خاموش‌اند و از دست رفتنشان جایی شمرده نمی‌شود.", "Reminders appear on the watch while all-day monitoring is on. All are off at first, and a missed one is not counted anywhere."), Modifier.padding(bottom = 8.dp), 14)
    Choice(w("هدف قدم در روز", "Daily step goal"), listOf(0 to w("ندارم", "None")) + listOf(4000, 6000, 8000, 10_000, 12_000).map { it to w.num(it) }, s.goal) { a.settings(s.copy(goal = it)) }
    Times(w("یادآور دارو", "Medication reminder"), w("با دکمه‌ی «خوردم» همان لحظه ثبت می‌شود. جای زنگ حیاتی را نمی‌گیرد.", "Taken logs it at once. Not a replacement for a critical alarm."), s.medAt) { a.settings(s.copy(medAt = it)) }
    Choice(w("یادآور ثبت حال", "Mood check reminder"), listOf(0 to w("خاموش", "Off")) + (1..3).map { it to w("${w.num(it)} بار در روز", if (it == 1) "Once a day" else "$it times a day") }, s.moodAsk) { a.settings(s.copy(moodAsk = it)) }
    Toggle(w("پیشنهاد کمی راه رفتن", "Suggest a short walk"), w("بعد از یک ساعت تقریباً بی‌قدم، بین ۱۰ تا ۲۱", "After an hour with hardly a step, between 10:00 and 21:00"), s.move) { a.settings(s.copy(move = it)) }
    Toggle(w("سؤال هنگام بالا رفتن ضربان", "Ask when heart rate rises"), w("حداکثر دو بار در روز، بین ۹ تا ۲۲", "At most twice a day, between 9:00 and 22:00"), s.prompts) { a.settings(s.copy(prompts = it)) }
    Choice(w("بیشینه‌ی ضربان، برای ناحیه‌های تمرین", "Highest heart rate, for training zones"), listOf(0 to w("نمی‌دانم", "Not known")) + (160..210 step 10).map { it to w.num(it) }, s.hrMax) { a.settings(s.copy(hrMax = it)) }
    H3(w("داده‌ی شما", "Your data")); Line(w("ساختن پشتیبان رمزشده", "Create an encrypted backup"), w("داده‌ی روزانه، در جایی که خودتان انتخاب می‌کنید. ضبط‌های پژوهشی در آن نیست.", "Everyday data, to a place you choose. Research recordings are not included."), onClick = a.backup)
    Line(w("خروجی جدول برای اکسل یا پزشک", "Export a table for Excel or a doctor"), w("هر روز یک سطر، CSV بدون رمز. نام دارو و متن یادداشت‌ها در آن نیست.", "One row per day, CSV without a password. Names of medication and the text of notes are left out."), onClick = a.export)
    Line(w("بازگرداندن پشتیبان", "Restore a backup"), w("چیزی را رونویسی نمی‌کند", "Overwrites nothing"), onClick = a.restore)
    Toggle(w("نمایش با داده‌ی نمونه", "Show sample data"), w("۵۷ روز شبیه‌سازی؛ جدا از داده‌ی شما", "57 simulated days, separate from yours"), s.demo) { a.settings(s.copy(demo = it)) }
    Line(w("پاک کردن داده‌ی روزانه از این گوشی", "Delete everyday data from this phone"), w("ساعت و ضبط‌های پژوهشی دست نمی‌خورند", "The watch and research recordings are not touched")) { ask = true }
    if (ask) androidx.compose.material3.AlertDialog({ ask = false }, { androidx.compose.material3.TextButton({ ask = false; a.deleteAll() }) { Text(w("پاک کن", "Delete"), color = LocalInk.current.out) } }, dismissButton = { Row { androidx.compose.material3.TextButton({ ask = false; a.backup() }) { Text(w("اول پشتیبان", "Back up first")) }; androidx.compose.material3.TextButton({ ask = false }) { Text(w("نه", "Cancel")) } } },
        title = { Text(w("همه‌ی داده‌ی روزانه پاک شود؟", "Delete all everyday data?"), fontWeight = FontWeight.Bold, fontSize = 20.sp) }, text = { Text(w("این کار برگشت ندارد، مگر پشتیبان داشته باشید.", "This cannot be undone unless you have a backup.")) })
    Card { Text(w("این اپ جای چه چیزی را نمی‌گیرد", "What this app does not replace"), fontWeight = FontWeight.Bold); Text(w("هشدار ریتم نامنظم، فشار خون، آپنه، تشخیص سقوط و تماس اضطراری. آن‌ها را در Samsung Health روشن نگه دارید.", "Irregular rhythm alerts, blood pressure, sleep apnea, fall detection and emergency calls. Keep those switched on in Samsung Health."), fontSize = 15.sp) }
    Muted("WearLab $APP_VERSION · ${w("بدون حساب، بدون اینترنت", "no account, no internet")}", Modifier.padding(top = 10.dp), 13)
}
