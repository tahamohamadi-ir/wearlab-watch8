package com.wearlab.watch.phone

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wearlab.common.TransferProtocol
import com.wearlab.common.daily.DailyFormat
import java.io.File

private val ICON = mapOf(
    "today" to "M7 3v18M12 6h7M12 12h5M12 18h7", "heart" to "M3 12h4l2-6 4 12 3-8 1.5 2H21", "sleep" to "M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5Z",
    "activity" to "M13 4.5a1.5 1.5 0 1 0 .01 0M7 11l4-3 3 2 1.5 3H19M11 14l3 2-1 5M10 15l-3 5", "mind" to "M12 21a9 9 0 1 0-9-9c0 2 .6 3.8 1.7 5.2L4 21l3.8-1A9 9 0 0 0 12 21ZM8.5 14c1.8 2 5.2 2 7 0",
    "trends" to "M4 18V9M9 18V5M14 18v-7M19 18V8", "research" to "M10 3h4M11 3v6l-5 9a2 2 0 0 0 2 3h8a2 2 0 0 0 2-3l-5-9V3M8 15h8", "settings" to "M4 7h9M17 7h3M4 17h3M11 17h9M15 5v4M9 15v4",
    "compare" to "M4 4h6v16H4ZM14 4h6v16h-6Z", "export" to "M12 4v11M8 11l4 4 4-4M5 20h14", "open" to "M3 6h6l2 2.5h10V19H3Z",
)

@Composable
fun Icon(id: String, on: Boolean) { val k = LocalInk.current; val p = remember(id) { PathParser().parsePathString(ICON.getValue(id)).toPath() }
    Canvas(Modifier.size(24.dp)) { scale(size.width / 24f, pivot = Offset.Zero) { drawPath(p, if (on) k.ink else k.mute, style = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)) } } }

@Composable
fun Password(making: Boolean, onCancel: () -> Unit, okLabel: String? = null, onOk: (CharArray) -> Unit) { val w = LocalWords.current; var a by remember { mutableStateOf("") }; var b by remember { mutableStateOf("") }; val ok = if (making) a.length >= 8 && a == b else a.isNotEmpty()
    AlertDialog(onCancel, { TextButton({ onOk(a.toCharArray()) }, enabled = ok) { Text(if (making) w("ساختن پشتیبان", "Create backup") else okLabel ?: w("بازگرداندن", "Restore")) } }, dismissButton = { TextButton(onCancel) { Text(w("نه", "Cancel")) } },
        title = { Text(if (making) w("رمز پشتیبان", "Backup password") else w("رمز این پشتیبان", "Password of this backup"), fontWeight = FontWeight.Bold, fontSize = 20.sp) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { if (making) Text(w("دست‌کم ۸ نویسه. اگر فراموش شود، پشتیبان باز نمی‌شود؛ ما هم نسخه‌ای از آن نداریم.", "At least 8 characters. If it is forgotten the backup cannot be opened; there is no copy anywhere."), fontSize = 15.sp)
            OutlinedTextField(a, { a = it }, label = { Text(w("رمز", "Password")) }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            if (making) OutlinedTextField(b, { b = it }, label = { Text(w("تکرار رمز", "Repeat password")) }, singleLine = true, isError = b.isNotEmpty() && a != b, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)) } }) }

/** The list of files the watch announced, kept beside a received recording. */
const val OFFER_FILE = ".offer.json"

fun sessions(root: File): List<SessionRow> = root.listFiles { f -> f.isDirectory && !f.name.startsWith(DailyFormat.PREFIX) }.orEmpty().sortedByDescending { it.name }.map { d ->
    val offer = runCatching { TransferProtocol.parseOffer(File(d, OFFER_FILE).readBytes()).second }.getOrDefault(emptyList())
    SessionRow(d.name, offer.count { f -> File(d, f.name).let { it.length() == f.size && TransferProtocol.sha256(it) == f.sha256 } }, offer.size, d.walkTopDown().filter { it.isFile }.sumOf { it.length() } / 1024)
}
