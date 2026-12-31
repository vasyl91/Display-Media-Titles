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
 * slices narrower than a letter, each with the background under it: at the edge of an icon the
 * colour changes with the background and not half a letter later.
 *
 * Rules:
 * - What can be read is a matter of lightness (CIE L*), and light letters on a medium background
 *   are read better than dark ones; the WCAG contrast ratio does not know that and puts black on
 *   dark pink. See [readability].
 * - A slice may have several backgrounds one above the other (the edge of an icon). A colour counts
 *   by how much of the slice it can be read on, up to [GOOD]: standing out even more on one part
 *   does not make up for vanishing on another. It is measured against the better one of white and
 *   black there, so one of these always reaches [GOOD].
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

    /** The readability to choose a colour. On a plain background white or black always reach it. */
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
     * The colours of the slices for their [backgrounds], [samples] of them for each slice in turn;
     * [shown] are the ones on screen (another number of them, or null, counts as none), [own] is
     * the user's colour.
     */
    fun choose(backgrounds: IntArray, shown: IntArray?, own: Int, samples: Int = 1): IntArray {
        val slices = Slices(backgrounds, samples)
        if (slices.count == 0) return IntArray(0)
        val ownColor = own or BLACK
        val current = shown?.takeIf { it.size == slices.count }

        // The user's colour comes back only when it reads well again, on all of the line.
        if (slices.worst(ownColor) >= GOOD) return IntArray(slices.count) { ownColor }
        val uniform = current?.first()?.takeIf { first -> current.all { it == first } }
        if (uniform != null && slices.worst(uniform) >= KEEP) return current

        val candidates = intArrayOf(ownColor, WHITE, BLACK)
        candidates.firstOrNull { slices.worst(it) >= GOOD }?.let { c -> return IntArray(slices.count) { c } }
        val best = candidates.maxBy { slices.worst(it) }
        if (slices.worst(best) >= KEEP) return IntArray(slices.count) { best }

        return IntArray(slices.count) { i ->
            val now = current?.get(i)
            when {
                now != null && slices.readability(now, i) >= KEEP -> now
                slices.readability(ownColor, i) >= GOOD -> ownColor
                slices.readability(WHITE, i) >= GOOD -> WHITE
                else -> BLACK
            }
        }
    }

    /** The backgrounds of the slices as lightness, worked out once for all the comparisons. */
    private class Slices(backgrounds: IntArray, private val samples: Int) {

        val count = backgrounds.size / samples
        private val lightness = DoubleArray(count * samples) { lightness(backgrounds[it]) }
        private val best = lightness(WHITE).let { white ->
            val black = lightness(BLACK)
            DoubleArray(count) { maxOf(score(white, it), score(black, it)) }
        }

        /** The readability of [color] on slice [i] next to the better one of white and black, up to [GOOD]. */
        fun readability(color: Int, i: Int): Double = readable(lightness(color), i)

        /** The readability of [color] where it is worst. */
        fun worst(color: Int): Double {
            val text = lightness(color)
            return (0 until count).minOf { readable(text, it) }
        }

        private fun readable(text: Double, i: Int) = GOOD * minOf(1.0, score(text, i) / best[i])

        private fun score(text: Double, i: Int): Double {
            var sum = 0.0
            for (at in i * samples until (i + 1) * samples) sum += minOf(GOOD, difference(text, lightness[at]))
            return sum
        }
    }

    /** Black or white, whichever stands out more against [background]. */
    fun blackOrWhite(background: Int): Int =
        if (readability(WHITE, background) >= readability(BLACK, background)) WHITE else BLACK

    /** The outline for a letter of [color]: a black one around a dark letter would hide it. */
    fun outlineFor(color: Int): Int = blackOrWhite(color)

    /** How well [text] reads on [background]: 0 (not at all) to 150 (white on black). */
    fun readability(text: Int, background: Int): Double = difference(lightness(text), lightness(background))

    private fun difference(text: Double, background: Double): Double {
        val difference = text - background
        return if (difference > 0) difference * LIGHT_TEXT else -difference
    }

    /** CIE L*: 0 (black) to 100 (white), even steps for the eye. */
    private fun lightness(color: Int): Double {
        val y = luminance(color)
        return if (y <= 216.0 / 24389) y * 24389 / 27 else 116 * cbrt(y) - 16
    }

    private fun luminance(color: Int): Double =
        0.2126 * LINEAR[color shr 16 and 0xFF] + 0.7152 * LINEAR[color shr 8 and 0xFF] + 0.0722 * LINEAR[color and 0xFF]

    /** The light of an sRGB channel, 0 to 1. */
    private val LINEAR = DoubleArray(256) {
        val c = it / 255.0
        if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    private const val SLICE_HEIGHTS = 0.35
    private const val MAX_SLICES = 128
}

/**
 * Finds the background under each slice of the title in a screenshot that has the title on it.
 * Free of android.* and unit tested.
 *
 * Rules:
 * - The pixels where the title's own letters are ([ink], drawn by the view for the moment of the
 *   screenshot) are left out, whatever their colour: so the answer does not depend on the colour
 *   shown, and the title cannot chase itself from white to black and back.
 * - The backgrounds of a slice are taken from its other pixels in the order of their brightness,
 *   at even distances: each stands for as much of the slice as the others, and a single one is the
 *   middle one.
 * - A slice that is all letters gives those of all its pixels.
 */
object BackgroundSlices {

    /**
     * [samples] backgrounds for each of the [slices] in turn.
     *
     * @param ink for every pixel of [pixels] whether a letter covers it
     */
    fun find(pixels: ScreenPixels, ink: BooleanArray, slices: Int, samples: Int = 1): IntArray {
        require(ink.size == pixels.argb.size) { "${ink.size} for ${pixels.argb.size} pixels" }
        val count = slices.coerceIn(1, pixels.width)
        val found = IntArray(slices * samples) { TextContrast.BLACK }
        val histogram = IntArray(256)
        val sample = IntArray(256)
        for (i in 0 until slices) {
            val slice = min(i, count - 1)
            val from = pixels.width * slice / count
            val to = pixels.width * (slice + 1) / count
            val free = count(pixels, from, to, ink, histogram, sample)
            val total = if (free > 0) free else count(pixels, from, to, null, histogram, sample)
            if (total > 0) pick(histogram, sample, total, found, i * samples, samples)
        }
        return found
    }

    /** Sorts the pixels of a slice by brightness; the number of them, 0 when too few are free. */
    private fun count(
        pixels: ScreenPixels, from: Int, to: Int, ink: BooleanArray?, histogram: IntArray, sample: IntArray,
    ): Int {
        histogram.fill(0)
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
        return if (count < (to - from) * pixels.height * MIN_FREE) 0 else count
    }

    private fun pick(histogram: IntArray, sample: IntArray, total: Int, found: IntArray, at: Int, samples: Int) {
        var passed = 0
        var next = 0
        for (luma in 0..255) {
            passed += histogram[luma]
            while (next < samples && passed * 2L * samples >= total * (2L * next + 1)) {
                found[at + next++] = sample[luma] or TextContrast.BLACK
            }
        }
    }

    private fun luma(color: Int): Int =
        ((color shr 16 and 0xFF) * 299 + (color shr 8 and 0xFF) * 587 + (color and 0xFF) * 114) / 1000

    /** The share of a slice that has to be free of letters. */
    private const val MIN_FREE = 0.05
}
