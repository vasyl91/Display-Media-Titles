package vasyl.titles.color

import kotlin.math.cbrt
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * The colour of the title for what lies under it ("Match the background"). Free of android.* and
 * unit tested.
 *
 * The title is one line that may lie on several backgrounds at once, so its area is cut into
 * slices about as wide as a letter or two, each with the background under it.
 *
 * Rules:
 * - What can be read is a matter of lightness (CIE L*), and light letters on a medium background
 *   are read better than dark ones; the WCAG contrast ratio does not know that and puts black on
 *   dark pink. See [readability].
 * - It takes [GOOD] to choose a colour and [KEEP] to keep the one shown. The gap between them
 *   keeps the title from flickering on a video.
 * - The user's own colour is used wherever it can be read, else white or black, whichever stands
 *   out more.
 * - One colour for the whole line whenever one can be read on all of it; only where the
 *   background changes too much under the line do the slices get colours of their own.
 */
object TextContrast {

    const val WHITE = 0xFFFFFFFF.toInt()
    const val BLACK = 0xFF000000.toInt()

    /** The readability to choose a colour. White or black reach it on every background. */
    const val GOOD = 60.0

    /** The readability below which the colour shown is replaced. */
    const val KEEP = 50.0

    /** Light letters on a darker background count this much more: white is as good as black at L* 60. */
    private const val LIGHT_TEXT = 1.5

    /** How many slices a line of [width] x [height] pixels is cut into. */
    fun sliceCount(width: Int, height: Int): Int {
        if (width <= 0 || height <= 0) return 1
        return (width / (height * SLICE_HEIGHTS)).roundToInt().coerceIn(1, MAX_SLICES)
    }

    /**
     * The colours of the slices for their [backgrounds]; [shown] are the ones on screen (another
     * number of them, or null, counts as none), [own] is the user's colour.
     */
    fun choose(backgrounds: IntArray, shown: IntArray?, own: Int): IntArray {
        if (backgrounds.isEmpty()) return IntArray(0)
        val ownColor = own or BLACK
        val current = shown?.takeIf { it.size == backgrounds.size }

        // The user's colour comes back only when it reads well again, on all of the line.
        if (worst(ownColor, backgrounds) >= GOOD) return IntArray(backgrounds.size) { ownColor }
        val uniform = current?.first()?.takeIf { first -> current.all { it == first } }
        if (uniform != null && worst(uniform, backgrounds) >= KEEP) return current

        val candidates = intArrayOf(ownColor, WHITE, BLACK)
        candidates.firstOrNull { worst(it, backgrounds) >= GOOD }?.let { c -> return IntArray(backgrounds.size) { c } }
        val best = candidates.maxBy { worst(it, backgrounds) }
        if (worst(best, backgrounds) >= KEEP) return IntArray(backgrounds.size) { best }

        return IntArray(backgrounds.size) { i ->
            val background = backgrounds[i]
            val now = current?.get(i)
            when {
                now != null && readability(now, background) >= KEEP -> now
                readability(ownColor, background) >= GOOD -> ownColor
                else -> blackOrWhite(background)
            }
        }
    }

    /** Black or white, whichever stands out more against [background]. */
    fun blackOrWhite(background: Int): Int =
        if (readability(WHITE, background) >= readability(BLACK, background)) WHITE else BLACK

    /** The outline for a letter of [color]: a black one around a dark letter would hide it. */
    fun outlineFor(color: Int): Int = blackOrWhite(color)

    /** How well [text] reads on [background]: 0 (not at all) to 150 (white on black). */
    fun readability(text: Int, background: Int): Double {
        val difference = lightness(text) - lightness(background)
        return if (difference > 0) difference * LIGHT_TEXT else -difference
    }

    private fun worst(color: Int, backgrounds: IntArray): Double = backgrounds.minOf { readability(color, it) }

    /** CIE L*: 0 (black) to 100 (white), even steps for the eye. */
    private fun lightness(color: Int): Double {
        val y = luminance(color)
        return if (y <= 216.0 / 24389) y * 24389 / 27 else 116 * cbrt(y) - 16
    }

    private fun luminance(color: Int): Double =
        0.2126 * linear(color shr 16 and 0xFF) + 0.7152 * linear(color shr 8 and 0xFF) + 0.0722 * linear(color and 0xFF)

    private fun linear(channel: Int): Double {
        val c = channel / 255.0
        return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    private const val SLICE_HEIGHTS = 0.75
    private const val MAX_SLICES = 48
}

/**
 * Finds the background under each slice of the title in a screenshot that has the title on it.
 * Free of android.* and unit tested.
 *
 * Rules:
 * - The pixels where the title's own letters are ([ink], drawn by the view for the moment of the
 *   screenshot) are left out, whatever their colour: so the answer does not depend on the colour
 *   shown, and the title cannot chase itself from white to black and back.
 * - The background of a slice is the middle one, by brightness, of its other pixels: a small
 *   bright icon does not count.
 * - A slice that is all letters gives the middle one of all its pixels.
 */
object BackgroundSlices {

    /** @param ink for every pixel of [pixels] whether a letter covers it */
    fun find(pixels: ScreenPixels, ink: BooleanArray, slices: Int): IntArray {
        require(ink.size == pixels.argb.size) { "${ink.size} for ${pixels.argb.size} pixels" }
        val count = slices.coerceIn(1, pixels.width)
        return IntArray(slices) { i ->
            val slice = min(i, count - 1)
            val from = pixels.width * slice / count
            val to = pixels.width * (slice + 1) / count
            middle(pixels, from, to, ink) ?: middle(pixels, from, to, null) ?: TextContrast.BLACK
        }
    }

    private fun middle(pixels: ScreenPixels, from: Int, to: Int, ink: BooleanArray?): Int? {
        val histogram = IntArray(256)
        val sample = IntArray(256)
        var count = 0
        for (y in 0 until pixels.height) for (x in from until to) {
            val at = y * pixels.width + x
            if (ink != null && ink[at]) continue
            val pixel = pixels.argb[at]
            val luma = luma(pixel)
            histogram[luma]++
            sample[luma] = pixel
            count++
        }
        if (count < (to - from) * pixels.height * MIN_FREE || count == 0) return null
        var left = (count + 1) / 2
        for (luma in 0..255) {
            left -= histogram[luma]
            if (left <= 0) return sample[luma] or TextContrast.BLACK
        }
        return null
    }

    private fun luma(color: Int): Int =
        ((color shr 16 and 0xFF) * 299 + (color shr 8 and 0xFF) * 587 + (color and 0xFF) * 114) / 1000

    /** The share of a slice that has to be free of letters. */
    private const val MIN_FREE = 0.05
}
