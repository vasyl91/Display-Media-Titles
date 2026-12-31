package vasyl.titles.helpers

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import vasyl.titles.color.TextContrast
import java.io.File
import kotlin.math.ceil

/**
 * Single line text with a continuous marquee, used as the titles overlay.
 *
 * Scrolling is driven by display frames (postOnAnimation) instead of a ValueAnimator:
 *  - it only runs while the text is wider than the view and the window is visible; the animator was
 *    started before the first layout (width 0) and then redrew the overlay every frame forever, even
 *    when the text fitted,
 *  - it keeps working when "Animator duration scale" is off (animators end immediately then).
 */
class MarqueeDrawView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        color = Color.BLACK
    }
    private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL_AND_STROKE
        color = Color.BLACK
    }
    private var isOutlined = false
    private var textColor = Color.WHITE

    /** The colours of the text along the view, from [setSliceColors]; null: [textColor]. */
    private var sliceColors: IntArray? = null
    private var tf: Typeface? = null
    private var text: String = ""
    private var offsetX = 0f

    // scrolling control
    private var scrollEnabled = true
    private var scrollDurationMs: Long = 6000L     // fallback fixed duration if speed not set
    private var scrollSpeedPxPerSec: Float? = 40f  // default speed in px/sec (overrides duration if not null)
    private var spacing = 150f                      // px between repeated texts

    private var bgColor: Int = Color.TRANSPARENT
    private var bgCornerRadius: Float = 0f

    private var scrolling = false
    private var scrollStartTime = 0L
    private var scrollCycleMs = 1L
    private var scrollDistance = 0f

    // Cached metrics: onDraw runs every frame while scrolling (fontMetricsInt allocates).
    private var cachedTextWidth = -1f
    private var cachedFontHeight = -1

    private val scrollFrame = object : Runnable {
        override fun run() {
            if (!scrolling) return
            offsetX = scrolledBy(SystemClock.uptimeMillis())
            invalidate()
            postOnAnimation(this)
        }
    }

    init {
        paint.color = Color.WHITE
        paint.textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            16f,
            resources.displayMetrics
        )
        strokePaint.textSize = paint.textSize
        // ensure view itself has no background drawable that interferes
        background = null
    }

    fun setText(value: String?) {
        text = value ?: ""
        onTextMetricsChanged()
    }

    fun setTextColor(color: Int) {
        textColor = color
        applyColors()
    }

    /**
     * Colours the text by where it is on the view instead of [setTextColor]: the width is cut into
     * equal slices, each with one of [colors] (the colour changes over a short stretch between
     * two), and the outline gets the opposite one. Null goes back to the one colour.
     */
    fun setSliceColors(colors: IntArray?) {
        val new = colors?.takeIf { it.isNotEmpty() }
        if (new.contentEquals(sliceColors)) return
        sliceColors = new?.copyOf()
        applyColors()
    }

    private fun applyColors() {
        val slices = sliceColors
        if (slices == null) {
            paint.shader = null
            strokePaint.shader = null
            paint.color = textColor
            strokePaint.color = Color.BLACK
        } else {
            applySlices(paint, slices)
            applySlices(strokePaint, IntArray(slices.size) { TextContrast.outlineFor(slices[it]) })
        }
        invalidate()
    }

    private fun applySlices(target: Paint, colors: IntArray) {
        target.color = colors[0] // with a shader only its alpha counts
        target.shader = if (width <= 0 || colors.all { it == colors[0] }) null else sliceShader(colors)
    }

    private fun sliceShader(colors: IntArray): LinearGradient {
        val stops = IntArray(colors.size * 2) { colors[it / 2] }
        val positions = FloatArray(colors.size * 2) { i ->
            val slice = i / 2
            val inset = if (i % 2 == 0) SLICE_BLEND else 1f - SLICE_BLEND
            (slice + inset) / colors.size
        }
        return LinearGradient(0f, 0f, width.toFloat(), 0f, stops, positions, Shader.TileMode.CLAMP)
    }

    fun setTextSizeSp(sizeSp: Float) {
        paint.textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            sizeSp,
            resources.displayMetrics
        )
        strokePaint.textSize = paint.textSize
        onTextMetricsChanged()
    }

    /**
     * Sets the "modeled" typeface:
     * 0 => normal, 1 => bold, 2 => italic
     * This will be ignored if a custom TTF is loaded via setTypefaceFile(...)
     */
    fun setTypefaceMode(mode: Int) {
        // only apply built-in styles if no custom TTF is loaded
        if (tf != null) return
        applyTypeface(Typeface.create(Typeface.DEFAULT, styleOf(mode)))
        onTextMetricsChanged()
    }

    /**
     * Load a custom TTF file. Pass null to clear the custom TTF and revert to style-based typeface.
     * The last font is cached: the overlay view is re-created on every track change, which used to
     * reload the font file from disk on the main thread each time.
     */
    fun setTypefaceFile(file: File?) {
        tf = file?.takeIf { it.isFile }?.let { loadTypeface(it) }
        applyTypeface(tf ?: Typeface.create(Typeface.DEFAULT, Typeface.NORMAL))
        onTextMetricsChanged()
    }

    /** Adds a black outline to the text; works with every typeface, including a custom TTF. */
    fun setOutlined(outlined: Boolean) {
        if (isOutlined == outlined) return
        isOutlined = outlined
        invalidate()
    }

    private fun applyTypeface(type: Typeface) {
        paint.typeface = type
        strokePaint.typeface = type
    }

    /**
     * Set background color. If `color` equals Color.TRANSPARENT we leave it transparent,
     * otherwise a color without alpha is made fully opaque.
     *
     * cornerRadiusPx is optional and defaults to 0f.
     */
    fun setBgColorInt(color: Int, cornerRadiusPx: Float = 0f) {
        bgColor = if (color == Color.TRANSPARENT) {
            Color.TRANSPARENT
        } else {
            val alpha = (color ushr 24) and 0xFF
            if (alpha == 0) (0xFF000000.toInt() or (color and 0x00FFFFFF)) else color
        }
        bgCornerRadius = cornerRadiusPx

        // make sure view alpha is 1
        this.alpha = 1f
        invalidate()
    }

    fun enableScroll(enable: Boolean) {
        scrollEnabled = enable
        if (enable) restartMarqueeIfNeeded() else stopMarquee()
    }

    fun stopMarquee() {
        scrolling = false
        removeCallbacks(scrollFrame)
        offsetX = 0f
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val measuredWidth = MeasureSpec.getSize(widthMeasureSpec)
        // An exact height (the overlay window) is filled completely, so the background covers the
        // whole window; before, only the text line was drawn and the rest of an opaque window was
        // undefined (usually black). The text itself stays in the top box, exactly where it was.
        val measuredHeight = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            MeasureSpec.getSize(heightMeasureSpec)
        } else {
            textBoxHeight()
        }
        setMeasuredDimension(measuredWidth, measuredHeight)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw) {
            restartMarqueeIfNeeded()
            if (sliceColors != null) applyColors()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        if (bgColor != Color.TRANSPARENT) {
            canvas.drawColor(bgColor)
        } else {
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        }

        drawText(canvas, offsetX, if (isOutlined) strokePaint else null, paint)
    }

    /** Draws the text as it is when it has scrolled by [offset], [stroke] below [fill]. */
    private fun drawText(canvas: Canvas, offset: Float, stroke: Paint?, fill: Paint) {
        if (text.isEmpty()) return

        val textWidth = textWidth()
        // Vertically centered in the text box at the top of the view (same position as before).
        val centerY = (textBoxHeight() / 2f) - ((paint.descent() + paint.ascent()) / 2f)

        if (!scrolling || textWidth <= (width - paddingLeft - paddingRight)) {
            // not scrolling, draw at start
            if (stroke != null) canvas.drawText(text, paddingLeft.toFloat(), centerY, stroke)
            canvas.drawText(text, paddingLeft.toFloat(), centerY, fill)
        } else {
            // scrolling - draw text repeatedly for continuous marquee
            var x = paddingLeft.toFloat() - offset
            while (x < width.toFloat()) {
                if (stroke != null) canvas.drawText(text, x, centerY, stroke)
                canvas.drawText(text, x, centerY, fill)
                x += textWidth + spacing
            }
        }
    }

    /** The height of the line of text, at the top of the view. */
    val lineHeight: Int
        get() = textBoxHeight()

    /**
     * Draws where the letters (and their outline) were on screen between [fromMs] and [toMs]
     * (uptime), a little larger than they are. For telling the text from what lies under it.
     */
    fun drawInk(canvas: Canvas, fromMs: Long, toMs: Long) {
        inkPaint.typeface = paint.typeface
        inkPaint.textSize = paint.textSize
        inkPaint.strokeWidth = INK_MARGIN_PX * 2 + if (isOutlined) strokePaint.strokeWidth else 0f
        if (!scrolling) {
            drawText(canvas, 0f, null, inkPaint)
            return
        }
        // The text moved meanwhile: drawn at every place it had, INK_MARGIN_PX apart.
        val from = scrolledBy(fromMs)
        val moved = scrollDistance * (toMs - fromMs).coerceAtLeast(0L) / scrollCycleMs
        val steps = ceil(moved / INK_MARGIN_PX).toInt().coerceIn(0, MAX_INK_STEPS)
        for (i in 0..steps) {
            val offset = from + if (steps == 0) 0f else moved * i / steps
            drawText(canvas, offset % scrollDistance, null, inkPaint)
        }
    }

    private fun scrolledBy(uptimeMs: Long): Float =
        ((uptimeMs - scrollStartTime).coerceAtLeast(0L) % scrollCycleMs).toFloat() / scrollCycleMs * scrollDistance

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        restartMarqueeIfNeeded()
    }

    override fun onDetachedFromWindow() {
        stopMarquee()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) restartMarqueeIfNeeded() else stopMarquee()
    }

    private fun onTextMetricsChanged() {
        cachedTextWidth = -1f
        cachedFontHeight = -1
        requestLayout()
        invalidate()
        restartMarqueeIfNeeded()
    }

    private fun textWidth(): Float {
        if (cachedTextWidth < 0f) cachedTextWidth = if (text.isEmpty()) 0f else paint.measureText(text)
        return cachedTextWidth
    }

    private fun textBoxHeight(): Int {
        if (cachedFontHeight < 0) {
            val fm = paint.fontMetricsInt
            cachedFontHeight = fm.bottom - fm.top
        }
        return cachedFontHeight + paddingTop + paddingBottom
    }

    private fun restartMarqueeIfNeeded() {
        stopMarquee()

        if (!scrollEnabled || text.isEmpty()) return
        if (!isAttachedToWindow || windowVisibility != VISIBLE) return
        val availableSpace = width - paddingLeft - paddingRight
        if (availableSpace <= 0) return // not laid out yet: onSizeChanged() calls this again

        val textWidth = textWidth()
        if (textWidth <= availableSpace) return

        // total distance of one cycle (one full text width + spacing)
        scrollDistance = textWidth + spacing
        scrollCycleMs = scrollSpeedPxPerSec?.let { speedPxPerSec ->
            // speed = pixels/sec, clamped to sensible durations
            ((scrollDistance / speedPxPerSec) * 1000f).toLong().coerceIn(2000L, 120_000L)
        } ?: scrollDurationMs.coerceAtLeast(2000L)

        scrollStartTime = SystemClock.uptimeMillis()
        scrolling = true
        postOnAnimation(scrollFrame)
    }

    companion object {
        /** The part of a slice at each end over which its colour changes to the next one's. */
        private const val SLICE_BLEND = 0.15f
        private const val INK_MARGIN_PX = 1.5f
        private const val MAX_INK_STEPS = 24

        // Last loaded custom font (main thread only).
        private var cachedFontKey: String? = null
        private var cachedFont: Typeface? = null

        /**
         * Width in px of [text] drawn with the given style, using the same rules as the view
         * (typefaceMode 0 = normal, 1 = bold, 2 = italic; a font file takes precedence).
         */
        fun measureText(context: Context, text: String, sizeSp: Float, typefaceMode: Int, ttfFile: File?): Float {
            return paintOf(context, sizeSp, typefaceMode, ttfFile).measureText(text)
        }

        /** Height in px of a line drawn with the given style. */
        fun lineHeight(context: Context, sizeSp: Float, typefaceMode: Int, ttfFile: File?): Int {
            val metrics = paintOf(context, sizeSp, typefaceMode, ttfFile).fontMetricsInt
            return metrics.bottom - metrics.top
        }

        private fun paintOf(context: Context, sizeSp: Float, typefaceMode: Int, ttfFile: File?): Paint {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sizeSp, context.resources.displayMetrics)
            paint.typeface = ttfFile?.takeIf { it.isFile }?.let { loadTypeface(it) }
                ?: Typeface.create(Typeface.DEFAULT, styleOf(typefaceMode))
            return paint
        }

        private fun styleOf(mode: Int): Int = when (mode) {
            1 -> Typeface.BOLD
            2 -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }

        private fun loadTypeface(file: File): Typeface? {
            val key = "${file.absolutePath}|${file.lastModified()}|${file.length()}"
            if (key == cachedFontKey) return cachedFont
            val typeface = try {
                Typeface.createFromFile(file)
            } catch (e: RuntimeException) {
                null
            }
            cachedFontKey = key
            cachedFont = typeface
            return typeface
        }
    }
}
