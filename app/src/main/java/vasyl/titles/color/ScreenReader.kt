package vasyl.titles.color

import android.content.Context
import android.util.Log
import vasyl.titles.Privileges
import vasyl.titles.privileged.PrivilegedShell
import vasyl.titles.privileged.RootShell
import vasyl.titles.privileged.ShellCommands
import vasyl.titles.privileged.ShizukuHost
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

/**
 * Where the pixels under the title come from. Only a process with system rights may read the
 * screen, so:
 * - the system flavors read it themselves ([ScreenGrab]);
 * - the standard flavor does through Shizuku, else root, while "Use Shizuku / root" is on;
 * - without either there is no reader, and the title keeps the user's colour.
 *
 * Used on one worker thread, except [close].
 */
internal interface ScreenReader {

    /**
     * @param takenBy when the screenshot was there (uptime), 0 where only the end of [read] is
     *   known: a scrolling text moves on while its pixels are copied
     */
    class Result(val pixels: ScreenPixels?, val slow: Boolean, val takenBy: Long = 0L)

    /** Blocking. Null when this reader does not work (any more). */
    fun read(region: ScreenRegion): Result?

    /** Ends a [read] that waits. Any thread. */
    fun close() {}

    companion object {

        /** The user lets this app read the screen. */
        fun isAllowed(context: Context): Boolean = Privileges.isSystemUid || PrivilegedShell.isEnabled(context)

        /** Whether there may be a reader now. Blocking (looks for su). */
        fun isAvailable(context: Context): Boolean = Privileges.isSystemUid ||
            isAllowed(context) && (PrivilegedShell.hasShizuku() || PrivilegedShell.hasRootBlocking())

        /** Blocking (looks for su). */
        fun open(context: Context): ScreenReader? = when {
            Privileges.isSystemUid -> OwnScreenReader()
            !isAllowed(context) -> null
            PrivilegedShell.hasShizuku() -> ShizukuScreenReader()
            PrivilegedShell.hasRootBlocking() -> RootScreenReader(context.applicationInfo.sourceDir)
            else -> null
        }
    }
}

private class OwnScreenReader : ScreenReader {
    private val grab = ScreenGrab()

    override fun read(region: ScreenRegion): ScreenReader.Result {
        val pixels = grab.grab(region)
        return ScreenReader.Result(pixels, grab.slow, grab.takenBy)
    }
}

private class ShizukuScreenReader : ScreenReader {
    override fun read(region: ScreenRegion): ScreenReader.Result? = ShizukuHost.grab(region)
}

/** [GrabMain] in one root process that lives as long as this reader. */
private class RootScreenReader(private val apk: String) : ScreenReader {

    @Volatile
    private var process: Process? = null

    @Volatile
    private var closed = false
    private var input: DataInputStream? = null
    private var output: DataOutputStream? = null

    override fun read(region: ScreenRegion): ScreenReader.Result? = try {
        if (!start()) {
            null
        } else {
            val out = checkNotNull(output)
            region.toInts().forEach(out::writeInt)
            out.flush()
            answer(checkNotNull(input))
        }
    } catch (e: IOException) { // root was refused, or the process ended
        if (!closed) Log.w(TAG, "the root screen reader ended: $e")
        close()
        null
    }

    private fun answer(from: DataInputStream): ScreenReader.Result {
        val width = from.readInt()
        val height = from.readInt()
        val slow = from.readInt() == 1
        if (width == 0) return ScreenReader.Result(null, slow)
        if (width < 0 || height <= 0 || width.toLong() * height > ScreenPixels.MAX_PIXELS * 2) {
            throw IOException("not an answer: $width x $height") // some su prints a text first
        }
        return ScreenReader.Result(ScreenPixels(width, height, IntArray(width * height) { from.readInt() }), slow)
    }

    private fun start(): Boolean {
        if (closed) return false
        if (process != null) return true
        val line = ShellCommands.screenReaderLine(apk) ?: return false
        val started = RootShell.start(line) ?: return false
        process = started
        if (closed) started.destroy()
        input = DataInputStream(started.inputStream.buffered(1 shl 16))
        output = DataOutputStream(started.outputStream.buffered())
        return true
    }

    override fun close() {
        closed = true
        process?.destroy()
    }

    private companion object {
        const val TAG = "DmtScreenGrab"
    }
}
