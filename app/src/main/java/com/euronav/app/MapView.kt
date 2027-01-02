package com.euronav.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

private const val MAX_TILES = 100

/** Eddig a nézetig (méter/dp) látszanak a választható célok ikonjai. */
private const val PLACES_UNTIL = 4.5

/** A cégikonok magassága a kamion közelében (dp); a szélességük négyszer ekkora. */
private const val LOGO_HEIGHT = 24f

/** Az útszámok és más táblák magassága (dp). */
private const val ICON_HEIGHT = 20f

/** Eddig a nézetig (méter/dp) látszanak az ikonok; a gyors haladás tág nézete 4 méter/dp. */
private fun visibleUntil(kind: SignKind): Double = when (kind) {
    SignKind.TRAFFIC_LIGHT -> 2.0
    SignKind.LEVEL_CROSSING, SignKind.PARKING, SignKind.SPEED_CAMERA -> 4.5
    SignKind.REST_AREA -> WIDEST_ZOOM
}

/** Döntött, menetirányba forgó térkép a kamionnal. */
@Composable
fun MapView(
    camera: MapCamera,
    tiles: TileStore,
    details: MapDetails,
    graph: RoadGraph?,
    signs: RoadSigns?,
    route: Route?,
    routeSegment: Int,
    night: Boolean,
    freeView: FreeView?,
    onFreeView: (FreeView) -> Unit,
    onZoomBy: (Float) -> Unit,
    logos: Map<String, ImageBitmap>,
    places: List<Place>,
    destination: Destination?,
    friendName: String,
    /** Hosszú nyomás a térkép egy pontján. */
    onMark: (Double, Double) -> Unit,
) {
    // A mozdulatfigyelő nem indul újra minden kerettel, ezért a friss értékeket így éri el.
    val textMeasurer = rememberTextMeasurer()
    val currentView by rememberUpdatedState(freeView)
    val currentPlaces by rememberUpdatedState(places)
    val currentMark by rememberUpdatedState(onMark)
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(mapColors(night).land))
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
                    val start = last ?: camera.pose.let { FreeView(it.x, it.z, it.heading) }
                    val tilt = cos(Math.toRadians(Perspective.TILT_DEGREES))
                    val next = start.moved(
                        panX = pan.x.toDouble(),
                        panY = pan.y / tilt,
                        rotationDegrees = rotation.toDouble(),
                        unitsPerPx = camera.unitsPerDp / density,
                    )
                    last = next
                    onFreeView(next)
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(onLongPress = { at ->
                    val view = Perspective(size.width.toFloat(), size.height.toFloat())
                    val (right, forward) = view.groundAt(at.x, at.y) ?: return@detectTapGestures
                    val unitsPerDp = camera.unitsPerDp
                    val scale = unitsPerDp / density
                    val eye = currentView ?: camera.pose.let { FreeView(it.x, it.z, it.heading) }
                    val x = eye.x + (right * cos(eye.bearing) + forward * sin(eye.bearing)) * scale
                    val z = eye.z + (right * sin(eye.bearing) - forward * cos(eye.bearing)) * scale
                    // Ikonra (vagy közvetlenül mellé) nyomva maga a hely a cél; az ikon a helye fölött áll.
                    val near = currentPlaces.takeIf { unitsPerDp <= PLACES_UNTIL }.orEmpty()
                        .minByOrNull { hypot(it.x - x, it.z - z) }
                        ?.takeIf { hypot(it.x - x, it.z - z) < 36 * unitsPerDp / view.scale(forward) }
                    currentMark(near?.x ?: x, near?.z ?: z)
                })
            },
        contentAlignment = Alignment.Center,
    ) {
        val density = LocalDensity.current.density
        val view = remember(constraints) { Perspective(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat()) }
        // A vászon a kamionnál a képernyőhöz igazodik, de a távolban szélesebb és jóval magasabb nála.
        val halfWidth = view.halfWidth(view.ahead)
        val fullHeight = view.ahead + view.behind
        val anchorFraction = view.ahead / fullHeight
        val tileFilter = remember(night) { ColorFilter.colorMatrix(mapColors(night).tiles) }

        Box(
            modifier = Modifier
                .requiredSize((halfWidth * 2 / density).dp, (fullHeight / density).dp)
                .graphicsLayer {
                    // A vászon közepe a képernyő közepén van; onnan kerül a kamion pontja a helyére.
                    translationY = view.truckY - view.height / 2 - (anchorFraction - 0.5f) * size.height
                    transformOrigin = TransformOrigin(0.5f, anchorFraction)
                    rotationX = Perspective.TILT_DEGREES.toFloat()
                    cameraDistance = view.camera / 72f
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                tiles.version // olvasás: új csempénél újrarajzol
                val truck = camera.pose
                val unitsPerDp = camera.unitsPerDp
                val info = tiles.info ?: return@Canvas
                val anchor = Offset(size.width / 2f, size.height * anchorFraction)
                val unitsPerPx = unitsPerDp / density
                val radius = hypot(halfWidth, view.ahead) * unitsPerPx
                // Éles csempék csak a kamion környékén kellenek, a távolban elég a durva előkép.
                val sharp = view.height * 1.2f
                val sharpRadius = sqrt(view.width * view.height * 2.0) / 2 * unitsPerPx
                val zoom = info.zoomForView(unitsPerPx, sharpRadius, MAX_TILES)
                val spanX = info.tileSpanX(zoom)
                val spanY = info.tileSpanY(zoom)
                val centerX = freeView?.x ?: truck.x
                val centerZ = freeView?.z ?: truck.z
                val bearing = freeView?.bearing ?: truck.heading
                val last = (1 shl zoom) - 1
                val fromX = floor((centerX - radius - info.x1) / spanX).toInt().coerceIn(0, last)
                val toX = floor((centerX + radius - info.x1) / spanX).toInt().coerceIn(0, last)
                val fromY = floor((centerZ - radius - info.y1) / spanY).toInt().coerceIn(0, last)
                val toY = floor((centerZ + radius - info.y1) / spanY).toInt().coerceIn(0, last)
                val filter = tileFilter
                val width = ceil(spanX / unitsPerPx).toInt() + 1
                val height = ceil(spanY / unitsPerPx).toInt() + 1

                // A kamionhoz legközelebbi csempék jönnek először.
                val midX = (centerX - info.x1) / spanX - 0.5
                val midY = (centerZ - info.y1) / spanY - 0.5
                fun inView(x: Double, z: Double, margin: Double, limit: Float): Boolean {
                    val dx = (x - centerX) / unitsPerPx
                    val dz = (z - centerZ) / unitsPerPx
                    return view.isVisible(
                        right = (dx * cos(bearing) + dz * sin(bearing)).toFloat(),
                        forward = (dx * sin(bearing) - dz * cos(bearing)).toFloat(),
                        margin = (margin / unitsPerPx).toFloat(),
                        limit = limit,
                    )
                }

                val visible = (fromX..toX)
                    .flatMap { tx -> (fromY..toY).map { ty -> tx to ty } }
                    .filter { (tx, ty) ->
                        inView(info.x1 + (tx + 0.5) * spanX, info.y1 + (ty + 0.5) * spanY, spanX * 0.71, sharp)
                    }
                    .sortedBy { (tx, ty) -> (tx - midX) * (tx - midX) + (ty - midY) * (ty - midY) }

                // Durva előkép: kevés, nagy csempe, amely azonnal kitölti a teljes területet a horizontig.
                val coarse = (zoom - 3).coerceAtLeast(info.minZoom)
                val step = zoom - coarse
                val coarseSpanX = info.tileSpanX(coarse)
                val coarseSpanY = info.tileSpanY(coarse)
                val coarseVisible = ((fromX shr step)..(toX shr step))
                    .flatMap { px -> ((fromY shr step)..(toY shr step)).map { py -> px to py } }
                    .filter { (px, py) ->
                        inView(info.x1 + (px + 0.5) * coarseSpanX, info.y1 + (py + 0.5) * coarseSpanY, coarseSpanX * 0.71, view.ahead)
                    }
                val coarseSize = IntSize(ceil(coarseSpanX / unitsPerPx).toInt() + 1, ceil(coarseSpanY / unitsPerPx).toInt() + 1)

                withTransform({
                    rotate(-Math.toDegrees(bearing).toFloat(), anchor)
                }) {
                    for ((px, py) in coarseVisible) {
                        val image = tiles.get(coarse, px, py) ?: continue
                        val left = anchor.x + (info.x1 + px * coarseSpanX - centerX) / unitsPerPx
                        val top = anchor.y + (info.y1 + py * coarseSpanY - centerZ) / unitsPerPx
                        translate(left.toFloat(), top.toFloat()) { drawImage(image, dstSize = coarseSize, colorFilter = filter) }
                    }
                    if (step > 0 && !details.coversTiles(unitsPerDp)) for ((tx, ty) in visible) {
                        val left = anchor.x + (info.x1 + tx * spanX - centerX) / unitsPerPx
                        val top = anchor.y + (info.y1 + ty * spanY - centerZ) / unitsPerPx
                        val image = tiles.get(zoom, tx, ty) ?: continue
                        translate(left.toFloat(), top.toFloat()) { drawImage(image, dstSize = IntSize(width, height), colorFilter = filter) }
                    }
                }

                rotate(-Math.toDegrees(bearing).toFloat(), anchor) {
                    drawIntoCanvas {
                        details.draw(
                            it.nativeCanvas, night, anchor.x, anchor.y, centerX, centerZ, bearing, unitsPerDp, density, view,
                        )
                    }
                }
            }
        }

        // Az ikonok nem fekszenek a térképre, hanem a helyük fölött állnak, és a távolban kisebbek.
        Canvas(Modifier.fillMaxSize()) {
            val truck = camera.pose
            val unitsPerDp = camera.unitsPerDp
            val unitsPerPx = unitsPerDp / density
            val centerX = freeView?.x ?: truck.x
            val centerZ = freeView?.z ?: truck.z
            val bearing = freeView?.bearing ?: truck.heading
            val reach = hypot(halfWidth, view.ahead) * unitsPerPx
            details.buildings?.takeIf { unitsPerDp <= BUILDINGS_UNTIL && details.coversTiles(unitsPerDp) }?.let {
                drawHouses(houseBlocks(it, centerX, centerZ, bearing, unitsPerPx, view), view, mapColors(night), density)
            }
            if (route != null) {
                val tail = routeTail(route, routeSegment, truck, centerX, centerZ, bearing, unitsPerPx, 130.0 * unitsPerDp)
                if (tail != null) drawTail(tail, view, density)
                drawRoute(visibleRoute(route, routeSegment, truck, centerX, centerZ, bearing, unitsPerPx, view, 2f * density), view, density)
                drawMarks(routeMarks(route, routeSegment, truck, centerX, centerZ, bearing, unitsPerPx, view, 42.0 * unitsPerDp), view, density)
            }
            val friend = camera.friend
            if (friend != null) {
                truckArrow(
                    friend, centerX, centerZ, bearing, unitsPerPx, view, 20f * density,
                    Color(0xFF3CCB7F), Color(0xFF14824A), Color(0xFF0C5A32),
                )
            }
            truckArrow(truck, centerX, centerZ, bearing, unitsPerPx, view, 25f * density)

            signs?.near(centerX, centerZ, reach.toDouble()).orEmpty()
                .filter { unitsPerDp <= visibleUntil(it.kind) }
                .map { sign ->
                    val dx = (sign.x - centerX) / unitsPerPx
                    val dz = (sign.z - centerZ) / unitsPerPx
                    Triple(
                        sign,
                        (dx * cos(bearing) + dz * sin(bearing)).toFloat(),
                        (dx * sin(bearing) - dz * cos(bearing)).toFloat(),
                    )
                }
                .filter { (_, right, forward) -> view.isVisible(right, forward, 20f * density) }
                .sortedByDescending { it.third } // a közelebbi takarja a távolabbit
                .forEach { (sign, right, forward) ->
                    val size = density * (view.scale(forward) * 1.15f).coerceIn(0.5f, 1.15f)
                    val at = Offset(view.screenX(right, forward), view.screenY(forward) - 13f * size)
                    when (sign.kind) {
                        SignKind.TRAFFIC_LIGHT -> trafficLight(at, size)
                        SignKind.LEVEL_CROSSING -> levelCrossing(at, 13f * size)
                        SignKind.PARKING -> parking(at, size, fuel = false)
                        SignKind.REST_AREA -> parking(at, size, fuel = true)
                        SignKind.SPEED_CAMERA -> speedCamera(at, 13f * size, if (sign.facesAway(truck.heading)) 0.4f else 1f)
                    }
                }

            fun onScreen(x: Double, z: Double): Pair<Float, Float>? {
                val dx = (x - centerX) / unitsPerPx
                val dz = (z - centerZ) / unitsPerPx
                val right = (dx * cos(bearing) + dz * sin(bearing)).toFloat()
                val forward = (dx * sin(bearing) - dz * cos(bearing)).toFloat()
                return if (view.isVisible(right, forward, 20f * density)) right to forward else null
            }
            if (details.coversTiles(unitsPerDp)) {
                // A képekre rajzolt táblák (útszámok, határok) helyett állva, olvashatóan.
                for (icon in details.icons) {
                    if (abs(icon.x - centerX) > reach || abs(icon.z - centerZ) > reach) continue
                    val image = details.images.getOrNull(icon.image) ?: continue
                    val (right, forward) = onScreen(icon.x, icon.z) ?: continue
                    val height = ICON_HEIGHT * density * (view.scale(forward) * 1.15f).coerceIn(0.5f, 1.15f)
                    val width = height * image.width / image.height
                    drawImage(
                        image,
                        dstOffset = IntOffset((view.screenX(right, forward) - width / 2).toInt(), (view.screenY(forward) - height).toInt()),
                        dstSize = IntSize(width.toInt(), height.toInt()),
                        filterQuality = FilterQuality.Medium,
                    )
                }
            }
            if (unitsPerDp <= PLACES_UNTIL && logos.isNotEmpty()) {
                // Csak azok a cégek, amelyekhez el is lehet jutni; a közelebbi takarja a távolabbit.
                graph?.companies.orEmpty()
                    .filter { it.gates.isNotEmpty() && abs(it.x - centerX) < reach && abs(it.z - centerZ) < reach }
                    .mapNotNull { company ->
                        val logo = logos[company.id] ?: return@mapNotNull null
                        onScreen(company.x, company.z)?.let { logo to it }
                    }
                    .sortedByDescending { it.second.second }
                    .forEach { (logo, at) ->
                        val size = density * (view.scale(at.second) * 1.15f).coerceIn(0.5f, 1.15f)
                        val height = LOGO_HEIGHT * size
                        val width = height * logo.width / logo.height
                        drawImage(
                            logo,
                            dstOffset = IntOffset(
                                (view.screenX(at.first, at.second) - width / 2).toInt(),
                                (view.screenY(at.second) - height).toInt(),
                            ),
                            dstSize = IntSize(width.toInt(), height.toInt()),
                            filterQuality = FilterQuality.Medium,
                        )
                    }
            }
            if (unitsPerDp <= PLACES_UNTIL) {
                places.filter { abs(it.x - centerX) < reach && abs(it.z - centerZ) < reach }
                    .filter { it.kind != PlaceKind.FUEL || unitsPerDp <= 2.0 }
                    .mapNotNull { place -> onScreen(place.x, place.z)?.let { place.kind to it } }
                    .sortedByDescending { it.second.second }
                    .forEach { (kind, at) ->
                        val size = density * (view.scale(at.second) * 1.15f).coerceIn(0.5f, 1.15f)
                        placeBadge(Offset(view.screenX(at.first, at.second), view.screenY(at.second) - 13f * size), 13f * size, kind.symbol)
                    }
            }
            destination?.let { onScreen(it.x, it.z) }?.let { (right, forward) ->
                destinationPin(Offset(view.screenX(right, forward), view.screenY(forward)), density)
            }

            if (friend != null) onScreen(friend.x, friend.z)?.let { (right, forward) ->
                val text = textMeasurer.measure(
                    friendName,
                    TextStyle(Color.White, 14.sp, FontWeight.Bold),
                    overflow = TextOverflow.Ellipsis,
                    maxLines = 1,
                    constraints = Constraints(maxWidth = (140 * density).toInt()),
                )
                val pad = 7f * density
                val corner = Offset(
                    view.screenX(right, forward) - text.size.width / 2f,
                    view.screenY(forward) - 34f * density * view.scale(forward).coerceAtLeast(0.5f) - text.size.height,
                )
                drawRoundRect(
                    FriendGreen,
                    Offset(corner.x - pad, corner.y - pad / 3),
                    Size(text.size.width + 2 * pad, text.size.height + pad * 2 / 3),
                    CornerRadius(9f * density),
                )
                drawText(text, topLeft = corner)
            }

            // Ég a horizont felé: elfedi a térkép szélét, és mélységet ad.
            val sky = mapColors(night).sky
            drawRect(
                Brush.verticalGradient(
                    Perspective.HAZE_FULL to sky,
                    (Perspective.HAZE_FULL + Perspective.HAZE_END) / 2 to sky.copy(alpha = 0.45f),
                    Perspective.HAZE_END to sky.copy(alpha = 0f),
                ),
                size = Size(this.size.width, this.size.height * Perspective.HAZE_END),
            )
        }
    }
}

