package vasyl.titles.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.widget.FrameLayout
import vasyl.titles.R
import vasyl.titles.color.TextContrast
import vasyl.titles.helpers.MarqueeDrawView

/**
 * The canvas of the placement editor: the whole screen with the caption on it, to be dragged to
 * its place. It looks and works like the FYT Launcher Mod's layout creator (DrawViewAppStats): a
 * grey canvas with a hint, a blue rectangle with its coordinates, the grabbed edge highlighted.
 *
 * Rules:
 * - All positions are those of the screen; the canvas may lie elsewhere (a cutout, a split screen).
 * - Every change is stored when the finger is lifted or an arrow was pressed. Nothing is stored
 *   while nothing was changed, so a look at the editor keeps the caption on the status bar.
 * - Only the finger that started a drag moves the caption.
 */
class OverlayPlacementView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    /** A double tap beside the caption: the buttons are shown or hidden. */
    var onDoubleTapBeside: (() -> Unit)? = null

    private val prefs = context.getSharedPreferences(OverlayStyle.PREFS, Context.MODE_PRIVATE)
    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity
    private val caption = MarqueeDrawView(context)

    private var box = CaptionBox(0, 0, 1, 1)
    private var drag = CaptionDrag(1, 1, density, 1)
    private var pointerId = NO_POINTER
    private val origin = IntArray(2)

    private val fill = Paint().apply { color = 0x800CA7F5.toInt() }
    private val border = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.BLACK
    }
    private val highlightOutline = Paint().apply { strokeWidth = 6 * density; color = Color.BLACK }
    private val highlightLine = Paint().apply { strokeWidth = 3 * density; color = 0xFFFFEB3B.toInt() }
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFCCCCCC.toInt()
        textAlign = Paint.Align.CENTER
        textSize = 18 * scaledDensity
        setShadowLayer(2f, 1f, 1f, Color.WHITE)
    }
    private val numbers = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        textAlign = Paint.Align.CENTER
        textSize = 13 * scaledDensity
        setShadowLayer(2f, 1f, 1f, Color.WHITE)
    }
    private val hintLines = context.getString(R.string.placement_hint).split('\n')

    private val taps = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (drag.grab == null) onDoubleTapBeside?.invoke()
            return true
        }
    })

    init {
        setBackgroundColor(CANVAS)
        caption.setText(context.getString(R.string.overlay_preview_text))
        caption.enableScroll(false)
        caption.setLayerType(LAYER_TYPE_HARDWARE, null) // it clears its own background, not the canvas
        addView(caption, LayoutParams(1, 1))
        reload()
    }

    /** Reads the stored place again (another orientation, the default place). */
    fun reload() {
        val style = OverlayStyle.read(context, prefs)
        val screen = OverlayStyle.screenSize(context)
        style.applyTo(caption)
        if (style.matchBackground) {
            val under = if (Color.alpha(style.bgColor) == 0) CANVAS_UNDER_CAPTION else style.bgColor
            caption.setSliceColors(TextContrast.choose(intArrayOf(under), null, style.textColor))
        }
        drag = CaptionDrag(screen.x, screen.y, density, (MIN_WIDTH_DP * density).toInt())
        pointerId = NO_POINTER
        place(style.box.within(screen.x, screen.y))
    }

    /** One press of an arrow. */
    fun step(dx: Int, dy: Int) {
        val next = drag.step(box, dx, dy) ?: return
        place(next)
        store()
    }

    private fun place(next: CaptionBox) {
        box = next
        val params = caption.layoutParams
        if (params.width != next.width || params.height != next.height) {
            params.width = next.width
            params.height = next.height
            caption.layoutParams = params
        }
        placeCaption()
        invalidate()
    }

    private fun placeCaption() {
        // Not translationY: that is the font's own offset (OverlayStyle.applyTo).
        caption.offsetLeftAndRight(box.left - origin[0] - caption.left)
        caption.offsetTopAndBottom(box.top - origin[1] - caption.top)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        getLocationOnScreen(origin)
        placeCaption()
    }

    private fun store() {
        OverlayStyle.savePosition(context, prefs, OverlayStyle.readPosition(context, prefs).placedAt(box))
    }

    @SuppressLint("ClickableViewAccessibility") // the arrow buttons do the same without a drag
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                getLocationOnScreen(origin)
                if (drag.begin(box, event.x + origin[0], event.y + origin[1])) {
                    pointerId = event.getPointerId(0)
                    boxBefore = box
                    invalidate()
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val index = if (pointerId == NO_POINTER) -1 else event.findPointerIndex(pointerId)
                if (index >= 0) {
                    val next = drag.moveTo(box, event.getX(index) + origin[0], event.getY(index) + origin[1])
                    if (next != box) place(next)
                }
            }
            MotionEvent.ACTION_POINTER_UP ->
                if (event.getPointerId(event.actionIndex) == pointerId) finishDrag()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> finishDrag()
        }
        taps.onTouchEvent(event)
        return true
    }

    private var boxBefore: CaptionBox? = null

    private fun finishDrag() {
        if (pointerId == NO_POINTER) return
        pointerId = NO_POINTER
        drag.end()
        if (box != boxBefore) store()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val lineHeight = hint.fontSpacing
        var y = height / 2f - lineHeight * (hintLines.size - 1) / 2f
        for (line in hintLines) {
            canvas.drawText(line, width / 2f, y, hint)
            y += lineHeight
        }
        canvas.save()
        canvas.translate(-origin[0].toFloat(), -origin[1].toFloat())
        canvas.drawRect(
            box.left.toFloat(), box.top.toFloat(), box.right.toFloat(), box.bottom.toFloat(), fill
        )
        canvas.restore()
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        canvas.save()
        canvas.translate(-origin[0].toFloat(), -origin[1].toFloat())
        val left = box.left.toFloat()
        val top = box.top.toFloat()
        val right = box.right.toFloat()
        val bottom = box.bottom.toFloat()
        canvas.drawRect(left, top, right, bottom, border)

        // Below the caption, above it where the screen ends.
        val text = "x ${box.left}   y ${box.top}   ${box.width} \u00D7 ${box.height}"
        val below = bottom + numbers.textSize * 1.4f
        val textY = if (below < origin[1] + height) below else top - numbers.textSize * 0.6f
        val half = numbers.measureText(text) / 2
        val middle = (left + right) / 2
        canvas.drawText(text, middle.coerceIn(origin[0] + half, maxOf(origin[0] + half, origin[0] + width - half)), textY, numbers)

        val edge = when (drag.grab) {
            CaptionDrag.Grab.LEFT_EDGE -> left
            CaptionDrag.Grab.RIGHT_EDGE -> right
            else -> null
        }
        if (edge != null) {
            canvas.drawLine(edge, top, edge, bottom, highlightOutline)
            canvas.drawLine(edge, top, edge, bottom, highlightLine)
        }
        canvas.restore()
    }

    private companion object {
        const val NO_POINTER = -1
        const val MIN_WIDTH_DP = 48
        const val CANVAS = 0xFF8C8B8B.toInt()

        /** The canvas seen through the blue rectangle. */
        const val CANVAS_UNDER_CAPTION = 0xFF4C99C0.toInt()
    }
}
