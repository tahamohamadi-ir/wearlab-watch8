package com.wearlab.watch.phone

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wearlab.common.Words
import com.wearlab.common.daily.Daily
import com.wearlab.common.daily.DayEvent
import com.wearlab.common.daily.Recorded
import org.json.JSONObject
import kotlin.math.roundToInt

/** Earlier and later day around the date; the arrows follow the reading direction. */
@Composable
fun DayNav(d: Data, last: Int, back: String? = null, onDay: (Int) -> Unit) { val w = LocalWords.current; val k = LocalInk.current
    @Composable fun arrow(label: String, back: Boolean, on: Boolean, go: () -> Unit) = Box(Modifier.size(48.dp).clickable(on, role = Role.Button, onClick = go).semantics { contentDescription = label }, Alignment.Center) {
        Canvas(Modifier.size(20.dp)) { val left = back != (layoutDirection == LayoutDirection.Rtl); val a = size.width * (if (left) .65f else .35f); val b = size.width * (if (left) .3f else .7f); val c = if (on) k.ink else k.line
            for (y in listOf(.15f, .85f)) drawLine(c, Offset(a, size.height * y), Offset(b, size.height / 2), 2.2f.dp.toPx(), StrokeCap.Round) }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        arrow(w("روز قبل", "Previous day"), true, d.today > 0) { onDay(d.today - 1) }
        Text((if (d.past) "" else w("امروز، ", "Today, ")) + w.date(d.dayStart[d.today]), Modifier.weight(1f), textAlign = TextAlign.Center, fontWeight = FontWeight.Medium)
        arrow(w("روز بعد", "Next day"), false, d.today < last) { onDay(d.today + 1) }
    }
    if (d.today < last) Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), Arrangement.Center) { Chip(back ?: w("برگشت به امروز", "Back to today"), false) { onDay(last) } }
}

/** When the watch last sent, its battery, and a way to ask for the rest now. Each failure says what to do. */
@Composable
fun WatchLine(d: Data, p: PullUi, nowMs: Long, onBattery: () -> Unit = {}, onAsk: () -> Unit) { val w = LocalWords.current
    fun at(ms: Long): String { val c = java.util.Calendar.getInstance().apply { timeInMillis = ms }; val t = w.clock(c[java.util.Calendar.HOUR_OF_DAY] * 60 + c[java.util.Calendar.MINUTE]); return if (ms >= d.dayStart[d.today]) t else w.short(ms) + w("، ", ", ") + t }
    val busy = p.state == Pull.ASKING || p.state == Pull.SENDING
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable(d.battery != null, w("باتری ساعت", "Watch battery"), Role.Button, onBattery).padding(end = 10.dp)) {
            Text(d.lastImport?.let { w("آخرین ارسال ساعت: ${at(it)}", "Watch last sent: ${at(it)}") } ?: w("ساعت هنوز چیزی نفرستاده", "Nothing from the watch yet"), fontSize = 15.sp)
            val note = when (p.state) {
                Pull.ASKING -> w("در حال پیدا کردن ساعت", "Looking for the watch")
                Pull.SENDING -> w("ساعت در حال فرستادن است", "The watch is sending")
                Pull.DONE -> if (!p.monitoring) w("پایش روی ساعت خاموش است؛ در منوی ساعت روشنش کنید.", "Monitoring is off on the watch; turn it on in the watch menu.") else if (p.files == 0) w("چیز تازه‌ای نبود.", "Nothing new.") else w("داده‌ی تازه رسید.", "New data arrived.")
                Pull.AWAY -> w("ساعت وصل نیست. بلوتوث را روشن و ساعت را نزدیک کنید.", "The watch is not connected. Turn Bluetooth on and bring it closer.")
                Pull.SILENT -> w("ساعت جواب نداد. WearLab را یک بار روی ساعت باز کنید.", "The watch did not answer. Open WearLab on it once.")
                Pull.FAILED -> w("ارسال کامل نشد. چیزی گم نشده؛ دوباره بزنید.", "Sending did not finish. Nothing is lost; try again.")
                Pull.IDLE -> d.battery?.takeIf { nowMs - it.first < 6 * 3600_000L }?.let { w("باتری ساعت ${w.num(it.second)}٪ در ${at(it.first)}", "Watch battery ${it.second}% at ${at(it.first)}") }
            }
            if (note != null) Muted(note, size = 14)
        }
        Chip(if (busy) w("صبر کنید", "Wait") else w("همین الان بگیر", "Get now"), false) { if (!busy) onAsk() }
    }
}

class Draft(val type: String, val kind: String, val old: Entry?)