private val symbolPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
    textAlign = android.graphics.Paint.Align.CENTER
}

/** Szerviz, garázs, kút és társaik: fehér korongon a jelük. */
private fun DrawScope.placeBadge(center: Offset, radius: Float, symbol: String) {
    drawCircle(Color(0xFF1558C0), radius, center)
    drawCircle(Color.White, radius * 0.86f, center)
    drawIntoCanvas {
        val paint = symbolPaint
        paint.textSize = radius * 1.05f
        it.nativeCanvas.drawText(symbol, center.x, center.y - (paint.ascent() + paint.descent()) / 2, paint)
    }
}

/** Piros gombostű, a hegye a célon. */
private fun DrawScope.destinationPin(tip: Offset, density: Float) {
    val radius = 13f * density
    val head = Offset(tip.x, tip.y - 32f * density)
    val needle = Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(head.x - radius * 0.9f, head.y + radius * 0.45f)
        lineTo(head.x + radius * 0.9f, head.y + radius * 0.45f)
        close()
    }
    drawPath(needle, Color(0xFFD92D27))
    drawCircle(Color(0xFFD92D27), radius, head)
    drawCircle(Color.White, radius * 0.42f, head)
}

private fun polygon(corners: FloatArray) = Path().apply {
    moveTo(corners[0], corners[1])
    for (i in 2 until corners.size step 2) lineTo(corners[i], corners[i + 1])
    close()
}

