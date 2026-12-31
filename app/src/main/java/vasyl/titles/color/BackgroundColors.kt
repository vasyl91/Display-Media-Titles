package vasyl.titles.color

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Display
import vasyl.titles.helpers.MarqueeDrawView
import java.nio.ByteBuffer

/**
 * "Match the background": keeps the colour of the title readable on whatever lies under it, for as
 * long as the title is on screen. It looks at the screen under the title ([ScreenReader]) again
 * and again, finds the background between the letters ([BackgroundSlices]) and picks the colours
 * ([TextContrast]).
 *
 * Rules:
 * - It looks twice a second ([INTERVAL_MS]), less often where a look takes long, so that it never
 *   uses more than a tenth of the time. Nothing is read while the screen is off or no title is
 *   shown.
 * - Nothing is kept or stored but the colours: a new title starts with the last ones, so a track
 *   that starts does not flash in the wrong colour first.
 * - A reader that stopped working is opened again after [RETRY_MS]; the title goes back to the
 *   user's colour meanwhile.
 * - The reader stays open for [IDLE_CLOSE_MS] after the title went: a pause does not start a new
 *   root process (and root's own notice about it).
 * - The screen is read on a thread of its own; everything else runs on the main thread.
 */
class BackgroundColors(private val context: Context) {

    private val main = Handler(Looper.getMainLooper())
    private val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
    private val power = context.getSystemService(PowerManager::class.java)

    // main thread only
    private var watch: Watch? = null
    private var lastColors: IntArray? = null
    private var lastOwnColor = 0
    private var ink: Bitmap? = null
    private var thread: HandlerThread? = null

    @Volatile private var reader: ScreenReader? = null // opened on the thread, closed on either

    private val closeIdle = Runnable {
        reader?.close()
        reader = null
        thread?.quitSafely()
        thread = null
    }

    /** Starts to follow the background of [view]; [ownColor] is the user's text colour. Main thread. */
    fun start(view: MarqueeDrawView, ownColor: Int) {
        watch?.stop()
        main.removeCallbacks(closeIdle)
        val running = thread ?: HandlerThread("DmtBackground").apply { start() }.also { thread = it }
        if (ownColor != lastOwnColor) lastColors = null // chosen for another colour of the user's
        lastOwnColor = ownColor
        view.setSliceColors(lastColors)
        watch = Watch(view, ownColor, Handler(running.looper)).also { it.start() }
    }

    /** Main thread. */
    fun stop() {
        watch?.stop() ?: return
        watch = null
        main.postDelayed(closeIdle, IDLE_CLOSE_MS)
    }

