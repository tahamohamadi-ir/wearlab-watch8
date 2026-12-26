package com.wearlab.watch.phone

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.*
import com.wearlab.common.Words
import kotlinx.coroutines.*
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import javax.swing.JFileChooser
import javax.swing.UIManager

/** State of the window; without any window, so the tests can draw every page. */
class Desk(private val prefs: Prefs, private val scope: CoroutineScope) {
    var s by mutableStateOf(prefs.settings()); private set
    var doc by mutableStateOf<Doc?>(null)
    var page by mutableStateOf("day")
    /** Shown day, and the second one on the comparison page. */
    var day by mutableIntStateOf(0); var other by mutableIntStateOf(0)
    var busy by mutableStateOf(false); private set
    var note by mutableStateOf<String?>(null)
    /** An encrypted file waiting for its password. */
    var ask by mutableStateOf<File?>(null)
    val last get() = prefs.last
    private val w get() = s.words()

    fun show(d: Doc) { doc = d; day = d.data.today; other = maxOf(0, d.data.today - 7); page = "day" }
    fun change(n: Settings) { val again = n.hrMax != s.hrMax; s = n; prefs.save(n); val d = doc; if (again && d != null) work { Open.again(d, n.hrMax).let { x -> { doc = x } } } }
    /** Windows hands over names in the system's code page, so some Persian names arrive damaged: say so instead of doing nothing. */
    fun start(path: String) { val f = File(path); if (runCatching { f.exists() }.getOrDefault(false)) open(f) else note = w("این مسیر خوانده نشد. از دکمه‌ی باز کردن استفاده کنید.", "This path could not be read. Use the open button instead.") }
    fun open(f: File) { if (f.isDirectory) read(f) { Open.folder(f, s.hrMax) } else { note = null; ask = f } }
    fun open(f: File, pw: CharArray) = read(f) { try { Open.file(f, pw, s.hrMax) } finally { pw.fill('\u0000') } }
    fun sample() = work { Open.sample(s.hrMax).let { x -> { show(x) } } }
    private fun read(f: File, get: () -> Doc) = work { get().let { x -> { show(x); prefs.opened(f) } } }

    /** Runs [f] in the background; what it returns is applied on the window's thread. A failure changes nothing on screen. */
    fun work(f: () -> (() -> Unit)) { if (busy) return; busy = true; note = null
        scope.launch { try { withContext(Dispatchers.IO) { f() }() } catch (e: CancellationException) { throw e } catch (e: Throwable) { note = why(e) } finally { busy = false } } }

    private fun why(e: Throwable) = when {
        e is Backup.WrongPassword -> w("رمز درست نیست یا فایل خراب است.", "Wrong password or damaged file.")
        e is NoData -> w("در این انتخاب داده‌ی روزانه‌ای نیست. پوشه‌ای را انتخاب کنید که پوشه‌های daily_ در آن است.", "There is no everyday data here. Choose the folder that contains the daily_ folders.")
        e is OutOfMemoryError -> w("حافظه برای این فایل کافی نبود.", "Not enough memory for this file.")
        e.message == "not a WearLab backup" -> w("این فایل پشتیبان WearLab نیست.", "This file is not a WearLab backup.")
        else -> w("نشد: ${e.message}", "Failed: ${e.message}")
    }
}

private class Pages(w: Words) { val all = listOf("day" to w("روز", "Day"), "long" to w("بلندمدت", "Long term"), "compare" to w("مقایسه", "Compare"), "records" to w("کیفیت داده", "Data quality"), "export" to w("خروجی", "Export"), "settings" to w("تنظیمات", "Settings")) }
private val PAGE_ICON = mapOf("day" to "today", "long" to "trends", "records" to "research")

