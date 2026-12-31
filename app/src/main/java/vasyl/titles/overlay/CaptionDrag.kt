package vasyl.titles.overlay

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * What a finger does to the caption in the placement editor. Modelled on RectangleTouchHelper and
 * StatsArrows of the FYT Launcher Mod's layout creator. Free of android.* and unit tested.
 *
 * Rules:
 * - A finger down on the caption, or up to [OUTER_BAND_DP] beside it, grabs it; anywhere else it
 *   grabs nothing.
 * - The left and the right edge change the width: beside the caption, and inside it up to a tenth
 *   of the width at each end. Everywhere else the whole caption is moved. The height follows the
 *   size of the text and cannot be dragged.
 * - What is grabbed keeps the distance it had to the finger, so nothing jumps under it.
 * - The caption never leaves the screen and never gets narrower than the given minimum.
 */
class CaptionDrag(
    private val screenWidth: Int,
    private val screenHeight: Int,
    private val pxPerDp: Float,
    private val minWidth: Int,
) {

    enum class Grab { WHOLE, LEFT_EDGE, RIGHT_EDGE }

    var grab: Grab? = null
        private set
    private var fromFingerX = 0f
    private var fromFingerY = 0f

    /** The finger goes down at [x], [y]. False when it is not on or next to [box]. */
    fun begin(box: CaptionBox, x: Float, y: Float): Boolean {
        end()
        val outer = OUTER_BAND_DP * pxPerDp
        if (distance(box, x, y) > outer) return false
        val inner = min((TOTAL_BAND_DP - OUTER_BAND_DP) * pxPerDp, box.width * INNER_MAX_FRACTION)
        val held = when {
            x < box.left + inner -> Grab.LEFT_EDGE
            x >= box.right - inner -> Grab.RIGHT_EDGE
            else -> Grab.WHOLE
        }
        fromFingerX = (if (held == Grab.RIGHT_EDGE) box.right else box.left) - x
        fromFingerY = box.top - y
        grab = held
        return true
    }

    /** Where [box] is with the finger at [x], [y]; [box] itself while nothing is grabbed. */
    fun moveTo(box: CaptionBox, x: Float, y: Float): CaptionBox {
        val edge = (x + fromFingerX).roundToInt()
        val narrowest = minWidth.coerceIn(1, max(1, screenWidth))
        return when (grab) {
            null -> box
            Grab.WHOLE -> box.copy(left = edge, top = (y + fromFingerY).roundToInt()).within(screenWidth, screenHeight)
            Grab.LEFT_EDGE -> {
                val left = edge.coerceAtMost(box.right - narrowest).coerceAtLeast(0)
                box.copy(left = left, width = box.right - left).within(screenWidth, screenHeight)
            }
            Grab.RIGHT_EDGE -> {
                val right = edge.coerceAtLeast(box.left + narrowest).coerceAtMost(screenWidth)
                box.copy(width = right - box.left).within(screenWidth, screenHeight)
            }
        }
    }

    fun end() {
        grab = null
    }

    /** [box] one arrow press further, null when it cannot go there. */
    fun step(box: CaptionBox, dx: Int, dy: Int): CaptionBox? =
        box.moved(dx, dy).within(screenWidth, screenHeight).takeIf { it != box }

    private fun distance(box: CaptionBox, x: Float, y: Float): Float {
        val dx = max(max(box.left - x, 0f), x - box.right)
        val dy = max(max(box.top - y, 0f), y - box.bottom)
        return hypot(dx, dy)
    }

    private companion object {
        /** How far beside the caption a finger still grabs it. */
        const val OUTER_BAND_DP = 24f

        /** The width of an edge's handle, outside and inside together. */
        const val TOTAL_BAND_DP = 48f
        const val INNER_MAX_FRACTION = 0.10f
    }
}
