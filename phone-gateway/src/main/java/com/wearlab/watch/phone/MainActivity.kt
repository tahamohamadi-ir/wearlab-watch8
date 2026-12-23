package com.wearlab.watch.phone

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wearlab.common.TransferProtocol
import com.wearlab.common.daily.DailyFormat
import com.wearlab.watch.gateway.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); enableEdgeToEdge(); Repo.init(this)
        setContent { val s by Repo.settings.collectAsState(); val d by Repo.data.collectAsState(); AppTheme(s) { Root(s, d) } }
    }
    override fun onStart() { super.onStart(); Repo.refresh(this) }
}

private val ICON = mapOf(
    "today" to "M7 3v18M12 6h7M12 12h5M12 18h7", "heart" to "M3 12h4l2-6 4 12 3-8 1.5 2H21", "sleep" to "M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5Z",
    "activity" to "M13 4.5a1.5 1.5 0 1 0 .01 0M7 11l4-3 3 2 1.5 3H19M11 14l3 2-1 5M10 15l-3 5", "mind" to "M12 21a9 9 0 1 0-9-9c0 2 .6 3.8 1.7 5.2L4 21l3.8-1A9 9 0 0 0 12 21ZM8.5 14c1.8 2 5.2 2 7 0",
    "trends" to "M4 18V9M9 18V5M14 18v-7M19 18V8", "research" to "M10 3h4M11 3v6l-5 9a2 2 0 0 0 2 3h8a2 2 0 0 0 2-3l-5-9V3M8 15h8", "settings" to "M4 7h9M17 7h3M4 17h3M11 17h9M15 5v4M9 15v4",
)

@Composable
private fun Icon(id: String, on: Boolean) { val k = LocalInk.current; val p = remember(id) { PathParser().parsePathString(ICON.getValue(id)).toPath() }
    Canvas(Modifier.size(24.dp)) { scale(size.width / 24f, pivot = androidx.compose.ui.geometry.Offset.Zero) { drawPath(p, if (on) k.ink else k.mute, style = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)) } } }

@Composable
fun Root(s: Settings, d: Data?, start: String = "today") {
    val w = LocalWords.current; val k = LocalInk.current; val c = androidx.compose.ui.platform.LocalContext.current; val scope = rememberCoroutineScope()
    var page by rememberSaveable { mutableStateOf(start) }; var at by remember(d?.dayStart?.last(), d?.r?.nowMin, d?.demo) { mutableIntStateOf(maxOf(0, (d?.r?.nowMin ?: 1) - 1)) }
    var ask by remember { mutableStateOf<Pair<Boolean, Uri>?>(null) }; var note by remember { mutableStateOf<String?>(null) }
    BackHandler(page != "today") { page = "today" }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { it?.let { u -> ask = true to u } }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> ask = false to u } }
    val act = Act({ page = it }, { r, t -> if (!s.demo) Repo.event(c, "tag", JSONObject().put("start", r.start).put("minutes", r.minutes).put("tag", t)) },
        { f, st, m -> Repo.event(c, "mood", JSONObject().put("focus", f).put("stress", st).put("mood", m)) }, { Repo.set(c, it) },
        { create.launch("wearlab-${"%tF".format(java.util.Locale.US, System.currentTimeMillis())}.wlbackup") }, { open.launch(arrayOf("*/*")) }, { scope.launch { Repo.deleteAll(c); note = w("داده‌ی روزانه پاک شد.", "Everyday data deleted.") } })

    Column(Modifier.fillMaxSize().background(k.bg).windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 10.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("WearLab", Modifier.weight(1f), fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
            for ((p, n) in listOf("trends" to w("روندها", "Trends"), "research" to w("پژوهش", "Research"), "settings" to w("تنظیمات", "Settings"))) Box(Modifier.size(48.dp).selectable(page == p, role = Role.Tab) { page = p }.semantics { contentDescription = n }, Alignment.Center) { Icon(p, page == p) }
        }
        if (s.demo && d != null) Text(w("داده‌ی نمونه، شبیه‌سازی‌شده", "Sample data, simulated"), Modifier.fillMaxWidth().background(k.band).padding(horizontal = 18.dp, vertical = 4.dp), fontSize = 14.sp, fontWeight = FontWeight.Medium)
        val scroll = key(page) { rememberScrollState() }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(horizontal = 18.dp).padding(top = 10.dp, bottom = 28.dp).widthIn(max = 640.dp)) {
            val empty = d != null && !d.demo && d.lastImport == null
            when {
                page == "settings" -> SettingsScreen(s, act)
                page == "research" -> { val rows by produceState<List<SessionRow>?>(null, d?.lastImport) { value = withContext(Dispatchers.IO) { sessions(Store.root(c)) } }; Research(d.takeIf { !empty }, rows) }
                d == null -> Muted(w("در حال آماده کردن", "Preparing"))
                empty -> Empty(act, s)
                page == "heart" -> Heart(d); page == "sleep" -> SleepScreen(d); page == "activity" -> Activity(d); page == "mind" -> Mind(d, act); page == "trends" -> Trends(d)
                else -> Today(d, act, at) { at = it }
            }
        }
        note?.let { Text(it, Modifier.fillMaxWidth().background(k.ink).padding(horizontal = 18.dp, vertical = 12.dp), color = k.bg, fontSize = 15.sp); LaunchedEffect(it) { kotlinx.coroutines.delay(5_000); note = null } }
        Rule()
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
            for ((p, n) in listOf("today" to w("امروز", "Today"), "heart" to w("قلب", "Heart"), "sleep" to w("خواب", "Sleep"), "activity" to w("فعالیت", "Activity"), "mind" to w("ذهن", "Mind")))
                Column(Modifier.weight(1f).heightIn(min = 58.dp).selectable(page == p, role = Role.Tab) { page = p }.padding(top = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) { Icon(p, page == p); Text(n, fontSize = 13.sp, lineHeight = 20.sp, color = if (page == p) k.ink else k.mute, fontWeight = if (page == p) FontWeight.Bold else FontWeight.Normal) }
        }
    }
    ask?.let { (making, uri) -> Password(making, { ask = null }) { pw -> ask = null; note = w("در حال انجام", "Working"); scope.launch { note = withContext(Dispatchers.IO) { if (making) backup(c, uri, pw, w) else restore(c, uri, pw, w) }; if (!making) Repo.refresh(c) } } }
}

