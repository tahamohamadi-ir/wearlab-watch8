package com.wearlab.watch.phone

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import com.wearlab.common.Words
import com.wearlab.watch.gateway.R

/** Colours of the approved prototype; the four data colours passed the colour-vision and contrast checks in both themes. */
class Ink(
    val bg: Color, val ink: Color, val mute: Color, val line: Color, val band: Color, val soft: Color,
    val sleep: Color, val act: Color, val mood: Color, val out: Color, val dark: Boolean,
)

private val Light = Ink(Color(0xFFFFFFFF), Color(0xFF10272E), Color(0xFF54696F), Color(0xFFDBE5E7), Color(0xFFD3E6E8), Color(0xFFEFF5F6), Color(0xFF4A55B8), Color(0xFF00958C), Color(0xFFB9770E), Color(0xFFA3164A), false)
private val Dark = Ink(Color(0xFF0F2027), Color(0xFFE9F1F2), Color(0xFF9DB3B8), Color(0xFF24383F), Color(0xFF21434B), Color(0xFF172C34), Color(0xFF7A88E0), Color(0xFF00A3A3), Color(0xFFB8901F), Color(0xFFE0455E), true)

val LocalInk = staticCompositionLocalOf { Light }
val LocalWords = staticCompositionLocalOf { Words(false) }

@OptIn(ExperimentalTextApi::class)
val Vazir = FontFamily(listOf(300, 400, 500, 700, 800).map { Font(R.font.vazirmatn, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it))) })

@Composable
fun AppTheme(s: Settings, content: @Composable () -> Unit) {
    val dark = when (s.theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val k = if (dark) Dark else Light; val w = remember(s.lang) { s.words() }
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(primary = k.ink, onPrimary = k.bg, background = k.bg, onBackground = k.ink, surface = k.bg, onSurface = k.ink, onSurfaceVariant = k.mute, surfaceContainerHigh = k.soft, outline = k.mute, error = k.out)
    CompositionLocalProvider(LocalInk provides k, LocalWords provides w, LocalLayoutDirection provides if (w.fa) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        MaterialTheme(scheme) { CompositionLocalProvider(LocalTextStyle provides TextStyle(fontFamily = Vazir, fontSize = 16.sp, lineHeight = 26.sp, color = k.ink), content = content) }
    }
}
