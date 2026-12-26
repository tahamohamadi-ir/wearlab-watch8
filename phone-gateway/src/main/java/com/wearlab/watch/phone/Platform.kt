package com.wearlab.watch.phone

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.wearlab.watch.gateway.R

// What the shared screens need from the platform; the Windows app has its own version of this file.

@OptIn(ExperimentalTextApi::class)
val Vazir = FontFamily(listOf(300, 400, 500, 700, 800).map { Font(R.font.vazirmatn, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it))) })

val APP_VERSION: String = com.wearlab.watch.gateway.BuildConfig.VERSION_NAME
