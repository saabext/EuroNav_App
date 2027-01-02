package com.euronav.app

import kotlin.math.cos
import kotlin.math.sin

/** Az épületek nézeti képe: a nézet közepétől (jobbra, előre) mért sarkok és a magasság, képpontban. */
class HouseBlock(val corners: FloatArray, val forward: Float, val height: Float)

/** A valódi magasságnak csak egy részét mutatjuk, hogy a házak ne takarják ki a mögöttük lévő utat. */
private const val HEIGHT_SHARE = 0.35f
private const val MAX_HEIGHT = 7f

/** Ennyi házat rajzolunk legfeljebb térben; a távolabbiak laposak maradnak. */
private const val MAX_BLOCKS = 180

/** A házak ettől a távolságtól (képernyőmagasságban) kezdve laposodnak, a végén olvadnak a térképbe. */
private const val FLATTEN_FROM = 0.75f
private const val FLAT_AT = 1.15f

/** A látható házak a legtávolabbitól a legközelebbiig, hogy a közelebbi takarjon. */
fun houseBlocks(
    buildings: Buildings,
    centerX: Double,
    centerZ: Double,
    bearing: Double,
    unitsPerPx: Double,
    view: Perspective,
): List<HouseBlock> {
    val limit = view.height * FLAT_AT
    val c = cos(bearing)
    val s = sin(bearing)
    val reach = (limit + view.halfWidth(limit)) * unitsPerPx
    val result = ArrayList<HouseBlock>()
    for (cx in detailCell(centerX - reach)..detailCell(centerX + reach)) {
        for (cz in detailCell(centerZ - reach)..detailCell(centerZ + reach)) {
            val list = buildings.inCell(cx, cz)
            if (list.isEmpty()) continue
            val heights = buildings.heights(cx, cz)
            for (n in list.indices) {
                val source = list[n]
                val out = FloatArray(8)
                var right = 0f
                var forward = 0f
                var size = 0f
                for (i in 0 until 4) {
                    val dx = (cx * DETAIL_CELL + source[2 * i] - centerX) / unitsPerPx
                    val dz = (cz * DETAIL_CELL + source[2 * i + 1] - centerZ) / unitsPerPx
                    out[2 * i] = (dx * c + dz * s).toFloat()
                    out[2 * i + 1] = (dx * s - dz * c).toFloat()
                    right += out[2 * i] / 4
                    forward += out[2 * i + 1] / 4
                }
                for (i in 0 until 4) {
                    size = maxOf(size, kotlin.math.abs(out[2 * i] - right), kotlin.math.abs(out[2 * i + 1] - forward))
                }
                if (!view.isVisible(right, forward, size, limit) || (0 until 4).any { out[2 * it + 1] < -view.height }) continue
                val fade = ((FLAT_AT - forward / view.height) / (FLAT_AT - FLATTEN_FROM)).coerceIn(0f, 1f)
                val height = minOf(heights[n] * HEIGHT_SHARE, MAX_HEIGHT) * fade / unitsPerPx.toFloat()
                if (height >= 1f) result.add(HouseBlock(out, forward, height))
            }
        }
    }
    result.sortBy { it.forward }
    return (if (result.size > MAX_BLOCKS) result.subList(0, MAX_BLOCKS) else result).asReversed()
}

/** A ház látszó falai: négyszögenként 8 koordináta a képernyőn. */
fun HouseBlock.walls(view: Perspective): List<FloatArray> {
    val result = ArrayList<FloatArray>(2)
    for (i in 0 until 4) {
        val a = 2 * i
        val b = 2 * ((i + 1) % 4)
        val wall = floatArrayOf(
            view.screenX(corners[a], corners[a + 1]), view.screenY(corners[a + 1]),
            view.screenX(corners[b], corners[b + 1]), view.screenY(corners[b + 1]),
            view.screenX(corners[b], corners[b + 1], height), view.screenY(corners[b + 1], height),
            view.screenX(corners[a], corners[a + 1], height), view.screenY(corners[a + 1], height),
        )
        var area = 0f
        for (k in 0 until 8 step 2) area += wall[k] * wall[(k + 3) % 8] - wall[(k + 2) % 8] * wall[k + 1]
        // A hátsó falak fordított körüljárásúak: azokat a ház maga takarja.
        if (area > 0) result.add(wall)
    }
    return result
}

fun HouseBlock.roof(view: Perspective): FloatArray = FloatArray(8) {
    val i = it / 2 * 2
    if (it % 2 == 0) view.screenX(corners[i], corners[i + 1], height) else view.screenY(corners[i + 1], height)
}
