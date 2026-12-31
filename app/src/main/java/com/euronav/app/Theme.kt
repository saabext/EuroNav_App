package com.euronav.app

import androidx.compose.ui.graphics.Color

/** A képernyőterv nappali és éjszakai színei. */
data class Palette(
    val land: Color,
    val card: Color,
    val ink: Color,
    val sub: Color,
    val eta: Color,
    val top: Color,
)

private val Day = Palette(
    land = Color(0xFFEEF0EC),
    card = Color(0xFFFFFFFF),
    ink = Color(0xFF111A2E),
    sub = Color(0xFF566074),
    eta = Color(0xFF137A43),
    top = Color(0xFF141C30),
)

private val Night = Palette(
    land = Color(0xFF0F1521),
    card = Color(0xFF1A2233),
    ink = Color(0xFFE8EDF7),
    sub = Color(0xFFA3AEC4),
    eta = Color(0xFF4FD08A),
    top = Color(0xFF222C42),
)

fun palette(night: Boolean): Palette = if (night) Night else Day