@Composable
private fun Password(making: Boolean, onCancel: () -> Unit, onOk: (CharArray) -> Unit) { val w = LocalWords.current; var a by remember { mutableStateOf("") }; var b by remember { mutableStateOf("") }; val ok = if (making) a.length >= 8 && a == b else a.isNotEmpty()
    AlertDialog(onCancel, { TextButton({ onOk(a.toCharArray()) }, enabled = ok) { Text(if (making) w("ساختن پشتیبان", "Create backup") else w("بازگرداندن", "Restore")) } }, dismissButton = { TextButton(onCancel) { Text(w("نه", "Cancel")) } },
        title = { Text(if (making) w("رمز پشتیبان", "Backup password") else w("رمز این پشتیبان", "Password of this backup"), fontWeight = FontWeight.Bold, fontSize = 20.sp) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { if (making) Text(w("دست‌کم ۸ نویسه. اگر فراموش شود، پشتیبان باز نمی‌شود؛ ما هم نسخه‌ای از آن نداریم.", "At least 8 characters. If it is forgotten the backup cannot be opened; there is no copy anywhere."), fontSize = 15.sp)
            OutlinedTextField(a, { a = it }, label = { Text(w("رمز", "Password")) }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            if (making) OutlinedTextField(b, { b = it }, label = { Text(w("تکرار رمز", "Repeat password")) }, singleLine = true, isError = b.isNotEmpty() && a != b, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)) } }) }

private fun backup(c: android.content.Context, u: Uri, pw: CharArray, w: com.wearlab.common.Words) = runCatching { c.contentResolver.openOutputStream(u, "wt")!!.use { Backup.write(Store.root(c), it, pw) } }
    .fold({ w("پشتیبان ساخته شد: ${w.num(it)} فایل.", "Backup created: $it files.") }, { w("پشتیبان ساخته نشد: ${it.message}", "Backup failed: ${it.message}") })

private fun restore(c: android.content.Context, u: Uri, pw: CharArray, w: com.wearlab.common.Words) = runCatching { c.contentResolver.openInputStream(u)!!.use { Backup.restore(it, Store.root(c), File(c.cacheDir, "restore.zip"), pw) } }
    .fold({ w("${w.num(it)} فایل تازه برگشت.", "$it new files restored.") }, { if (it is Backup.WrongPassword) w("رمز درست نیست یا فایل خراب است. چیزی تغییر نکرد.", "Wrong password or damaged file. Nothing was changed.") else w("بازگرداندن نشد: ${it.message}", "Restore failed: ${it.message}") })

private fun sessions(root: File): List<SessionRow> = root.listFiles { f -> f.isDirectory && !f.name.startsWith(DailyFormat.PREFIX) }.orEmpty().sortedByDescending { it.name }.map { d ->
    val offer = runCatching { TransferProtocol.parseOffer(File(d, Store.OFFER_FILE).readBytes()).second }.getOrDefault(emptyList())
    SessionRow(d.name, offer.count { f -> File(d, f.name).let { it.length() == f.size && TransferProtocol.sha256(it) == f.sha256 } }, offer.size, d.walkTopDown().filter { it.isFile }.sumOf { it.length() } / 1024)
}