private fun kindWord(w: Words, k: String) = when (k) { "med" -> w("دارو", "Medication"); "caffeine" -> w("قهوه یا چای", "Coffee or tea"); else -> w("یادداشت", "Note") }

/** Short name for the ribbon. */
fun markWord(w: Words, e: Entry) = if (e.e.type == "breath") w("تنفس", "Breath") else when (e.j.optString("kind")) { "med" -> w("دارو", "Med"); "caffeine" -> w("قهوه", "Coffee"); else -> w("نشانه", "Note") }

fun sportName(w: Words, k: String) = when (k) { "walk" -> w("پیاده‌روی", "Walk"); "run" -> w("دویدن", "Run"); "bike" -> w("دوچرخه", "Cycling"); "strength" -> w("قدرتی", "Strength"); else -> w("ورزش دیگر", "Other workout") }

/** Started on the watch and measured there: it can be deleted, not rewritten. */
private val MEASURED = setOf(Recorded.TYPE, "focus", "breath")
private fun measured(w: Words, e: Entry): Pair<String, String> = when (e.e.type) {
    Recorded.TYPE -> Recorded.of(e.e)!!.let { r -> sportName(w, r.kind) to listOfNotNull(w.dur((r.activeSec + 30) / 60), r.meters?.let { distance(w, it) }).joinToString(w("، ", ", ")) }
    "focus" -> w("زمان تمرکز", "Focus time") to w.dur(e.j.optInt("minutes"))
    else -> w("تنفس آرام", "Slow breathing") to if (e.j.has("hr_from") && e.j.has("hr_to")) w("ضربان پیش ${w.num(e.j.getInt("hr_from"))}، پس ${w.num(e.j.getInt("hr_to"))}", "heart rate before ${e.j.getInt("hr_from")}, after ${e.j.getInt("hr_to")}") else w("دو دقیقه", "two minutes")
}
fun distance(w: Words, m: Double) = if (m < 1000) w("${w.num(m)} متر", "${w.num(m)} m") else w("${w.num(m / 1000, 2)} کیلومتر", "${w.num(m / 1000, 2)} km")

