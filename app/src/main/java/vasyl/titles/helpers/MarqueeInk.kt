package vasyl.titles.helpers

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import kotlin.math.ceil

/**
 * How a text of a [MarqueeDrawView] scrolls: where it is depends on nothing but the time, so it
 * can be told for any moment and on any thread. Times are uptime. Free of android.* and unit
 * tested.
 */
data class MarqueePath(val startMs: Long, val cycleMs: Long, val distance: Float) {

    /** How far the text has scrolled at [uptimeMs]: from 0 up to [distance], then from 0 again. */
    fun offsetAt(uptimeMs: Long): Float =
        ((uptimeMs - startMs).coerceAtLeast(0L) % cycleMs).toFloat() / cycleMs * distance

    /**
     * The places the text had between [fromMs] and [toMs], at most [gapPx] apart, unless that
     * takes more than [maxSteps] of them.
     */
    fun offsetsBetween(fromMs: Long, toMs: Long, gapPx: Float, maxSteps: Int): FloatArray {
        val from = offsetAt(fromMs)
        val moved = distance * (toMs - fromMs).coerceAtLeast(0L) / cycleMs
        val steps = ceil(moved / gapPx).toInt().coerceIn(0, maxSteps)
        return FloatArray(steps + 1) { i -> (from + if (steps == 0) 0f else moved * i / steps) % distance }
    }
}

/**
 * What a [MarqueeDrawView] draws, taken on the main thread at one moment ([MarqueeDrawView.ink])
 * and never changed: a worker can draw the letters from it. Two that are equal draw the same, so
 * comparing them also tells whether the text changed or began to scroll anew.
 */
data class MarqueeInk(
    private val text: String,
    private val typeface: Typeface?,
    private val textSize: Float,
    /** The width of the letters' outline, 0 without one. */
    private val outline: Float,
    private val viewWidth: Int,
    private val left: Float,
    private val baseline: Float,
    /** From the start of the text to the start of its repetition. */
    private val period: Float,
    /** Null for a text that does not scroll. */
    private val path: MarqueePath?,
) {

    /**
     * Draws where the letters (and their outline) were on screen between [fromMs] and [toMs]
     * (uptime), a little larger than they are, in the coordinates of the view. For telling the
     * text from what lies under it.
     */
    fun draw(canvas: Canvas, fromMs: Long, toMs: Long) {
        if (text.isEmpty()) return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.style = Paint.Style.FILL_AND_STROKE
        paint.color = Color.BLACK
        paint.typeface = typeface
        paint.textSize = textSize
        paint.strokeWidth = MARGIN_PX * 2 + outline
        if (path == null) {
            canvas.drawText(text, left, baseline, paint)
            return
        }
        // The text moved meanwhile: drawn at every place it had.
        for (offset in path.offsetsBetween(fromMs, toMs, MARGIN_PX, MAX_STEPS)) {
            var x = left - offset
            while (x < viewWidth) {
                canvas.drawText(text, x, baseline, paint)
                x += period
            }
        }
    }

    private companion object {
        const val MARGIN_PX = 1.5f
        const val MAX_STEPS = 24
    }
}
