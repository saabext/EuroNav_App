package com.euronav.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import kotlin.math.abs
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot

private const val TRUCK_Y = 0.68f
private const val TILT_DEGREES = 40f
private const val MAX_TILES = 100

/** Eddig a nézetig (méter/dp) látszanak a jelzőlámpák, illetve az átjárók ikonjai. */
private const val LIGHTS_UNTIL = 2.0
private const val CROSSINGS_UNTIL = 4.5

/** Döntött, menetirányba forgó térkép a kamionnal. */
@Composable
fun MapView(
    telemetry: Telemetry,
    tiles: TileStore,
    details: MapDetails,
    graph: RoadGraph?,
    signs: RoadSigns?,
    route: Route?,
    routeSegment: Int,
    night: Boolean,
    unitsPerDp: Double,
    freeView: FreeView?,
    onFreeView: (FreeView) -> Unit,
    onZoomBy: (Float) -> Unit,
) {
    val colors = palette(night)
    // A mozdulatfigyelő nem indul újra minden kerettel, ezért a friss értékeket így éri el.
    val currentTelemetry by rememberUpdatedState(telemetry)
    val currentView by rememberUpdatedState(freeView)
    val currentScale by rememberUpdatedState(unitsPerDp)
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.land)
            .clipToBounds()
            .pointerInput(Unit) {
                // Egy mozdulaton belül több esemény is jöhet két rajzolás között, ezért helyben is követjük.
                var last: FreeView? = null
                var seen: FreeView? = null
                detectTransformGestures { _, pan, zoom, rotation ->
                    if (zoom != 1f) onZoomBy(zoom)
                    if (pan.x == 0f && pan.y == 0f && rotation == 0f) return@detectTransformGestures
                    val shown = currentView
                    if (shown !== seen) {
                        last = shown
                        seen = shown
                    }
                    val start = last ?: currentTelemetry.let { FreeView(it.x, it.z, it.heading) }
                    val tilt = cos(Math.toRadians(TILT_DEGREES.toDouble()))
                    val next = start.moved(
                        panX = pan.x.toDouble(),
                        panY = pan.y / tilt,
                        rotationDegrees = rotation.toDouble(),
                        unitsPerPx = currentScale / density,
                    )
                    last = next
                    onFreeView(next)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val density = LocalDensity.current.density
        val screenHeightPx = constraints.maxHeight.toFloat()
        // A vászon nagyobb a képernyőnél, hogy döntve és forgatva se maradjon üres sarok.
        val canvasWidth = maxWidth * 2
        val canvasHeight = maxHeight * 2
        val anchorFraction = 0.5f + (TRUCK_Y - 0.5f) / 2f

        Box(
            modifier = Modifier
                .requiredSize(canvasWidth, canvasHeight)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0.5f, anchorFraction)
                    rotationX = TILT_DEGREES
                    cameraDistance = screenHeightPx * 1.5f / 72f
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                tiles.version // olvasás: új csempénél újrarajzol
                val info = tiles.info ?: return@Canvas
                val anchor = Offset(size.width / 2f, size.height * anchorFraction)
                val unitsPerPx = unitsPerDp / density
                val radius = hypot(size.width / 2f, anchor.y) * unitsPerPx
                val zoom = info.zoomForView(unitsPerPx, radius, MAX_TILES)
                val spanX = info.tileSpanX(zoom)
                val spanY = info.tileSpanY(zoom)
                val centerX = freeView?.x ?: telemetry.x
                val centerZ = freeView?.z ?: telemetry.z
                val bearing = freeView?.bearing ?: telemetry.heading
                val last = (1 shl zoom) - 1
                val fromX = floor((centerX - radius - info.x1) / spanX).toInt().coerceIn(0, last)
                val toX = floor((centerX + radius - info.x1) / spanX).toInt().coerceIn(0, last)
                val fromY = floor((centerZ - radius - info.y1) / spanY).toInt().coerceIn(0, last)
                val toY = floor((centerZ + radius - info.y1) / spanY).toInt().coerceIn(0, last)
                val filter = if (night) {
                    ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(0.45f, 0.48f, 0.6f, 1f) })
                } else {
                    null
                }
                val width = ceil(spanX / unitsPerPx).toInt() + 1
                val height = ceil(spanY / unitsPerPx).toInt() + 1

                // A kamionhoz legközelebbi csempék jönnek először.
                val midX = (centerX - info.x1) / spanX - 0.5
                val midY = (centerZ - info.y1) / spanY - 0.5
                val visible = (fromX..toX)
                    .flatMap { tx -> (fromY..toY).map { ty -> tx to ty } }
                    .sortedBy { (tx, ty) -> (tx - midX) * (tx - midX) + (ty - midY) * (ty - midY) }

                // Durva előkép: kevés, nagy csempe, amely azonnal kitölti a területet.
                val coarse = (zoom - 3).coerceAtLeast(info.minZoom)
                val step = zoom - coarse
                if (step > 0) {
                    visible.map { (tx, ty) -> (tx shr step) to (ty shr step) }
                        .distinct()
                        .forEach { (px, py) -> tiles.get(coarse, px, py) }
                }

                withTransform({
                    rotate(-Math.toDegrees(bearing).toFloat(), anchor)
                }) {
                    for ((tx, ty) in visible) {
                        val left = anchor.x + (info.x1 + tx * spanX - centerX) / unitsPerPx
                        val top = anchor.y + (info.y1 + ty * spanY - centerZ) / unitsPerPx
                        val offset = IntOffset(floor(left).toInt(), floor(top).toInt())
                        val target = IntSize(width, height)
                        val image = tiles.get(zoom, tx, ty)
                        if (image != null) {
                            drawImage(image, dstOffset = offset, dstSize = target, colorFilter = filter)
                        } else if (step > 0) {
                            val parent = tiles.peek(coarse, tx shr step, ty shr step) ?: continue
                            val parts = 1 shl step
                            val part = IntSize(parent.width / parts, parent.height / parts)
                            drawImage(
                                image = parent,
                                srcOffset = IntOffset((tx % parts) * part.width, (ty % parts) * part.height),
                                srcSize = part,
                                dstOffset = offset,
                                dstSize = target,
                                colorFilter = filter,
                            )
                        }
                    }
                }

                withTransform({
                    rotate(-Math.toDegrees(bearing).toFloat(), anchor)
                }) {
                    details.draw(this, graph, night, anchor, centerX, centerZ, bearing, unitsPerPx, unitsPerDp)
                }

                if (route != null) {
                    withTransform({
                        rotate(-Math.toDegrees(bearing).toFloat(), anchor)
                    }) {
                        drawRoute(route, routeSegment, telemetry, anchor, centerX, centerZ, unitsPerPx, radius, density)
                    }
                }

                if (signs != null && unitsPerDp <= CROSSINGS_UNTIL) {
                    withTransform({
                        rotate(-Math.toDegrees(bearing).toFloat(), anchor)
                    }) {
                        for (sign in signs.near(centerX, centerZ, radius)) {
                            if (sign.kind == SignKind.TRAFFIC_LIGHT && unitsPerDp > LIGHTS_UNTIL) continue
                            val at = Offset(
                                (anchor.x + (sign.x - centerX) / unitsPerPx).toFloat(),
                                (anchor.y + (sign.z - centerZ) / unitsPerPx).toFloat(),
                            )
                            // Az ikon a képernyőhöz képest álljon egyenesen.
                            withTransform({ rotate(Math.toDegrees(bearing).toFloat(), at) }) {
                                if (sign.kind == SignKind.TRAFFIC_LIGHT) trafficLight(at, density) else levelCrossing(at, 13f * density)
                            }
                        }
                    }
                }

                val s = 14f * density
                val truck = Offset(
                    (anchor.x + (telemetry.x - centerX) / unitsPerPx).toFloat(),
                    (anchor.y + (telemetry.z - centerZ) / unitsPerPx).toFloat(),
                )
                val arrow = Path().apply {
                    moveTo(truck.x, truck.y - s * 1.4f)
                    lineTo(truck.x + s, truck.y + s)
                    lineTo(truck.x, truck.y + s * 0.4f)
                    lineTo(truck.x - s, truck.y + s)
                    close()
                }
                // A nyíl a térképpel együtt fordul, ezen belül a kamion saját irányába áll.
                withTransform({
                    rotate(-Math.toDegrees(bearing).toFloat(), anchor)
                    rotate(Math.toDegrees(telemetry.heading).toFloat(), truck)
                }) {
                    drawPath(arrow, Color(0xFFF08A1D))
                    drawPath(arrow, Color.White, style = Stroke(width = 3f * density))
                }
            }
        }
    }
}

