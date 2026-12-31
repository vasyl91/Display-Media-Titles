package vasyl.titles.color

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.lang.reflect.Method
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Reads the pixels of a part of the screen, for a process that may do so: the system UID (system
 * flavors), Shizuku's shell or root (the standard flavor, see [ScreenReader]).
 *
 * Rules:
 * - The framework's own screenshot call comes first. It is hidden and has another shape in almost
 *   every version:
 *   ```
 *   8.0 .. 8.1  SurfaceControl.screenshot(Rect, w, h, minLayer, maxLayer, identity, rotation)
 *   9 .. 11     SurfaceControl.screenshot(Rect, w, h, rotation)
 *   12 .. 13    SurfaceControl.captureDisplay(DisplayCaptureArgs)
 *   14 ..       IWindowManager.captureDisplay(displayId, CaptureArgs, listener)
 *   ```
 * - It is asked for the whole screen, half the size where that is large
 *   ([ScreenPixels.divisor]), and the region is cut out here. Up to Android 13 a crop given to the
 *   call is taken in the panel's orientation and hits another part of a turned screen (seen on
 *   Android 10: right at ROTATION_0, wrong at 90, 180 and 270).
 * - Where that does not work the "screencap" binary does the same for the whole screen; it is
 *   slower, so [slow] asks for a longer pause between two reads.
 * - Nothing is stored: the pixels are returned, never written to a file.
 * - Blocking; one thread only, never the main thread.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi")
class ScreenGrab {

    private var frameworkFailures = 0
    private var frameworkWorked = false
    private var frameworkGivenUp = false

    /** When the last screenshot was there (uptime), 0 where that is not known. */
    var takenBy = 0L
        private set

    /** The screenshots come from the slower "screencap". */
    val slow: Boolean
        get() = frameworkGivenUp

    /** The pixels of [region], null when they cannot be read (now). */
    fun grab(region: ScreenRegion): ScreenPixels? {
        takenBy = 0L
        if (!region.isValid) return null
        if (!frameworkGivenUp) {
            fromFramework(region)?.let {
                frameworkWorked = true
                frameworkFailures = 0
                return it
            }
            // Once it has worked, a failure is a screen that is off or turning.
            if (frameworkWorked || ++frameworkFailures < MAX_FAILURES) return null
        }
        val pixels = fromScreencap(region)
        if (pixels != null && !frameworkGivenUp) {
            Log.i(TAG, "no screenshot call works here, using screencap")
            frameworkGivenUp = true
        }
        return pixels
    }