/** Térhatású nyíl a talajra fektetve: árnyék, világosabb bal és sötétebb jobb oldal. */
private fun DrawScope.truckArrow(
    truck: Pose,
    centerX: Double,
    centerZ: Double,
    bearing: Double,
    unitsPerPx: Double,
    view: Perspective,
    s: Float,
    left: Color = Color(0xFFFFA63D),
    rightSide: Color = Color(0xFFF07F14),
    base: Color = Color(0xFFC4600A),
) {
    val dx = (truck.x - centerX) / unitsPerPx
    val dz = (truck.z - centerZ) / unitsPerPx
    val right = (dx * cos(bearing) + dz * sin(bearing)).toFloat()
    val forward = (dx * sin(bearing) - dz * cos(bearing)).toFloat()
    if (!view.isVisible(right, forward, s * 3)) return
    val turn = truck.heading - bearing
    val c = cos(turn).toFloat()
    val n = sin(turn).toFloat()

    /** A nyíl saját rendszerében (jobbra, előre) megadott pontok a képernyőn. */
    fun shape(vararg points: Float, shiftRight: Float = 0f, shiftBack: Float = 0f) = polygon(
        FloatArray(points.size).also { out ->
            for (i in points.indices step 2) {
                val r = right + points[i] * s * c + points[i + 1] * s * n + shiftRight * s
                val f = forward - points[i] * s * n + points[i + 1] * s * c - shiftBack * s
                out[i] = view.screenX(r, f)
                out[i + 1] = view.screenY(f)
            }
        },
    )
    // Kicsit a nézet fölé emelt lap: alatta fénykör és a lap vastagsága.
    val middle = Offset(view.screenX(right, forward), view.screenY(forward))
    val glow = s * 2.1f * view.scale(forward)
    drawCircle(Brush.radialGradient(listOf(left.copy(alpha = 0.42f), left.copy(alpha = 0.16f), left.copy(alpha = 0f)), middle, glow), glow, middle)
    val outline = floatArrayOf(0f, 2.3f, 1.12f, -1.15f, 0f, -0.62f, -1.12f, -1.15f)
    val body = shape(*outline)
    val edge = Stroke(s * 0.2f, join = StrokeJoin.Round)
    val depth = s * 0.3f * view.scale(forward)
    for (i in 4 downTo 1) {
        translate(0f, depth * i / 4) {
            drawPath(body, base, style = edge)
            drawPath(body, base)
        }
    }
    drawPath(body, Color.White, style = edge)
    drawPath(shape(0f, 2.3f, -1.12f, -1.15f, 0f, -0.62f), left)
    drawPath(shape(0f, 2.3f, 1.12f, -1.15f, 0f, -0.62f), rightSide)
}

