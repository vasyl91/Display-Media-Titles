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
import vasyl.titles.helpers.MarqueeInk
import java.nio.ByteBuffer

/**
 * "Match the background": keeps the colour of the title readable on whatever lies under it, for as
 * long as the title is on screen. It looks at the screen under the title ([ScreenReader]) again
 * and again, finds the background between the letters ([BackgroundSlices]) and picks the colours
 * ([TextContrast]).
 *
 * Rules:
 * - It looks six times a second ([INTERVAL_MS]), less often where a look takes long: it rests at
 *   least as long as it worked ([pauseAfter]). Nothing is read while the screen is off or no title
 *   is shown.
 * - The colours belong to places on the screen, not to letters: while the text scrolls, a letter
 *   takes the colour of the place it is at (MarqueeDrawView.setSliceColors), so it can be read on
 *   the way too. Where the letters of a scrolling text were in the picture is worked out from the
 *   time it was taken ([MarqueeInk]).
 * - Nothing is kept or stored but the colours: a new title starts with the last ones, so a track
 *   that starts does not flash in the wrong colour first.
 * - A reader that stopped working is opened again after [RETRY_MS]; the title goes back to the
 *   user's colour meanwhile.
 * - The reader stays open for [IDLE_CLOSE_MS] after the title went: a pause does not start a new
 *   root process (and root's own notice about it).
 * - The screen is read and the colours are worked out on a thread of its own, from an unchanging
 *   copy of what the title draws ([Look]). The main thread only takes that copy and sets the
 *   colours.
 */
class BackgroundColors(private val context: Context) {

    private val main = Handler(Looper.getMainLooper())
    private val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
    private val power = context.getSystemService(PowerManager::class.java)

    // main thread only
    private var watch: Watch? = null
    private var lastColors: IntArray? = null
    private var lastOwnColor = 0
    private var thread: HandlerThread? = null

    // the thread's only: kept from one look to the next
    private var letters: Bitmap? = null
    private var lettersAlpha = ByteArray(0)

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
            val look = lookOf(view)
            if (look == null) {
                lookAfter(IDLE_INTERVAL_MS)
                return
            }
            val shown = lastColors
            worker.post { read(look, shown) }
        }

        /** Reads the screen and picks the colours; [shown] are the ones on it. Worker thread. */
        private fun read(look: Look, shown: IntArray?) {
            if (stopped) return
            val from = SystemClock.uptimeMillis()
            if (power?.isInteractive == false) {
                main.post { lookAfter(IDLE_INTERVAL_MS) }
                return
            }
            val current = reader ?: ScreenReader.open(context)?.also { reader = it }
            val result = if (ScreenReader.isAllowed(context)) current?.read(look.screen) else null
            if (result == null) {
                current?.close()
                if (reader === current) reader = null
                main.post { onUnreadable() }
                return
            }
            val colors = result.pixels?.let { pixels ->
                val taken = result.takenBy.takeIf { it > 0 } ?: SystemClock.uptimeMillis()
                colorsOf(look, pixels, from, taken, shown)
            }
            val took = SystemClock.uptimeMillis() - from
            main.post { onRead(look, colors, pauseAfter(took, result.slow)) }
        }

        private fun onUnreadable() {
            if (stopped) return
            Log.d(TAG, "the screen cannot be read, the title has its own colour")
            lastColors = null
            view.setSliceColors(null)
            lookAfter(RETRY_MS)
        }

        private fun onRead(look: Look, colors: IntArray?, pauseMs: Long) {
            if (stopped) return
            // Moved, turned, or another text meanwhile: what was seen is not under this title.
            if (colors != null && look == lookOf(view)) {
                lastColors = colors
                view.setSliceColors(colors)
            }
            lookAfter(pauseMs)
        }

        private fun colorsOf(
            look: Look, pixels: ScreenPixels, fromMs: Long, toMs: Long, shown: IntArray?,
        ): IntArray {
            val slices = TextContrast.sliceCount(look.screen.width, look.lineHeight)
            // What is on screen was drawn a frame or two before the screenshot.
            val letters = lettersOf(look, pixels, fromMs - FRAMES_MS, toMs)
            val backgrounds = BackgroundSlices.find(pixels, letters, slices, SAMPLES)
            val colors = TextContrast.choose(backgrounds, shown, ownColor, SAMPLES)
            if (!colors.contentEquals(shown)) {
                Log.d(TAG, "on ${hex(backgrounds)} the title is ${hex(colors)}")
            }
            return colors
        }

        /** Where the letters are, for each of [pixels]. */
        private fun lettersOf(look: Look, pixels: ScreenPixels, fromMs: Long, toMs: Long): BooleanArray {
            val width = look.screen.width
            val height = look.screen.height
            val bitmap = letters?.takeIf { it.width == width && it.height == height }
                ?: Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8).also { letters = it }
            bitmap.eraseColor(0)
            val canvas = Canvas(bitmap)
            canvas.translate(look.viewLeft.toFloat() - look.screen.left, look.viewTop.toFloat() - look.screen.top)
            look.ink.draw(canvas, fromMs, toMs)
            val size = bitmap.rowBytes * height
            val alpha = lettersAlpha.takeIf { it.size == size } ?: ByteArray(size).also { lettersAlpha = it }
            bitmap.copyPixelsToBuffer(ByteBuffer.wrap(alpha))
            val step = ScreenPixels.step(width, height)
            return BooleanArray(pixels.argb.size) { at ->
                val x = (at % pixels.width) * step
                val y = (at / pixels.width) * step
                alpha[y * bitmap.rowBytes + x].toInt() != 0
            }
        }
    }

    /**
     * What is looked at: a part of the screen, where the view lies and what it draws, all as it is
     * at one moment. Never changed, so the worker needs nothing of the view.
     */
    private data class Look(
        val screen: ScreenRegion, val viewLeft: Int, val viewTop: Int, val lineHeight: Int, val ink: MarqueeInk,
    )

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
        return if (screen.isValid) Look(screen, at[0], at[1], view.lineHeight, view.ink()) else null
    }

    /** Neighbours of one colour are written once. */
    private fun hex(colors: IntArray): String =
        colors.filterIndexed { i, color -> i == 0 || color != colors[i - 1] }.joinToString(" ") { hex(it) }

    private fun hex(color: Int): String = "#%06X".format(color and 0xFFFFFF)

    internal companion object {
        private const val TAG = "DmtBackground"
        /** Backgrounds taken from each slice of the line. */
        private const val SAMPLES = 5
        private const val FIRST_LOOK_MS = 60L
        /** From one look to the next: six a second. */
        const val INTERVAL_MS = 1_000L / 6
        /** Screenshots by "screencap" start a process each. */
        const val SLOW_INTERVAL_MS = 1_500L
        /** The screen is off, or the title is not to be seen. */
        private const val IDLE_INTERVAL_MS = 500L
        private const val RETRY_MS = 15_000L
        private const val IDLE_CLOSE_MS = 60_000L
        private const val FRAMES_MS = 34L
        private const val EDGE_PX = 3

        /** The time from the end of a look that took [tookMs] to the next one. Unit tested. */
        fun pauseAfter(tookMs: Long, slow: Boolean): Long =
            maxOf((if (slow) SLOW_INTERVAL_MS else INTERVAL_MS) - tookMs, tookMs)
    }
}
