package vasyl.titles.color

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import kotlin.system.exitProcess

/**
 * [ScreenGrab] as a root process, started with app_process (see [RootScreenReader]). One process
 * serves the whole time a title is on screen, so root is asked for once and not every half second.
 *
 * Rules:
 * - It only answers regions with their pixels: seven ints in; out the width, the height, 1 when
 *   the reads are slow, and the pixels. A width of 0 stands for "not now".
 * - It ends when its input does, that is with the app's process.
 */
object GrabMain {

    @JvmStatic
    fun main(args: Array<String>) {
        val input = DataInputStream(System.`in`.buffered())
        val output = DataOutputStream(System.out.buffered(1 shl 16))
        val grab = ScreenGrab()
        try {
            while (true) {
                val values = IntArray(ScreenRegion.INTS) { input.readInt() }
                val pixels = ScreenRegion.ofInts(values)?.let { grab.grab(it) }
                output.writeInt(pixels?.width ?: 0)
                output.writeInt(pixels?.height ?: 0)
                output.writeInt(if (grab.slow) 1 else 0)
                pixels?.argb?.forEach { output.writeInt(it) }
                output.flush()
            }
        } catch (_: EOFException) { // the app ended the process
        }
        exitProcess(0)
    }
}