/** Alacsony, térhatású házak. */
private fun DrawScope.drawHouses(houses: List<HouseBlock>, view: Perspective, colors: MapColors, density: Float) {
    val roof = Color(colors.roof)
    val wall = Color(colors.wall)
    val line = Color(colors.houseLine)
    val edge = Stroke(0.8f * density, join = StrokeJoin.Round)
    for (house in houses) {
        // A távoli, apró házaknál a vonal csak maszatolna.
        val lined = house.forward < view.height * 0.8f
        for (side in house.walls(view)) {
            val path = polygon(side)
            drawPath(path, wall)
            if (lined) drawPath(path, line, style = edge)
        }
        val top = polygon(house.roof(view))
        drawPath(top, roof)
        if (lined) drawPath(top, line, style = edge)
    }
}

private val RouteBlue = Color(0xFF1784FF)
private val RouteEdge = Color(0xFF0A5BD6)
private val RouteLight = Color(0xFF4FB6FF)

/** A megtett út elhalványuló vége a kamion mögött. */
private fun DrawScope.drawTail(tail: RoutePiece, view: Perspective, density: Float) {
    val last = tail.size - 1
    val from = Offset(view.screenX(tail.points[0], tail.points[1]), view.screenY(tail.points[1]))
    val to = Offset(view.screenX(tail.points[2 * last], tail.points[2 * last + 1]), view.screenY(tail.points[2 * last + 1]))
    drawPath(
        polygon(tail.ribbon(6f * density, view)),
        Brush.linearGradient(listOf(RouteBlue.copy(alpha = 0.9f), RouteBlue.copy(alpha = 0f)), from, to),
    )
}