    private fun fromFramework(region: ScreenRegion): ScreenPixels? {
        return try {
            val divisor = ScreenPixels.divisor(region.screenWidth, region.screenHeight)
            val width = region.screenWidth / divisor
            val height = region.screenHeight / divisor
            val bitmap = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> captureByWindowManager(divisor)
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> captureDisplay(width, height)
                else -> screenshot(width, height, region.rotation)
            } ?: return null
            takenBy = SystemClock.uptimeMillis()
            pixelsOf(bitmap, region, divisor)
        } catch (e: ReflectiveOperationException) {
            failed(e.cause ?: e)
        } catch (e: RuntimeException) {
            failed(e)
        } catch (e: LinkageError) {
            failed(e)
        }
    }

    private fun failed(e: Throwable): ScreenPixels? {
        if (frameworkFailures == 0) Log.w(TAG, "screenshot call failed: $e")
        return null
    }

    private fun screenshot(width: Int, height: Int, rotation: Int): Bitmap? {
        val type = Class.forName("android.view.SurfaceControl")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return type.getMethod("screenshot", Rect::class.java, INT, INT, INT)
                .invoke(null, Rect(), width, height, rotation) as Bitmap?
        }
        // Since Android 9 the call itself turns the rotation around, before it is the caller's part.
        val turnedBack = when (rotation) {
            Surface.ROTATION_90 -> Surface.ROTATION_270
            Surface.ROTATION_270 -> Surface.ROTATION_90
            else -> rotation
        }
        return type.getMethod("screenshot", Rect::class.java, INT, INT, INT, INT, Boolean::class.java, INT)
            .invoke(null, Rect(), width, height, 0, Int.MAX_VALUE, false, turnedBack) as Bitmap?
    }

    private fun captureDisplay(width: Int, height: Int): Bitmap? {
        val control = Class.forName("android.view.SurfaceControl")
        val token = control.getMethod("getInternalDisplayToken").invoke(null) as IBinder? ?: return null
        val builderType = Class.forName("android.view.SurfaceControl\$DisplayCaptureArgs\$Builder")
        val builder = builderType.getConstructor(IBinder::class.java).newInstance(token)
        builderType.method("setSize", INT, INT).invoke(builder, width, height)
        val args = builderType.method("build").invoke(builder)
        val argsType = Class.forName("android.view.SurfaceControl\$DisplayCaptureArgs")
        val buffer = control.getMethod("captureDisplay", argsType).invoke(null, args) ?: return null
        return buffer.javaClass.method("asBitmap").invoke(buffer) as Bitmap?
    }

    private fun captureByWindowManager(divisor: Int): Bitmap? {
        val service = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
            .invoke(null, "window") as IBinder? ?: return null
        val manager = Class.forName("android.view.IWindowManager\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, service)
        val builderType = Class.forName("android.window.ScreenCapture\$CaptureArgs\$Builder")
        val builder = builderType.getConstructor().newInstance()
        builderType.method("setFrameScale", Float::class.java).invoke(builder, 1f / divisor)
        val args = builderType.method("build").invoke(builder)
        val listener = Class.forName("android.window.ScreenCapture").getMethod("createSyncCaptureListener").invoke(null)
        Class.forName("android.view.IWindowManager").getMethod(
            "captureDisplay", INT, Class.forName("android.window.ScreenCapture\$CaptureArgs"),
            Class.forName("android.window.ScreenCapture\$ScreenCaptureListener"),
        ).invoke(manager, 0 /* Display.DEFAULT_DISPLAY */, args, listener)
        val buffer = Class.forName("android.window.ScreenCapture\$SynchronousScreenCaptureListener")
            .method("getBuffer").invoke(listener) ?: return null
        return buffer.javaClass.method("asBitmap").invoke(buffer) as Bitmap?
    }

    /** Cuts [region] out of [captured], the screen made [divisor] times smaller, in graphics memory. */
    private fun pixelsOf(captured: Bitmap, region: ScreenRegion, divisor: Int): ScreenPixels? {
        val bitmap = if (captured.config == Bitmap.Config.HARDWARE) {
            captured.copy(Bitmap.Config.ARGB_8888, false).also { captured.recycle() } ?: return null
        } else {
            captured
        }
        // Another size is a screen that turned meanwhile. A rounded pixel more or less is none.
        if (abs(bitmap.width - region.screenWidth / divisor) > 1 ||
            abs(bitmap.height - region.screenHeight / divisor) > 1
        ) {
            bitmap.recycle()
            return null
        }
        val row = IntArray(bitmap.width)
        var rowAt = -1
        val pixels = ScreenPixels.thinned(region.width, region.height) { x, y ->
            val rowOfY = ((region.top + y) / divisor).coerceAtMost(bitmap.height - 1)
            if (rowOfY != rowAt) {
                bitmap.getPixels(row, 0, bitmap.width, 0, rowOfY, bitmap.width, 1)
                rowAt = rowOfY
            }
            row[((region.left + x) / divisor).coerceAtMost(bitmap.width - 1)]
        }
        bitmap.recycle()
        return pixels
    }

    private fun fromScreencap(region: ScreenRegion): ScreenPixels? {
        var process: Process? = null
        return try {
            process = ProcessBuilder(SCREENCAP).start()
            process.outputStream.close()
            process.inputStream.use { ScreencapFormat.read(it, region, Build.VERSION.SDK_INT) }
        } catch (e: Exception) {
            Log.w(TAG, "screencap failed: $e")
            null
        } finally {
            process?.destroy()
            process?.waitFor(1, TimeUnit.SECONDS)
        }
    }

    /** Public, but in part declared by a class that is not. */
    private fun Class<*>.method(name: String, vararg types: Class<*>): Method =
        getMethod(name, *types).apply { isAccessible = true }

    private companion object {
        const val TAG = "DmtScreenGrab"
        const val SCREENCAP = "/system/bin/screencap"
        const val MAX_FAILURES = 3
        val INT: Class<*> = Int::class.javaPrimitiveType!!
    }
}

/**
 * The raw output of "screencap": width, height, format and, since Android 9, the colour space, each
 * a little endian int, then the pixels of the whole screen, four bytes each. Unit tested.
 */
internal object ScreencapFormat {

    private const val RGBA_8888 = 1
    private const val RGBX_8888 = 2
    private const val BGRA_8888 = 5

    /** Reads [region] and no further. Null for another format or another size of the screen. */
    fun read(input: InputStream, region: ScreenRegion, sdk: Int): ScreenPixels? {
        val data = DataInputStream(input.buffered(1 shl 16))
        val width = Integer.reverseBytes(data.readInt())
        val height = Integer.reverseBytes(data.readInt())
        val format = Integer.reverseBytes(data.readInt())
        if (sdk >= Build.VERSION_CODES.P) data.readInt()
        if (width != region.screenWidth || height != region.screenHeight) return null
        if (format != RGBA_8888 && format != RGBX_8888 && format != BGRA_8888) return null
        val blueFirst = format == BGRA_8888

        data.skipFully(width.toLong() * 4 * region.top)
        val row = ByteArray(width * 4)
        var rowAt = -1
        return ScreenPixels.thinned(region.width, region.height) { x, y ->
            while (rowAt < y) {
                data.readFully(row)
                rowAt++
            }
            val at = (region.left + x) * 4
            val first = row[at].toInt() and 0xFF
            val green = row[at + 1].toInt() and 0xFF
            val third = row[at + 2].toInt() and 0xFF
            val red = if (blueFirst) third else first
            val blue = if (blueFirst) first else third
            (0xFF shl 24) or (red shl 16) or (green shl 8) or blue
        }
    }

    private fun DataInputStream.skipFully(count: Long) {
        var left = count
        while (left > 0) {
            val skipped = skip(left)
            if (skipped > 0) {
                left -= skipped
            } else {
                if (read() < 0) throw EOFException()
                left--
            }
        }
    }
}