@Composable
fun DeskScreen(x: Desk, pickFile: () -> Unit, pickFolder: () -> Unit, save: (String, (Appendable) -> Unit) -> Unit) { val w = LocalWords.current; val k = LocalInk.current; val doc = x.doc
    Row(Modifier.fillMaxSize().background(k.bg)) {
        Column(Modifier.width(216.dp).fillMaxHeight().background(k.soft).padding(horizontal = 12.dp, vertical = 18.dp)) {
            Text("WearLab", Modifier.padding(start = 12.dp, bottom = 14.dp), fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
            for ((p, n) in Pages(w).all) { val on = x.page == p; val can = doc != null || p == "settings"
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(12.dp)).background(if (on && can) k.band else k.soft).selectable(on, can, Role.Tab) { x.page = p }.heightIn(min = 44.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(PAGE_ICON[p] ?: p, on && can); Text(n, Modifier.padding(start = 12.dp), color = if (can) k.ink else k.mute, fontWeight = if (on && can) FontWeight.Bold else FontWeight.Normal) } }
            Spacer(Modifier.weight(1f))
            if (doc != null) { Text(if (doc.data.demo) w("داده‌ی نمونه", "Sample data") else "\u2068${doc.name}\u2069", Modifier.padding(horizontal = 12.dp), fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Muted(if (doc.data.demo) w("شبیه‌سازی‌شده", "simulated") else w("فقط خواندنی", "read only"), Modifier.padding(horizontal = 12.dp), 13); Spacer(Modifier.height(8.dp)) }
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(!x.busy, role = Role.Button, onClick = pickFile).heightIn(min = 44.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) { Icon("open", true); Text(w("باز کردن پشتیبان", "Open a backup"), Modifier.padding(start = 12.dp)) }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Box(Modifier.weight(1f)) { val scroll = key(x.page) { rememberScrollState() }
                BoxWithConstraints(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 32.dp, vertical = 20.dp)) { val fit = ((maxWidth + 40.dp) / 370.dp).toInt().coerceAtLeast(1)
                    when { x.page == "settings" -> Narrow { DeskSettings(x) }; doc == null -> Narrow { Start(x, pickFile, pickFolder) }; else -> Page(x, doc, fit, save) } }
                VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = defaultScrollbarStyle().copy(unhoverColor = k.line, hoverColor = k.mute))
                if (x.busy) CircularProgressIndicator(Modifier.align(Alignment.Center), color = k.act)
            }
            x.note?.let { Text(it, Modifier.fillMaxWidth().background(k.ink).clickable { x.note = null }.padding(horizontal = 32.dp, vertical = 12.dp), color = k.bg, fontSize = 15.sp) }
        }
    }
    x.ask?.let { f -> Password(false, { x.ask = null }, w("باز کردن", "Open")) { pw -> x.ask = null; x.open(f, pw) } }
}

@Composable private fun Narrow(c: @Composable ColumnScope.() -> Unit) = Column(Modifier.widthIn(max = 620.dp), content = c)

/** Side by side as far as they fit; the first part is the tallest and keeps its own column. */
@Composable
private fun Columns(fit: Int, vararg parts: @Composable () -> Unit) { val n = minOf(fit, parts.size)
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(40.dp)) { for (c in 0 until n) Column(Modifier.weight(1f).widthIn(max = 560.dp)) {
        for (p in if (n == 1) parts.toList() else if (c < n - 1) listOf(parts[c]) else parts.drop(c)) { p(); Spacer(Modifier.height(32.dp)) } } } }

/** Day [i] as it looked at its end; computed in the background, the previous picture stays until it is ready. */
@Composable
private fun dayOf(full: Data, i: Int): Data? { val v by produceState(full.cached(i), full, i) { value = full.cached(i) ?: withContext(Dispatchers.Default) { full.asOf(i) } }; return v }

