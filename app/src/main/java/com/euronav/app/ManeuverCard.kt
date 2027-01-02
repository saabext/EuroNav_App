package com.euronav.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin

private val LaneGood = Color(0xFF1784FF)

/** A következő irányváltás: nyíl, távolság, utasítás és alatta a sávok. */
@Composable
fun ManeuverContent(guidance: Guidance, destination: String, colors: Palette) {
    val next = guidance.next
    Row(verticalAlignment = Alignment.CenterVertically) {
        ManeuverIcon(next, colors.ink, Modifier.size(58.dp))
        Spacer(Modifier.width(22.dp))
        Column(Modifier.weight(1f)) {
            Text(
                formatDistance(guidance.distance),
                color = colors.ink,
                fontSize = 40.sp,
                lineHeight = 44.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            val arriving = next.action == Action.ARRIVE && destination.isNotBlank()
            Text(
                if (arriving) destination else next.text,
                color = colors.sub,
                fontSize = if (arriving) 17.sp else 21.sp,
                lineHeight = if (arriving) 21.sp else 26.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        guidance.then?.let {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Utána", color = colors.sub, fontSize = 12.sp)
                ManeuverIcon(it, colors.ink, Modifier.size(32.dp))
            }
        }
    }
    guidance.laneChoice?.let { junction ->
        Spacer(Modifier.height(10.dp))
        if (junction !== guidance.next) {
            Text("${formatDistance(guidance.laneDistance)}: maradj egyenesen", color = colors.sub, fontSize = 13.sp)
            Spacer(Modifier.height(4.dp))
        }
        LaneStrip(junction.lanes, colors)
    }
}

@Composable
private fun LaneStrip(lanes: List<Lane>, colors: Palette) {
    val good = lanes.indices.filter { lanes[it].good }.joinToString { "${it + 1}." }
    Row(
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Jó sáv balról: $good a ${lanes.size} közül" },
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        for (lane in lanes) {
            Box(
                modifier = Modifier
                    .size(width = 44.dp, height = 48.dp)
                    .background(if (lane.good) LaneGood else colors.ink.copy(alpha = 0.09f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.size(34.dp)) {
                    val color = if (lane.good) Color.White else colors.sub.copy(alpha = 0.7f)
                    if (lane.arrows.isEmpty()) {
                        cross(color)
                    } else {
                        for (action in lane.arrows) {
                            bentArrow(arrowAngle(action).toFloat(), color, 3.dp.toPx(), shared = lane.arrows.size > 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ManeuverIcon(maneuver: Maneuver, color: Color, modifier: Modifier) {
    Canvas(modifier.semantics { contentDescription = maneuver.text }) {
        val width = size.minDimension * 0.15f
        when (maneuver.action) {
            Action.ROUNDABOUT -> roundabout(maneuver.angle.toFloat(), color, width * 0.85f)
            Action.FERRY -> ferry(color, width * 0.75f)
            Action.ARRIVE -> flag(color, width * 0.75f)
            Action.PARKING -> parking(center, size.minDimension / 26f, fuel = false)
            Action.REST_AREA -> parking(center, size.minDimension / 42f, fuel = true)
            else -> bentArrow(arrowAngle(maneuver.action).toFloat(), color, width)
        }
    }
}

private fun direction(angle: Float): Offset {
    val a = Math.toRadians(angle.toDouble())
    return Offset(sin(a).toFloat(), -cos(a).toFloat())
}

private fun DrawScope.arrowHead(tip: Offset, dir: Offset, length: Float, color: Color) {
    val side = Offset(-dir.y, dir.x)
    val base = tip - dir * length
    val head = Path().apply {
        moveTo(tip.x, tip.y)
        val left = base + side * (length * 0.75f)
        val right = base - side * (length * 0.75f)
        lineTo(left.x, left.y)
        lineTo(right.x, right.y)
        close()
    }
    drawPath(head, color)
    drawPath(head, color, style = Stroke(length * 0.16f, join = StrokeJoin.Round))
}

/**
 * Alulról induló, majd a megadott irányba forduló nyíl.
 * @param shared több nyíl van egy sávban: a száruk középen közös
 */
private fun DrawScope.bentArrow(angle: Float, color: Color, width: Float, shared: Boolean = false) {
    val s = size.minDimension
    val stroke = Stroke(width, cap = StrokeCap.Butt, join = StrokeJoin.Round)
    val head = width * if (shared) 2.2f else 1.9f
    if (angle <= -179f) {
        val left = s * 0.28f
        val right = s * 0.72f
        val path = Path().apply {
            moveTo(right, s * 0.9f)
            lineTo(right, s * 0.4f)
            cubicTo(right, s * 0.05f, left, s * 0.05f, left, s * 0.4f)
            lineTo(left, s * 0.6f)
        }
        drawPath(path, color, style = stroke)
        arrowHead(Offset(left, s * 0.6f + head), Offset(0f, 1f), head, color)
        return
    }
    val dir = direction(angle)
    val bend = Offset(
        if (shared) s * 0.5f else s * (0.5f - dir.x * 0.2f),
        s * if (angle == 0f) 0.5f else if (shared) 0.6f else 0.48f,
    )
    val tip = if (angle == 0f) Offset(s * 0.5f, s * 0.08f) else bend + dir * (s * if (shared) 0.46f else 0.52f)
    val end = tip - dir * head
    val path = Path().apply {
        moveTo(bend.x, s * 0.92f)
        lineTo(bend.x, bend.y + s * 0.14f)
        quadraticTo(bend.x, bend.y, bend.x + dir.x * s * 0.14f, bend.y + dir.y * s * 0.14f)
        lineTo(end.x, end.y)
    }
    drawPath(path, color, style = stroke)
    arrowHead(tip, dir, head, color)
}

private fun DrawScope.roundabout(angle: Float, color: Color, width: Float) {
    val s = size.minDimension
    val center = Offset(s * 0.5f, s * 0.46f)
    val radius = s * 0.17f
    drawCircle(color, radius, center, style = Stroke(width * 0.8f))
    drawLine(color, Offset(center.x, center.y + radius), Offset(center.x, s * 0.95f), width, StrokeCap.Round)
    // A visszafordulás nyila ne essen egybe a behajtással.
    val dir = direction(if (angle > 150f || angle < -150f) -150f else angle)
    val head = width * 2.2f
    val tip = center + dir * (s * 0.46f)
    drawLine(color, center + dir * radius, tip - dir * head, width, StrokeCap.Round)
    arrowHead(tip, dir, head, color)
}

private fun DrawScope.ferry(color: Color, width: Float) {
    val s = size.minDimension
    val hull = Path().apply {
        moveTo(s * 0.12f, s * 0.55f)
        lineTo(s * 0.88f, s * 0.55f)
        lineTo(s * 0.74f, s * 0.8f)
        lineTo(s * 0.26f, s * 0.8f)
        close()
    }
    drawPath(hull, color)
    drawRect(color, Offset(s * 0.3f, s * 0.3f), Size(s * 0.4f, s * 0.18f))
    drawLine(color, Offset(s * 0.1f, s * 0.92f), Offset(s * 0.9f, s * 0.92f), width * 0.6f, StrokeCap.Round)
}

private fun DrawScope.flag(color: Color, width: Float) {
    val s = size.minDimension
    drawLine(color, Offset(s * 0.28f, s * 0.1f), Offset(s * 0.28f, s * 0.92f), width, StrokeCap.Round)
    drawRect(color, Offset(s * 0.28f, s * 0.12f), Size(s * 0.52f, s * 0.36f))
}

private fun DrawScope.cross(color: Color) {
    val s = size.minDimension
    val w = 3.dp.toPx()
    drawLine(color, Offset(s * 0.3f, s * 0.3f), Offset(s * 0.7f, s * 0.7f), w, StrokeCap.Round)
    drawLine(color, Offset(s * 0.7f, s * 0.3f), Offset(s * 0.3f, s * 0.7f), w, StrokeCap.Round)
}
