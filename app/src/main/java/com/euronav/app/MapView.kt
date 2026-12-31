package com.euronav.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

private const val TRUCK_Y = 0.68f

/** Döntött, menetirányba forgó térkép a kamionnal. */
@Composable
fun MapView(telemetry: Telemetry, tiles: TileStore, night: Boolean, unitsPerDp: Double) {
    val colors = palette(night)
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().background(colors.land).clipToBounds(),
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
                    rotationX = 40f
                    cameraDistance = screenHeightPx * 1.5f / 72f
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                tiles.version // olvasás: új csempénél újrarajzol
                val info = tiles.info ?: return@Canvas
                val anchor = Offset(size.width / 2f, size.height * anchorFraction)
                val unitsPerPx = unitsPerDp / density
                val zoom = info.zoomFor(unitsPerPx)
                val spanX = info.tileSpanX(zoom)
                val spanY = info.tileSpanY(zoom)
                val radius = hypot(size.width / 2f, anchor.y) * unitsPerPx
                val last = (1 shl zoom) - 1
                val fromX = floor((telemetry.x - radius - info.x1) / spanX).toInt().coerceIn(0, last)
                val toX = floor((telemetry.x + radius - info.x1) / spanX).toInt().coerceIn(0, last)
                val fromY = floor((telemetry.z - radius - info.y1) / spanY).toInt().coerceIn(0, last)
                val toY = floor((telemetry.z + radius - info.y1) / spanY).toInt().coerceIn(0, last)
                val filter = if (night) {
                    ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(0.45f, 0.48f, 0.6f, 1f) })
                } else {
                    null
                }
                val width = ceil(spanX / unitsPerPx).toInt() + 1
                val height = ceil(spanY / unitsPerPx).toInt() + 1

                withTransform({
                    rotate(-Math.toDegrees(telemetry.heading).toFloat(), anchor)
                }) {
                    for (tx in fromX..toX) {
                        for (ty in fromY..toY) {
                            val image = tiles.get(zoom, tx, ty) ?: continue
                            val left = anchor.x + (info.x1 + tx * spanX - telemetry.x) / unitsPerPx
                            val top = anchor.y + (info.y1 + ty * spanY - telemetry.z) / unitsPerPx
                            drawImage(
                                image = image,
                                dstOffset = IntOffset(floor(left).toInt(), floor(top).toInt()),
                                dstSize = IntSize(width, height),
                                colorFilter = filter,
                            )
                        }
                    }
                }

                val s = 14f * density
                val arrow = Path().apply {
                    moveTo(anchor.x, anchor.y - s * 1.4f)
                    lineTo(anchor.x + s, anchor.y + s)
                    lineTo(anchor.x, anchor.y + s * 0.4f)
                    lineTo(anchor.x - s, anchor.y + s)
                    close()
                }
                drawPath(arrow, Color(0xFFF08A1D))
                drawPath(arrow, Color.White, style = Stroke(width = 3f * density))
            }
        }
    }
}
