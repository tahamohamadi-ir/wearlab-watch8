package com.wearlab.watch.phone

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font

// The Windows side of what the shared screens need; the phone has its own version of this file.

/** Compose for Windows takes no variable fonts, so the five weights are fixed instances of the phone's Vazirmatn (OFL). */
val Vazir = FontFamily(listOf(300, 400, 500, 700, 800).map { Font("font/vazirmatn-$it.ttf", FontWeight(it)) })

const val APP_VERSION = "0.10.0"