/** A hátralévő útvonal kék vonala; a kompszakasz szaggatott. */
private fun DrawScope.drawRoute(
    route: Route,
    segment: Int,
    telemetry: Telemetry,
    anchor: Offset,
    centerX: Double,
    centerZ: Double,
    unitsPerPx: Double,
    radius: Double,
    density: Float,
) {
    fun screen(x: Double, z: Double) = Offset(
        (anchor.x + (x - centerX) / unitsPerPx).toFloat(),
        (anchor.y + (z - centerZ) / unitsPerPx).toFloat(),
    )

    val road = Path()
    val water = Path()
    var last = screen(telemetry.x, telemetry.z)
    var drawing: Path? = null
    val minStep = 3f * density
    for (i in segment + 1 until route.size) {
        val x = route.x(i).toDouble()
        val z = route.z(i).toDouble()
        val point = screen(x, z)
        val isWater = route.ferry[i - 1]
        val visible = abs(x - centerX) < radius * 1.5 && abs(z - centerZ) < radius * 1.5
        val previousVisible = abs(route.x(i - 1) - centerX) < radius * 1.5 && abs(route.z(i - 1) - centerZ) < radius * 1.5
        if (!visible && !previousVisible && !isWater) {
            drawing = null
            last = point
            continue
        }
        // Az egymásra torlódó pontokat kihagyjuk.
        if (drawing != null && !isWater && (point - last).getDistance() < minStep && i < route.size - 1) continue
        val target = if (isWater) water else road
        if (drawing !== target) {
            target.moveTo(last.x, last.y)
            drawing = target
        }
        target.lineTo(point.x, point.y)
        last = point
    }
    val round = StrokeCap.Round
    drawPath(road, Color(0xFF0B3D91), style = Stroke(width = 10f * density, cap = round, join = StrokeJoin.Round))
    drawPath(road, Color(0xFF2B7BFF), style = Stroke(width = 7f * density, cap = round, join = StrokeJoin.Round))
    drawPath(
        water,
        Color(0xFF2B7BFF),
        style = Stroke(
            width = 5f * density,
            cap = round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f * density, 10f * density)),
        ),
    )
}