/** Everything entered for the shown day. Tapping a line corrects or deletes it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EntryList(d: Data, open: (Draft) -> Unit) { val w = LocalWords.current
    H3(if (d.past) w("ثبت‌های این روز", "Entries of this day") else w("ثبت‌های امروز", "Today’s entries"))
    if (d.viewer) Muted(w("ثبت و اصلاح روی گوشی انجام می‌شود.", "Entries are added and corrected on the phone."), Modifier.padding(bottom = 8.dp), 14)
    else if (d.demo) Muted(w("در حالت نمونه چیزی ثبت یا اصلاح نمی‌شود.", "Nothing can be added or corrected in sample mode."), Modifier.padding(bottom = 8.dp), 14)
    else FlowRow(Modifier.padding(bottom = 10.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { for (t in listOf("med", "caffeine", "note")) Chip("+ " + kindWord(w, t), false) { open(Draft(DayEvent.LOG, t, null)) } }
    if (d.ofDay.isEmpty()) Muted(w("هنوز چیزی ثبت نشده.", "Nothing entered yet."), size = 14)
    for (e in d.ofDay) {
        val j = e.j; val time = w.clock(if (e.e.type == "tag") j.getInt("start") else e.minute)
        val (title, sub) = when (e.e.type) {
            in MEASURED -> measured(w, e)
            "mood" -> w("حال", "Mood check") to listOf("focus" to w("تمرکز", "Focus"), "stress" to w("فشار", "Stress"), "mood" to w("حال", "Mood")).filter { j.has(it.first) }.joinToString(w("، ", ", ")) { "${it.second} ${w.num(j.getDouble(it.first).roundToInt())}" }
            "tag" -> tagWord(w, j.getString("tag")) to w("جواب شما به بالا رفتن ضربان", "your answer to the rise in heart rate")
            else -> { val kind = j.optString("kind"); val text = j.optString("text"); (j.optString("name").ifBlank { null } ?: kindWord(w, kind)) to text.ifBlank { if (kind == "note") w("خالی؛ برای نوشتن بزنید", "empty; tap to write") else "" } }
        }
        Line(title, sub, time, if (d.demo || d.viewer) null else ({ open(Draft(e.e.type, j.optString("kind"), e)) }))
    }
}

/** [nowMin] limits today's entries to the past. [cursor] is the moment chosen on the ribbon, the starting time on an earlier day. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EntryForm(d: Data, x: Draft, nowMin: Int, cursor: Int, onSave: (JSONObject, Int) -> Unit, onDelete: () -> Unit, onCancel: () -> Unit) { val w = LocalWords.current; val k = LocalInk.current; val old = x.old
    if (old != null && x.type in MEASURED) { val (t, sub) = measured(w, old); var sure by remember { mutableStateOf(false) }
        Column(Modifier.padding(22.dp)) { Text(t, Modifier.semantics { heading() }, fontSize = 20.sp, fontWeight = FontWeight.Bold); Muted(w.clock(old.minute) + w("، ", ", ") + sub); Muted(w("روی ساعت اندازه‌گیری شده است؛ می‌توانید حذفش کنید، نه اصلاح.", "Measured on the watch; it can be deleted, not changed."), Modifier.padding(top = 8.dp), 14)
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.SpaceBetween) { TextButton({ if (sure) onDelete() else sure = true }) { Text(if (sure) w("مطمئنم، حذف کن", "Yes, delete it") else w("حذف", "Delete"), color = k.out) }; TextButton(onCancel) { Text(w("بستن", "Close"), color = k.ink) } } }
        return }
    val first = old?.minute ?: if (d.past) cursor else nowMin
    var hh by remember { mutableStateOf(w.two(first / 60)) }; var mm by remember { mutableStateOf(w.two(first % 60)) }
    val min = minuteOf(hh, mm); val future = min != null && !d.past && min > nowMin
    var name by remember { mutableStateOf(old?.j?.optString("name") ?: if (x.kind == "med") d.meds.firstOrNull() ?: "" else "") }; var text by remember { mutableStateOf(old?.j?.optString("text") ?: "") }
    var tag by remember { mutableStateOf(old?.j?.optString("tag") ?: "") }; val keys = listOf("focus" to w("تمرکز", "Focus"), "stress" to w("فشار", "Stress"), "mood" to w("حال", "Mood"))
    var v by remember { mutableStateOf(keys.map { old?.j?.optDouble(it.first, 5.0)?.roundToInt() ?: 5 }) }; var sure by remember { mutableStateOf(false) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(22.dp)) {
        Text(when (x.type) { "mood" -> w("اصلاح حال", "Correct the mood check"); "tag" -> w("آن موقع چه خبر بود؟", "What was going on then?"); else -> kindWord(w, x.kind) }, Modifier.padding(bottom = 12.dp).semantics { heading() }, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        when (x.type) {
            "mood" -> keys.forEachIndexed { i, (_, n) -> Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text(n); Text(w.num(v[i]), fontWeight = FontWeight.Bold) }
                Slider(v[i].toFloat(), { q -> v = v.toMutableList().also { it[i] = q.roundToInt() } }, Modifier.semantics { contentDescription = n }, valueRange = 0f..10f, steps = 9, colors = SliderDefaults.colors(thumbColor = k.mood, activeTrackColor = k.mood, inactiveTrackColor = k.line, activeTickColor = k.mood, inactiveTickColor = k.line)) }
            "tag" -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { for ((key, t) in TAGS) Chip(w(t.first, t.second), tag == key) { tag = key } }
            else -> {
                if (x.kind == "med") {
                    if (d.meds.isNotEmpty()) FlowRow(Modifier.padding(bottom = 8.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { for (m in d.meds.take(4)) Chip(m, name == m) { name = m } }
                    OutlinedTextField(name, { name = it.take(40) }, Modifier.fillMaxWidth(), label = { Text(w("نام و مقدار، اگر بخواهید", "Name and dose, if you like")) }, singleLine = true)
                    Muted(w("اپ فقط زمان را کنار داده‌ی بدن می‌گذارد؛ درباره‌ی دارو نظری نمی‌دهد.", "The app only places the time beside your data; it gives no advice about medication."), Modifier.padding(top = 6.dp), 13)
                }
                if (x.kind != "med") OutlinedTextField(text, { text = it.take(300) }, Modifier.fillMaxWidth(), label = { Text(if (x.kind == "note") w("چه شد؟", "What happened?") else w("توضیح، اگر بخواهید", "Details, if you like")) }, minLines = if (x.kind == "note") 3 else 1)
            }
        }
        if (x.type != "tag") { Text(w("ساعت", "Time"), Modifier.padding(top = 14.dp, bottom = 6.dp), fontWeight = FontWeight.Medium); 
            TimeFields(hh, mm, min == null || future, { hh = it }) { mm = it }
            if (old == null && !d.past) FlowRow(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { for ((ago, t) in listOf(0 to w("همین الان", "Now"), 15 to w("۱۵ دقیقه قبل", "15 min ago"), 60 to w("یک ساعت قبل", "1 h ago"))) if (ago <= nowMin) Chip(t, min == nowMin - ago) { hh = w.two((nowMin - ago) / 60); mm = w.two((nowMin - ago) % 60) } }
        }
        if (min == null) Text(w("ساعت را از ۰۰:۰۰ تا ۲۳:۵۹ بنویسید.", "Enter a time from 00:00 to 23:59."), color = k.out, fontSize = 14.sp)
        if (future) Text(w("این ساعت هنوز نرسیده.", "This time has not come yet."), color = k.out, fontSize = 14.sp)
        Big(w("ذخیره", "Save"), min != null && !future && (x.type != "tag" || tag.isNotEmpty())) {
            // unknown parts of an older entry are kept
            val j = JSONObject(old?.j?.toString() ?: "{}")
            when (x.type) { "mood" -> keys.forEachIndexed { i, q -> j.put(q.first, v[i]) }; "tag" -> j.put("tag", tag); else -> { j.put("kind", x.kind); for ((key, s) in listOf("name" to name, "text" to text)) if (s.isBlank()) j.remove(key) else j.put(key, s.trim()) } }
            onSave(j, min!!)
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween) {
            if (old != null) TextButton({ if (sure) onDelete() else sure = true }) { Text(if (sure) w("مطمئنم، حذف کن", "Yes, delete it") else w("حذف", "Delete"), color = k.out) } else Spacer(Modifier)
            TextButton(onCancel) { Text(w("بستن", "Close"), color = k.ink) }
        }
    }
}

/** Hour and minute as two number fields, always left to right. */
@Composable
private fun TimeFields(hh: String, mm: String, bad: Boolean, setH: (String) -> Unit, setM: (String) -> Unit) { val w = LocalWords.current
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { Row(verticalAlignment = Alignment.CenterVertically) {
        @Composable fun field(v: String, label: String, set: (String) -> Unit) = OutlinedTextField(v, { q -> set(q.filter { it.isDigit() }.takeLast(2).map { w.num(it.digitToInt()) }.joinToString("")) }, Modifier.width(84.dp).semantics { contentDescription = label },
            textStyle = LocalTextStyle.current.copy(fontSize = 24.sp, textAlign = TextAlign.Center), singleLine = true, isError = bad, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        field(hh, w("ساعت", "Hour"), setH); Text(":", Modifier.padding(horizontal = 8.dp), fontSize = 24.sp); field(mm, w("دقیقه", "Minute"), setM)
    } } }

/** Up to four times of day; tapping one removes it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Times(title: String, sub: String, now: List<Int>, onChange: (List<Int>) -> Unit) { val w = LocalWords.current; var add by remember { mutableStateOf(false) }
    Column { Rule(); Text(title, Modifier.padding(top = 12.dp)); Muted(sub, size = 14)
        FlowRow(Modifier.padding(vertical = 10.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { for (m in now) Box(Modifier.semantics { contentDescription = w("حذف یادآور ${w.clock(m)}", "Remove reminder ${w.clock(m)}") }) { Chip(w.clock(m) + "  ×", true) { onChange(now - m) } }
            if (now.size < 4) Chip(w("+ ساعت تازه", "+ Add a time"), false) { add = true } } }
    if (add) { var h by remember { mutableStateOf(w.two(8)) }; var m by remember { mutableStateOf(w.two(0)) }; val v = minuteOf(h, m)
        AlertDialog({ add = false }, { TextButton({ add = false; onChange((now + v!!).distinct().sorted()) }, enabled = v != null) { Text(w("اضافه کن", "Add")) } }, dismissButton = { TextButton({ add = false }) { Text(w("بستن", "Close")) } },
            title = { Text(title, fontWeight = FontWeight.Bold, fontSize = 20.sp) }, text = { TimeFields(h, m, v == null, { h = it }) { m = it } }) }
}

/** Digits of either script; null while it is not a time of day. */
fun minuteOf(h: String, m: String): Int? {
    fun n(s: String) = if (s.isEmpty() || !s.all { it.isDigit() }) null else s.fold(0) { a, c -> a * 10 + c.digitToInt() }
    val a = n(h) ?: return null; val b = n(m) ?: return null; return if (a < 24 && b < 60) a * 60 + b else null
}

/** The moment [min] of the shown day; the milliseconds keep two entries of one minute apart, and it is never in the future. */
fun momentOf(d: Data, min: Int, nowMs: Long) = minOf(nowMs, d.dayStart[d.today] + min * 60_000L + nowMs % 60_000)
