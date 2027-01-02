package com.euronav.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontFamily

/** Az iPhone saját betűje; közel áll az Android-app Inter betűjéhez. */
val AppFont: FontFamily = FontFamily.Default

/** Az iPhone a rendszer világos vagy sötét módja szerint választja a felső sáv színét. */
@Composable
fun SystemBarColors(@Suppress("UNUSED_PARAMETER") night: Boolean) = Unit