private fun DrawScope.trafficLight(center: Offset, density: Float) {
    val width = 13f * density
    val height = 30f * density
    val corner = Offset(center.x - width / 2, center.y - height / 2)
    val rounding = CornerRadius(4f * density)
    drawRoundRect(Color(0xFF14181F), corner, Size(width, height), rounding)
    drawRoundRect(Color.White, corner, Size(width, height), rounding, Stroke(1.5f * density))
    val lamps = listOf(Color(0xFFFF4D42), Color(0xFFFFC53D), Color(0xFF3DDC84))
    lamps.forEachIndexed { i, color -> drawCircle(color, 3.4f * density, Offset(center.x, center.y + (i - 1) * 9f * density)) }
}

/** Sárga háromszög andráskereszttel. */
fun DrawScope.levelCrossing(center: Offset, radius: Float) {
    val triangle = Path().apply {
        moveTo(center.x, center.y - radius)
        lineTo(center.x + radius * 1.05f, center.y + radius * 0.8f)
        lineTo(center.x - radius * 1.05f, center.y + radius * 0.8f)
        close()
    }
    drawPath(triangle, Color(0xFFFFD23D))
    drawPath(triangle, Color(0xFFD92D27), style = Stroke(radius * 0.2f, join = StrokeJoin.Round))
    val c = Offset(center.x, center.y + radius * 0.25f)
    val arm = radius * 0.3f
    val ink = Color(0xFF14181F)
    drawLine(ink, Offset(c.x - arm, c.y - arm), Offset(c.x + arm, c.y + arm), radius * 0.17f, StrokeCap.Round)
    drawLine(ink, Offset(c.x + arm, c.y - arm), Offset(c.x - arm, c.y + arm), radius * 0.17f, StrokeCap.Round)
}
