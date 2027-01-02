package com.euronav.app

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** A felület nappali és éjszakai színei. */
class Palette(
    /** Az üveghatású kártyák felül és alul; kicsit átlátszik rajtuk a térkép. */
    val glassTop: Color,
    val glassBottom: Color,
    val rim: Color,
    val ink: Color,
    val sub: Color,
    val divider: Color,
    val accent: Color,
    val icon: Color,
    val notice: Color,
    val warning: Color,
    val warningRim: Color,
    val alert: Color,
    val gaugeTrack: Color,
)

private val Day = Palette(
    glassTop = Color(0xEBF1F7FC),
    glassBottom = Color(0xE6F8F8F6),
    rim = Color(0xF2FFFFFF),
    ink = Color(0xFF172033),
    sub = Color(0xFF4A566E),
    divider = Color(0x406B7891),
    accent = Color(0xFF3F78DC),
    icon = Color(0xFF46536B),
    notice = Color(0xFF1558C0),
    warning = Color(0xF5FFC010),
    warningRim = Color(0xFFFFD34D),
    alert = Color(0xFFB45A00),
    gaugeTrack = Color(0xFFC3CAD6),
)

private val Night = Palette(
    glassTop = Color(0xEB24334F),
    glassBottom = Color(0xE61B273A),
    rim = Color(0x667D92B5),
    ink = Color(0xFFFFFFFF),
    sub = Color(0xFF9FB1D1),
    divider = Color(0x5C8DA0C2),
    accent = Color(0xFF6FA8FF),
    icon = Color(0xFFB0C0DC),
    notice = Color(0xFF8FC2FF),
    warning = Color(0xF5E8B026),
    warningRim = Color(0xFFFFCB45),
    alert = Color(0xFFFFB14A),
    gaugeTrack = Color(0xFF45536C),
)

fun palette(night: Boolean): Palette = if (night) Night else Day

val WarningInk = Color(0xFF33230A)
val AlarmRed = Color(0xFFB3261E)

/** Lekerekített, kissé áttetsző lap vékony világos szegéllyel és lágy árnyékkal. */
fun Modifier.panel(top: Color, bottom: Color, rim: Color, radius: Dp): Modifier = drawBehind {
    val r = radius.toPx()
    val step = 1.5.dp.toPx()
    // Az áttetsző lap alatt a rendszer árnyéka foltként átlátszana, ezért magunk rajzoljuk.
    for (i in 1..6) {
        val grow = i * step
        drawRoundRect(
            Color.Black.copy(alpha = 0.028f),
            Offset(-grow, -grow + 2 * step),
            Size(size.width + 2 * grow, size.height + 2 * grow),
            CornerRadius(r + grow),
        )
    }
    drawRoundRect(Brush.verticalGradient(listOf(top, bottom)), cornerRadius = CornerRadius(r))
    val line = 1.5.dp.toPx()
    drawRoundRect(
        rim,
        Offset(line / 2, line / 2),
        Size(size.width - line, size.height - line),
        CornerRadius(r - line / 2),
        Stroke(line),
    )
}

fun Modifier.glass(colors: Palette, radius: Dp): Modifier = panel(colors.glassTop, colors.glassBottom, colors.rim, radius)

/** A térkép színei. */
class MapColors(
    val land: Int,
    val yard: Int,
    val sand: Int,
    val block: Int,
    val green: Int,
    val majorRoad: Int,
    val minorRoad: Int,
    val roadEdge: Int,
    val roof: Int,
    val wall: Int,
    val houseLine: Int,
    val sky: Color,
    /** Ezzel lesznek a sötét alapú térképképek is ilyen színűek. */
    val tiles: ColorMatrix,
)

private val DayMap = MapColors(
    land = 0xFFEDEEE8.toInt(),
    yard = 0xFFE0E4EA.toInt(),
    sand = 0xFFEEDFC6.toInt(),
    block = 0xFFDEDBD5.toInt(),
    green = 0xFFC4DEBC.toInt(),
    majorRoad = 0xFFCBD3E0.toInt(),
    minorRoad = 0xFFFFFFFF.toInt(),
    roadEdge = 0xFFA3AFC2.toInt(),
    roof = 0xFFE0DDD8.toInt(),
    wall = 0xFFBDBAB4.toInt(),
    houseLine = 0xFF9C9A95.toInt(),
    sky = Color(0xFFD2E8F7),
    tiles = ColorMatrix(
        floatArrayOf(
            0.319f, -0.598f, 0.04f, 0f, 256.5f,
            -0.106f, -0.02f, -0.07f, 0f, 254.3f,
            0.37f, -0.784f, 0.378f, 0f, 228f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

private val NightMap = MapColors(
    land = 0xFF1C2737.toInt(),
    yard = 0xFF263246.toInt(),
    sand = 0xFF3A3A42.toInt(),
    block = 0xFF2C3A53.toInt(),
    green = 0xFF23433D.toInt(),
    majorRoad = 0xFF43536F.toInt(),
    minorRoad = 0xFF4C6184.toInt(),
    roadEdge = 0xFF131C2A.toInt(),
    roof = 0xFF303F5B.toInt(),
    wall = 0xFF1F2A3E.toInt(),
    houseLine = 0xFF121A28.toInt(),
    sky = Color(0xFF2A3F66),
    tiles = ColorMatrix(
        floatArrayOf(
            0.343f, -0.309f, 0.245f, 0f, 2.5f,
            0.041f, 0.143f, 0.133f, 0f, 11.4f,
            0.492f, -0.498f, 0.435f, 0f, 14f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

fun mapColors(night: Boolean): MapColors = if (night) NightMap else DayMap
