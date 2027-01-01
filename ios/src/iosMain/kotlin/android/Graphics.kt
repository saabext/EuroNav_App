/** Az android.graphics használt része Skián: ugyanaz a rajzoló dolgozik az Androidban és itt is. */
package android.graphics

import org.jetbrains.skia.ColorFilter as SkColorFilter
import org.jetbrains.skia.ColorMatrix as SkColorMatrix
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Image
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeCap
import org.jetbrains.skia.PaintStrokeJoin

typealias Canvas = org.jetbrains.skia.Canvas

fun Canvas(bitmap: Bitmap): Canvas = org.jetbrains.skia.Canvas(bitmap.raster ?: throw IllegalStateException("Nem rajzolható kép"))

class Bitmap internal constructor(internal val raster: org.jetbrains.skia.Bitmap?, private var picture: Image?) {
    enum class Config { ARGB_8888, HARDWARE }

    internal val image: Image
        get() = picture ?: Image.makeFromBitmap(raster!!.also { it.setImmutable() }).also { picture = it }

    val width: Int get() = raster?.width ?: image.width
    val height: Int get() = raster?.height ?: image.height

    @Suppress("UNUSED_PARAMETER")
    fun copy(config: Config, mutable: Boolean): Bitmap? = Bitmap(null, image)

    /** A kép képpontjait a másolat is használja, a memóriát az utolsó hivatkozás engedi el. */
    fun recycle() = Unit

    companion object {
        @Suppress("UNUSED_PARAMETER")
        fun createBitmap(width: Int, height: Int, config: Config): Bitmap =
            Bitmap(org.jetbrains.skia.Bitmap().apply { allocN32Pixels(width, height, false) }, null)
    }
}

object BitmapFactory {
    /** null, ha a kép nem olvasható. */
    @Suppress("UNUSED_PARAMETER")
    fun decodeByteArray(data: ByteArray, offset: Int, length: Int): Bitmap? = try {
        Bitmap(null, Image.makeFromEncoded(data))
    } catch (e: Exception) {
        null
    }
}

class RectF(var left: Float = 0f, var top: Float = 0f, var right: Float = 0f, var bottom: Float = 0f) {
    fun set(left: Float, top: Float, right: Float, bottom: Float) {
        this.left = left
        this.top = top
        this.right = right
        this.bottom = bottom
    }
}

class Path {
    internal val skia = org.jetbrains.skia.Path()

    fun moveTo(x: Float, y: Float) {
        skia.moveTo(x, y)
    }

    fun lineTo(x: Float, y: Float) {
        skia.lineTo(x, y)
    }

    fun close() {
        skia.closePath()
    }

    @Suppress("UNUSED_PARAMETER")
    fun computeBounds(box: RectF, exact: Boolean) {
        val bounds = skia.bounds
        box.set(bounds.left, bounds.top, bounds.right, bounds.bottom)
    }
}

class ColorMatrix {
    internal val values = FloatArray(20).also { for (i in 0 until 4) it[i * 6] = 1f }

    fun setScale(red: Float, green: Float, blue: Float, alpha: Float) {
        values.fill(0f)
        values[0] = red
        values[6] = green
        values[12] = blue
        values[18] = alpha
    }
}

open class ColorFilter internal constructor(internal val skia: SkColorFilter)

class ColorMatrixColorFilter(matrix: ColorMatrix) : ColorFilter(SkColorFilter.makeMatrix(SkColorMatrix(*matrix.values)))

class Paint(flags: Int = 0) {
    enum class Style { FILL, STROKE }
    enum class Cap { BUTT, ROUND, SQUARE }
    enum class Join { MITER, ROUND, BEVEL }
    enum class Align { LEFT, CENTER, RIGHT }

    internal val skia = org.jetbrains.skia.Paint().apply { isAntiAlias = flags and ANTI_ALIAS_FLAG != 0 }

    var color: Int
        get() = skia.color
        set(value) {
            skia.color = value
        }

    var colorFilter: ColorFilter? = null
        set(value) {
            field = value
            skia.colorFilter = value?.skia
        }

    var style: Style = Style.FILL
        set(value) {
            field = value
            skia.mode = if (value == Style.FILL) PaintMode.FILL else PaintMode.STROKE
        }

    var strokeWidth: Float
        get() = skia.strokeWidth
        set(value) {
            skia.strokeWidth = value
        }

    var strokeCap: Cap = Cap.BUTT
        set(value) {
            field = value
            skia.strokeCap = when (value) {
                Cap.BUTT -> PaintStrokeCap.BUTT
                Cap.ROUND -> PaintStrokeCap.ROUND
                Cap.SQUARE -> PaintStrokeCap.SQUARE
            }
        }

    var strokeJoin: Join = Join.MITER
        set(value) {
            field = value
            skia.strokeJoin = when (value) {
                Join.MITER -> PaintStrokeJoin.MITER
                Join.ROUND -> PaintStrokeJoin.ROUND
                Join.BEVEL -> PaintStrokeJoin.BEVEL
            }
        }

    var textAlign: Align = Align.LEFT
    var textSize: Float = 12f

    fun ascent(): Float = font(SYMBOL).metrics.ascent
    fun descent(): Float = font(SYMBOL).metrics.descent

    /** A rendszer betűkészletei közül az, amelyikben megvan a jel (a jelképek nem az alapbetűben vannak). */
    internal fun font(codePoint: Int): Font {
        val face = typefaces.getOrPut(codePoint) { FontMgr.default.matchFamilyStyleCharacter(null, FontStyle.NORMAL, null, codePoint) }
        return Font(face, textSize)
    }

    companion object {
        const val ANTI_ALIAS_FLAG = 1
        const val FILTER_BITMAP_FLAG = 2
        private const val SYMBOL = 0x26FD
        private val typefaces = HashMap<Int, org.jetbrains.skia.Typeface?>()
    }
}
