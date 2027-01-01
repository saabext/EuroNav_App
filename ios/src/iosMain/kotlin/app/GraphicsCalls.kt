/** Az Android-vászon hívásai; azért ebben a csomagban, hogy a közös forrásokban import nélkül működjenek. */
package com.euronav.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode

internal fun Canvas.drawColor(color: Int) {
    clear(color)
}

internal fun Canvas.drawPath(path: Path, paint: Paint) {
    drawPath(path.skia, paint.skia)
}

@Suppress("UNUSED_PARAMETER")
internal fun Canvas.drawBitmap(bitmap: Bitmap, source: RectF?, target: RectF, paint: Paint?) {
    val image = bitmap.image
    drawImageRect(
        image,
        Rect.makeWH(image.width.toFloat(), image.height.toFloat()),
        Rect.makeLTRB(target.left, target.top, target.right, target.bottom),
        SamplingMode.LINEAR,
        paint?.skia,
        true,
    )
}

internal fun Canvas.drawText(text: String, x: Float, y: Float, paint: Paint) {
    val plain = text.filter { it != '\uFE0F' } // a megjelenítési mód jele önmagában üres négyzet lenne
    if (plain.isEmpty()) return
    val first = plain[0]
    val code = if (first.isHighSurrogate() && plain.length > 1) {
        0x10000 + ((first.code - 0xD800) shl 10) + (plain[1].code - 0xDC00)
    } else {
        first.code
    }
    val font = paint.font(code)
    val width = font.measureTextWidth(plain)
    val left = when (paint.textAlign) {
        Paint.Align.LEFT -> x
        Paint.Align.CENTER -> x - width / 2
        Paint.Align.RIGHT -> x - width
    }
    drawString(plain, left, y, font, paint.skia)
}