/** Világos szárnyak az útvonalon a haladás irányába. */
private fun DrawScope.drawMarks(marks: List<RouteMark>, view: Perspective, density: Float) {
    for (m in marks) {
        val out = FloatArray(12)
        val shape = floatArrayOf(0f, 4f, 4.4f, -0.4f, 4.4f, -4.6f, 0f, -0.2f, -4.4f, -4.6f, -4.4f, -0.4f)
        for (i in 0 until 12 step 2) {
            val side = shape[i] * density
            val ahead = shape[i + 1] * 1.25f * density
            val r = m.right + side * m.dirForward + ahead * m.dirRight
            val f = m.forward - side * m.dirRight + ahead * m.dirForward
            out[i] = view.screenX(r, f)
            out[i + 1] = view.screenY(f)
        }
        drawPath(polygon(out), Color(0xD9CFEAFF))
    }
}

/** A hátralévő útvonal kék szalagja; a kompszakasz szaggatott. */
private fun DrawScope.drawRoute(pieces: List<RoutePiece>, view: Perspective, density: Float) {
    val solid = pieces.filter { !it.ferry }
    // Fénylő körvonal, szegély, majd világos szélű kék szalag.
    for ((width, color) in listOf(
        13f to RouteBlue.copy(alpha = 0.12f),
        9.5f to RouteBlue.copy(alpha = 0.2f),
        7f to RouteEdge,
        6f to RouteLight,
        4.4f to RouteBlue,
    )) {
        for (piece in solid) drawPath(polygon(piece.ribbon(width * density, view)), color)
    }
    for (piece in pieces) {
        if (!piece.ferry) {
            continue
        }
        val line = Path()
        for (i in 0 until piece.size) {
            val forward = piece.points[2 * i + 1]
            val x = view.screenX(piece.points[2 * i], forward)
            val y = view.screenY(forward)
            if (i == 0) line.moveTo(x, y) else line.lineTo(x, y)
        }
        drawPath(
            line,
            RouteBlue,
            style = Stroke(
                width = 4f * density,
                cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f * density, 10f * density)),
            ),
        )
    }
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