@Composable
private fun Page(x: Desk, doc: Doc, fit: Int, save: (String, (Appendable) -> Unit) -> Unit) { val w = LocalWords.current; val full = doc.data; val last = w("آخرین روز", "Last day")
    val act = Act({}, { _, _, _ -> }, { _, _, _ -> }, { x.day = it; x.page = "day" }, {}, {}, {}, {}, {})
    @Composable fun one(i: Int, on: (Int) -> Unit) { val d = dayOf(full, i); if (d == null) Muted(w("در حال آماده کردن", "Preparing")) else { DayNav(d, full.today, last, on); key(d) { Whole(d, act) } } }
    when (x.page) {
        "day", "long" -> { val d = dayOf(full, x.day.coerceIn(0, full.today))
            if (d == null) Muted(w("در حال آماده کردن", "Preparing")) else Column { Narrow { DayNav(d, full.today, last) { x.day = it } }
                if (x.page == "day") Columns(fit, { Whole(d, act) }, { SleepScreen(d) }, { Activity(d) }) else Columns(fit, { Heart(d) }, { Trends(d, act) }, { Mind(d, act) }) } }
        "compare" -> Column { Headline(w("دو روز کنار هم", "Two days side by side")); Muted(w("هر روز با معمول شما تا همان روز سنجیده می‌شود.", "Each day is judged against your usual up to that day.")); Spacer(Modifier.height(8.dp))
            if (full.today == 0) Muted(w("برای مقایسه دست‌کم دو روز داده لازم است.", "At least two days of data are needed to compare.")) else Columns(2, { one(x.other.coerceIn(0, full.today)) { x.other = it } }, { one(x.day.coerceIn(0, full.today)) { x.day = it } }) }
        "records" -> Narrow { val rows by produceState<List<SessionRow>?>(null, doc) { value = doc.folder?.let { f -> withContext(Dispatchers.IO) { sessions(f) } } ?: emptyList() }
            doc.records?.let { r -> Muted(w("${w.num(r.files)} فایل، ${w.num(full.n)} روز", "${r.files} files, ${full.n} days") + if (doc.hidden > 0) w("؛ ${w.num(doc.hidden)} روز قدیمی‌تر نشان داده نمی‌شود، ولی در خروجی دقیقه‌ای هست", "; ${doc.hidden} older days are not shown but are in the minute table") else "")
                if (r.badLines > 0 || r.unreadable > 0) Text(w("${w.num(r.badLines)} خط و ${w.num(r.unreadable)} فایل خوانده نشد.", "${r.badLines} lines and ${r.unreadable} files could not be read."), color = LocalInk.current.out) }
            Research(full, rows, if (doc.folder == null) w("ضبط‌های پژوهشی در پشتیبان رمزشده نیست. برای دیدنشان پوشه‌ی کامل گوشی را باز کنید.", "Research recordings are not part of an encrypted backup. Open the whole folder of the phone to see them.") else null) }
        "export" -> Narrow { Headline(w("خروجی برای تحلیل", "Tables for analysis")); Muted(w("CSV با نام ستون انگلیسی. خانه‌ی خالی یعنی اندازه‌گیری نشده. نام دارو و متن یادداشت‌ها در آن نیست.", "CSV files. An empty cell means not measured. Names of medication and the text of notes are left out."))
            val tag = if (full.demo) "SAMPLE-" else ""
            Line(w("هر روز یک سطر", "One row per day"), w("خواب، ضربان، HRV، دما، قدم، فعالیت و حال؛ ${w.num(full.n)} روز", "Sleep, heart rate, HRV, temperature, steps, activity and mood; ${full.n} days")) { save("wearlab-${tag}days.csv") { it.append(Export.days(full)) } }
            doc.records?.let { r -> Line(w("هر دقیقه یک سطر", "One row per minute"), w("داده‌ی ثبت‌شده، بدون پردازش", "The recorded data, unprocessed")) { save("wearlab-minutes.csv") { Export.minutes(r, it) } } }
            Card { Muted(w("این فایل‌ها رمز ندارند و داده‌ی سلامت شما هستند؛ جای امنی ذخیره کنید.", "These files are not encrypted and contain your health data; keep them somewhere safe."), size = 14) } }
    }
}

@Composable private fun Whole(d: Data, act: Act) { var at by remember(d) { mutableIntStateOf(if (d.past) 720 else maxOf(0, d.r.nowMin - 1)) }; Today(d, act, PullUi(Pull.IDLE), at, { at = it }) {} }

