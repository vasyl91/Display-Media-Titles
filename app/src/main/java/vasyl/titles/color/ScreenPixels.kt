package vasyl.titles.color

import kotlin.math.ceil
import kotlin.math.sqrt

/** A rectangle of the default display, in the pixels of its current orientation. */
data class ScreenRegion(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
    val screenWidth: Int,
    val screenHeight: Int,
    /** Surface.ROTATION_*: Android 11 and older want it for a screenshot. */
    val rotation: Int,
) {
    val isValid: Boolean
        get() = screenWidth in 1..MAX_SIDE && screenHeight in 1..MAX_SIDE && rotation in 0..3 &&
            width in 1..screenWidth && height in 1..screenHeight &&
            left in 0..screenWidth - width && top in 0..screenHeight - height

    fun toInts(): IntArray = intArrayOf(left, top, width, height, screenWidth, screenHeight, rotation)

    companion object {
        const val INTS = 7
        private const val MAX_SIDE = 16_384

        /** The region written by [toInts]; null unless it lies on its screen. */
        fun ofInts(values: IntArray?): ScreenRegion? {
            if (values == null || values.size != INTS) return null
            return ScreenRegion(values[0], values[1], values[2], values[3], values[4], values[5], values[6])
                .takeIf { it.isValid }
        }
    }
}

/** Pixels (0xAARRGGBB, row by row) of a [ScreenRegion]; every [thinned]-th one of a large region. */
class ScreenPixels(val width: Int, val height: Int, val argb: IntArray) {

    init {
        require(width > 0 && height > 0 && argb.size == width * height) { "$width x $height, ${argb.size} pixels" }
    }

    companion object {
        /** Enough to tell a background, and small enough for a binder call. */
        const val MAX_PIXELS = 24_000

        /** Every how many pixels one is taken, so that at most [MAX_PIXELS] remain. */
        fun step(width: Int, height: Int): Int =
            ceil(sqrt(width.toDouble() * height / MAX_PIXELS)).toInt().coerceAtLeast(1)

        /** How many times smaller a screenshot of the screen may be and still show its text well. */
        fun divisor(screenWidth: Int, screenHeight: Int): Int =
            if (screenWidth.toLong() * screenHeight > LARGE_SCREEN) 2 else 1

        /** More than 1280x800; the next size of a head unit is 1920x1080. */
        private const val LARGE_SCREEN = 1_200_000L

        /** [pixel] is asked for the pixels kept of a [width] x [height] region. */
        inline fun thinned(width: Int, height: Int, pixel: (x: Int, y: Int) -> Int): ScreenPixels {
            val step = step(width, height)
            val w = (width + step - 1) / step
            val h = (height + step - 1) / step
            val out = IntArray(w * h)
            for (y in 0 until h) for (x in 0 until w) out[y * w + x] = pixel(x * step, y * step)
            return ScreenPixels(w, h, out)
        }
    }
}