/** Fehér korongon fényképezőgép, piros szegéllyel; a másik irányt mérő halványabb. */
fun DrawScope.speedCamera(center: Offset, radius: Float, alpha: Float = 1f) {
    val ink = Color(0xFF14181F).copy(alpha = alpha)
    val white = Color.White.copy(alpha = alpha)
    drawCircle(white, radius, center)
    drawCircle(Color(0xFFD92D27).copy(alpha = alpha), radius * 0.9f, center, style = Stroke(radius * 0.2f))
    val body = Size(radius * 1.1f, radius * 0.7f)
    val corner = Offset(center.x - body.width / 2, center.y - body.height * 0.4f)
    drawRoundRect(ink, Offset(center.x - radius * 0.22f, corner.y - radius * 0.17f), Size(radius * 0.44f, radius * 0.3f))
    drawRoundRect(ink, corner, body, CornerRadius(radius * 0.12f))
    val lens = Offset(center.x, corner.y + body.height * 0.52f)
    drawCircle(white, radius * 0.24f, lens)
    drawCircle(ink, radius * 0.13f, lens)
}

/** Kék P tábla; pihenőhelynél mellette benzinkút. */
fun DrawScope.parking(center: Offset, density: Float, fuel: Boolean) {
    val height = 22f * density
    val width = (if (fuel) 40f else 22f) * density
    val corner = Offset(center.x - width / 2, center.y - height / 2)
    val rounding = CornerRadius(5f * density)
    drawRoundRect(Color(0xFF1558C0), corner, Size(width, height), rounding)
    drawRoundRect(Color.White, corner, Size(width, height), rounding, Stroke(1.5f * density))
    val line = Stroke(2.8f * density, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val left = corner.x + 8f * density
    val top = corner.y + 5.5f * density
    val letter = Path().apply {
        moveTo(left, corner.y + height - 5f * density)
        lineTo(left, top)
        lineTo(left + 3f * density, top)
        cubicTo(left + 8.5f * density, top, left + 8.5f * density, top + 6.5f * density, left + 3f * density, top + 6.5f * density)
        lineTo(left, top + 6.5f * density)
    }
    drawPath(letter, Color.White, style = line)
    if (!fuel) return
    val pump = Offset(corner.x + 21f * density, corner.y + 5f * density)
    drawRoundRect(Color.White, pump, Size(8f * density, 12f * density), CornerRadius(1.5f * density))
    drawRect(Color(0xFF1558C0), Offset(pump.x + 1.8f * density, pump.y + 2f * density), Size(4.4f * density, 3.2f * density))
    val hose = Path().apply {
        moveTo(pump.x + 8f * density, pump.y + 7f * density)
        lineTo(pump.x + 10f * density, pump.y + 7f * density)
        lineTo(pump.x + 10f * density, pump.y + 11f * density)
        lineTo(pump.x + 13f * density, pump.y + 11f * density)
        lineTo(pump.x + 13f * density, pump.y + 3f * density)
        lineTo(pump.x + 10.5f * density, pump.y + 1f * density)
    }
    drawPath(hose, Color.White, style = Stroke(1.5f * density, cap = StrokeCap.Round, join = StrokeJoin.Round))
}