@Composable
private fun Start(x: Desk, pickFile: () -> Unit, pickFolder: () -> Unit) { val w = LocalWords.current
    Headline(w("پشتیبان گوشی را باز کنید", "Open a backup of the phone app"))
    Muted(w("در اپ گوشی: تنظیمات، ساختن پشتیبان رمزشده. فایل را به این کامپیوتر بیاورید و همین‌جا باز کنید.", "On the phone: Settings, Create an encrypted backup. Bring the file to this PC and open it here."))
    Big(w("باز کردن پشتیبان", "Open a backup"), !x.busy, pickFile)
    x.last?.let { f -> Line(w("باز کردن دوباره", "Open again"), "\u2068${f.name}\u2069") { x.open(f) } }
    Line(w("باز کردن پوشه", "Open a folder"), w("پوشه‌ی کپی‌شده از گوشی یا ساعت، همراه با ضبط‌های پژوهشی", "A folder copied from the phone or watch, with research recordings"), onClick = pickFolder)
    Line(w("دیدن با داده‌ی نمونه", "Look around with sample data"), w("۵۷ روز شبیه‌سازی", "57 simulated days")) { x.sample() }
    Muted(w("داده فقط روی همین کامپیوتر خوانده می‌شود و چیزی فرستاده نمی‌شود. پشتیبان رمزشده فقط در حافظه باز می‌شود.", "Data are read on this PC only and nothing is sent. An encrypted backup is opened in memory only."), Modifier.padding(top = 16.dp), 14)
}

@Composable
private fun DeskSettings(x: Desk) { val w = LocalWords.current; val s = x.s
    Headline(w("تنظیمات", "Settings"))
    Choice(w("زبان", "Language"), listOf("auto" to w("مثل ویندوز", "Like Windows"), "fa" to "فارسی", "en" to "English"), s.lang) { x.change(s.copy(lang = it)) }
    Choice(w("رنگ زمینه", "Appearance"), listOf("auto" to w("مثل ویندوز", "Like Windows"), "light" to w("روشن", "Light"), "dark" to w("تیره", "Dark")), s.theme) { x.change(s.copy(theme = it)) }
    Choice(w("بیشینه‌ی ضربان، برای ناحیه‌های تمرین", "Highest heart rate, for training zones"), listOf(0 to w("نمی‌دانم", "Not known")) + (160..210 step 10).map { it to w.num(it) }, s.hrMax) { x.change(s.copy(hrMax = it)) }
    Muted("WearLab $APP_VERSION · ${w("این اپ تشخیص پزشکی نمی‌دهد.", "This app does not give medical diagnoses.")}", Modifier.padding(top = 18.dp), 13)
}

private fun pick(o: Frame?, title: String): File? = FileDialog(o, title, FileDialog.LOAD).run { setFile("*.wlbackup"); isVisible = true; files.firstOrNull() }
private fun folder(o: Frame?, title: String): File? = JFileChooser().run { dialogTitle = title; fileSelectionMode = JFileChooser.DIRECTORIES_ONLY; if (showOpenDialog(o) == JFileChooser.APPROVE_OPTION) selectedFile else null }
private fun target(o: Frame?, title: String, name: String): File? = FileDialog(o, title, FileDialog.SAVE).run { file = name; isVisible = true; files.firstOrNull() }?.let { if (it.extension.equals("csv", true)) it else File(it.path + ".csv") }

/** A file or folder dropped on WearLab.exe, or given on the command line, is opened at once. */
fun main(args: Array<String>) {
    runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
    application {
        val scope = rememberCoroutineScope(); val x = remember { Desk(Prefs.default(), scope) }
        val win = rememberWindowState(width = 1360.dp, height = 860.dp, position = WindowPosition(Alignment.Center))
        Window(::exitApplication, win, title = "WearLab", icon = painterResource("wearlab.png"), onKeyEvent = { e ->
            val f = x.doc?.data; val step = when (e.key) { Key.DirectionLeft -> -1; Key.DirectionRight -> 1; else -> 0 } * if (x.s.words().fa) -1 else 1
            if (e.type != KeyEventType.KeyDown || step == 0 || f == null || x.page !in setOf("day", "long")) false else { x.day = (x.day + step).coerceIn(0, f.today); true }
        }) {
            LaunchedEffect(Unit) { window.minimumSize = java.awt.Dimension(760, 560); args.firstOrNull()?.let { x.start(it) } }
            AppTheme(x.s) { val w = LocalWords.current
                DeskScreen(x, { pick(window, w("باز کردن پشتیبان", "Open a backup"))?.let(x::open) }, { folder(window, w("باز کردن پوشه", "Open a folder"))?.let(x::open) }) { name, write ->
                    target(window, w("ذخیره", "Save"), name)?.let { f -> x.work { Export.save(f, write); { x.note = w("ذخیره شد: ", "Saved: ") + "\u2068${f.path}\u2069" } } } }
            }
        }
    }
}
