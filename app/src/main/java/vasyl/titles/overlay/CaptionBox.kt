package vasyl.titles.overlay

/**
 * Where the caption lies, in pixels of the whole screen (0,0 is the display's corner, above the
 * status bar). Free of android.* and unit tested.
 */
data class CaptionBox(val left: Int, val top: Int, val width: Int, val height: Int) {

    val right: Int get() = left + width
    val bottom: Int get() = top + height

    fun moved(dx: Int, dy: Int) = copy(left = left + dx, top = top + dy)

    /** Moved to lie on the screen; cut only where it is larger than that. */
    fun within(screenWidth: Int, screenHeight: Int): CaptionBox {
        val w = width.coerceIn(1, screenWidth.coerceAtLeast(1))
        val h = height.coerceIn(1, screenHeight.coerceAtLeast(1))
        return CaptionBox(
            left.coerceIn(0, (screenWidth - w).coerceAtLeast(0)),
            top.coerceIn(0, (screenHeight - h).coerceAtLeast(0)),
            w, h,
        )
    }
}

/**
 * The stored position of the caption for one orientation of the screen.
 *
 * Rules:
 * - Without a [top] the caption lies on the status bar, as it always did: the margin from the left
 *   edge, nothing checked against the screen.
 * - With one (set in the placement editor) it lies anywhere, but always on the screen: a position
 *   stored for another resolution must not lose it.
 * - The "up / down" buttons ([offset], shared by both orientations) come on top of either, so they
 *   stay a fine adjustment. [topFor] takes them off again, so what the editor showed is what is
 *   stored.
 */
data class CaptionPosition(val margin: Int, val width: Int, val top: Int?, val offset: Int) {

    val isFree: Boolean get() = top != null

    fun box(height: Int, screenWidth: Int, screenHeight: Int): CaptionBox {
        val box = CaptionBox(margin, (top ?: 0) + offset, width.coerceAtLeast(1), height.coerceAtLeast(1))
        return if (isFree) box.within(screenWidth, screenHeight) else box
    }

    /** The position that puts the caption at [box]. */
    fun placedAt(box: CaptionBox) = copy(margin = box.left, width = box.width, top = box.top - offset)

    companion object {
        fun defaultMargin(screenWidth: Int): Int = (screenWidth * 0.1275).toInt()
        fun defaultWidth(screenWidth: Int): Int = (screenWidth * 0.45).toInt()
    }
}
