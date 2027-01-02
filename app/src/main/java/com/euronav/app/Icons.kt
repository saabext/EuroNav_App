package com.euronav.app

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** A gombok rajzai 24×24-es rácson, a rajzterületre nagyítva. */
private fun DrawScope.shape(vararg points: Float, color: Color, line: Float = 0f, closed: Boolean = true) {
    val u = size.minDimension / 24f
    val path = Path().apply {
        moveTo(points[0] * u, points[1] * u)
        for (i in 2 until points.size step 2) lineTo(points[i] * u, points[i + 1] * u)
        if (closed) close()
    }
    drawPath(path, color, style = if (line > 0) Stroke(line * u, cap = StrokeCap.Round, join = StrokeJoin.Round) else Fill)
}

/** Gombostű célkereszttel: cél kiválasztása. */
fun DrawScope.targetIcon(color: Color) {
    val u = size.minDimension / 24f
    val c = Offset(12 * u, 10 * u)
    shape(5.2f, 14.2f, 8.6f, 17f, 15.4f, 17f, 18.8f, 14.2f, 12f, 23.4f, color = color)
    drawCircle(color, 7f * u, c, style = Stroke(2.2f * u))
    drawCircle(color, 2.7f * u, c)
    val ticks = listOf(Offset(0f, -1f), Offset(1f, 0f), Offset(-1f, 0f))
    for (d in ticks) drawLine(color, c + d * (4.6f * u), c + d * (9.8f * u), 1.7f * u, StrokeCap.Round)
}

/** Doboz: a fuvar adatai. */
fun DrawScope.boxIcon(color: Color) {
    shape(12f, 1.6f, 21.4f, 6.2f, 12f, 10.8f, 2.6f, 6.2f, color = color)
    shape(2f, 7.8f, 11.3f, 12.4f, 11.3f, 22.6f, 2f, 17.9f, color = color.copy(alpha = color.alpha * 0.82f))
    shape(22f, 7.8f, 12.7f, 12.4f, 12.7f, 22.6f, 22f, 17.9f, color = color.copy(alpha = color.alpha * 0.92f))
}

/** Hangszóró: hullámokkal minden hang, felkiáltójellel csak a figyelmeztetések, áthúzva néma. */
fun DrawScope.speakerIcon(color: Color, mode: VoiceMode) {
    val u = size.minDimension / 24f
    shape(2.2f, 8.6f, 6.4f, 8.6f, 11.8f, 3.8f, 11.8f, 20.2f, 6.4f, 15.4f, 2.2f, 15.4f, color = color)
    shape(2.2f, 8.6f, 6.4f, 8.6f, 11.8f, 3.8f, 11.8f, 20.2f, 6.4f, 15.4f, 2.2f, 15.4f, color = color, line = 1.4f)
    when (mode) {
        VoiceMode.ALL -> for (r in listOf(4f, 8f)) {
            drawArc(
                color, -48f, 96f, false,
                Offset((13f - r) * u, (12f - r) * u), Size(2 * r * u, 2 * r * u),
                style = Stroke(1.9f * u, cap = StrokeCap.Round),
            )
        }
        VoiceMode.WARNINGS -> {
            shape(18.4f, 5f, 18.4f, 13f, color = color, line = 2.6f, closed = false)
            drawCircle(color, 1.6f * u, Offset(18.4f * u, 18f * u))
        }
        VoiceMode.MUTE -> {
            shape(15.6f, 9f, 21.6f, 15f, color = color, line = 2f, closed = false)
            shape(21.6f, 9f, 15.6f, 15f, color = color, line = 2f, closed = false)
        }
    }
}

/** Fogaskerék: beállítások. */
fun DrawScope.gearIcon(color: Color) {
    val u = size.minDimension / 24f
    val c = Offset(12 * u, 12 * u)
    val teeth = Path()
    for (i in 0 until 8) {
        val middle = i * PI / 4
        listOf(-0.30 to 7.4, -0.19 to 11.0, 0.19 to 11.0, 0.30 to 7.4).forEachIndexed { n, (turn, r) ->
            val x = c.x + (sin(middle + turn) * r * u).toFloat()
            val y = c.y - (cos(middle + turn) * r * u).toFloat()
            if (i == 0 && n == 0) teeth.moveTo(x, y) else teeth.lineTo(x, y)
        }
    }
    teeth.close()
    // A középső lyuk a vonal és a fogak között marad ki.
    val hole = Path().apply {
        addPath(teeth)
        fillType = PathFillType.EvenOdd
        addOval(Rect(c, 3.6f * u))
    }
    drawPath(hole, color)
}

/** Iránytű nyila: vissza a kamionhoz. */
fun DrawScope.followIcon(color: Color) = shape(12f, 2f, 20.4f, 21f, 12f, 16.8f, 3.6f, 21f, color = color)

/** Vasúti sorompós tábla: piros háromszögben kerítés. */
fun DrawScope.levelCrossing(center: Offset, radius: Float, fill: Color? = Color(0xFFFFD23D)) {
    val triangle = Path().apply {
        moveTo(center.x, center.y - radius * 0.9f)
        lineTo(center.x + radius * 1.02f, center.y + radius * 0.82f)
        lineTo(center.x - radius * 1.02f, center.y + radius * 0.82f)
        close()
    }
    if (fill != null) drawPath(triangle, fill)
    drawPath(triangle, Color(0xFFE02A2A), style = Stroke(radius * 0.19f, join = StrokeJoin.Round))
    val post = radius * 0.1f
    for (i in 0 until 4) {
        val x = center.x + (i - 1.5f) * radius * 0.21f
        drawRoundRect(
            WarningInk, Offset(x - post / 2, center.y - radius * 0.02f), Size(post, radius * 0.56f), CornerRadius(post * 0.3f),
        )
    }
    for (y in listOf(0.12f, 0.33f)) {
        drawRect(WarningInk, Offset(center.x - radius * 0.42f, center.y + radius * y), Size(radius * 0.84f, post))
    }
}