    private inner class Watch(
        private val view: MarqueeDrawView,
        private val ownColor: Int,
        private val worker: Handler,
    ) {

        @Volatile private var stopped = false

        // The title was just added: it is on screen (and under the capture) a frame or two later.
        fun start() = lookAfter(FIRST_LOOK_MS)

        fun stop() {
            stopped = true
            main.removeCallbacksAndMessages(this)
        }

        private fun lookAfter(delayMs: Long) {
            if (stopped) return
            main.postAtTime({ look() }, this, SystemClock.uptimeMillis() + delayMs)
        }

        private fun look() {
            if (stopped) return
            val look = if (power?.isInteractive == false) null else lookOf(view)
            if (look == null) {
                lookAfter(INTERVAL_MS)
                return
            }
            worker.post { read(look) }
        }

        /** Worker thread. */
        private fun read(look: Look) {
            if (stopped) return
            val from = SystemClock.uptimeMillis()
            val current = reader ?: ScreenReader.open(context)?.also { reader = it }
            val result = if (ScreenReader.isAllowed(context)) current?.read(look.screen) else null
            val to = SystemClock.uptimeMillis()
            if (result == null) {
                current?.close()
                if (reader === current) reader = null
            }
            main.post {
                if (stopped) return@post
                if (result == null) {
                    Log.d(TAG, "the screen cannot be read, the title has its own colour")
                    lastColors = null
                    view.setSliceColors(null)
                    lookAfter(RETRY_MS)
                    return@post
                }
                result.pixels?.let { colour(look, it, from, to) }
                val pause = if (result.slow) SLOW_INTERVAL_MS else INTERVAL_MS
                lookAfter(maxOf(pause, (to - from) * REST_FACTOR))
            }
        }

        private fun colour(look: Look, pixels: ScreenPixels, fromMs: Long, toMs: Long) {
            if (look != lookOf(view)) return // moved or turned meanwhile
            val slices = TextContrast.sliceCount(look.screen.width, view.lineHeight)
            // What is on screen was drawn a frame before the screenshot.
            val letters = inkOf(look, pixels, fromMs - FRAME_MS, toMs)
            val backgrounds = BackgroundSlices.find(pixels, letters, slices, SAMPLES)
            val colors = TextContrast.choose(backgrounds, lastColors, ownColor, SAMPLES)
            if (!colors.contentEquals(lastColors)) {
                Log.d(TAG, "on ${hex(backgrounds)} the title is ${hex(colors)}")
            }
            lastColors = colors
            view.setSliceColors(colors)
        }

        /** Where the letters are, for each of [pixels]. */
        private fun inkOf(look: Look, pixels: ScreenPixels, fromMs: Long, toMs: Long): BooleanArray {
            val width = look.screen.width
            val height = look.screen.height
            val bitmap = ink?.takeIf { it.width == width && it.height == height }
                ?: Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8).also { ink = it }
            bitmap.eraseColor(0)
            val canvas = Canvas(bitmap)
            canvas.translate(look.viewLeft.toFloat() - look.screen.left, look.viewTop.toFloat() - look.screen.top)
            view.drawInk(canvas, fromMs, toMs)
            val alpha = ByteArray(bitmap.rowBytes * height)
            bitmap.copyPixelsToBuffer(ByteBuffer.wrap(alpha))
            val step = ScreenPixels.step(width, height)
            return BooleanArray(pixels.argb.size) { at ->
                val x = (at % pixels.width) * step
                val y = (at / pixels.width) * step
                alpha[y * bitmap.rowBytes + x].toInt() != 0
            }
        }
    }

    /** What is looked at: a part of the screen, and where the view lies. */
    private data class Look(val screen: ScreenRegion, val viewLeft: Int, val viewTop: Int)

    /** The line of text of [view] and a little above and below it, as far as it is on the screen. */
    private fun lookOf(view: MarqueeDrawView): Look? {
        val display = display ?: return null
        if (!view.isAttachedToWindow || !view.isShown || view.width <= 0) return null
        val size = Point()
        @Suppress("DEPRECATION") // WindowMetrics needs a visual context and API 30
        display.getRealSize(size)
        val at = IntArray(2)
        view.getLocationOnScreen(at)
        val left = at[0].coerceAtLeast(0)
        val top = (at[1] - EDGE_PX).coerceAtLeast(0)
        val right = (at[0] + view.width).coerceAtMost(size.x)
        val bottom = (at[1] + view.lineHeight + EDGE_PX).coerceAtMost(size.y)
        val screen = ScreenRegion(left, top, right - left, bottom - top, size.x, size.y, display.rotation)
        return if (screen.isValid) Look(screen, at[0], at[1]) else null
    }

    /** Neighbours of one colour are written once. */
    private fun hex(colors: IntArray): String =
        colors.filterIndexed { i, color -> i == 0 || color != colors[i - 1] }.joinToString(" ") { hex(it) }

    private fun hex(color: Int): String = "#%06X".format(color and 0xFFFFFF)

    private companion object {
        const val TAG = "DmtBackground"
        /** Backgrounds taken from each slice of the line. */
        const val SAMPLES = 5
        const val FIRST_LOOK_MS = 60L
        const val INTERVAL_MS = 500L
        const val SLOW_INTERVAL_MS = 1_500L
        const val RETRY_MS = 15_000L
        const val IDLE_CLOSE_MS = 60_000L
        const val REST_FACTOR = 9L
        const val FRAME_MS = 34L
        const val EDGE_PX = 3
    }
}
