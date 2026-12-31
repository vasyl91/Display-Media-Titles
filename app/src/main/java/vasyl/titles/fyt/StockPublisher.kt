package vasyl.titles.fyt

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import vasyl.titles.FytOrigin
import vasyl.titles.FytPlayerBus
import vasyl.titles.FytTrack

/**
 * Hands the track of a stock source to [FytPlayerBus].
 *
 * Rules:
 * - A track is published when it changed, and once a second while it plays: after another app had
 *   the screen, the titles take an FYT source back only from its repeated "playing". [evaluate] is
 *   called again for that.
 * - No track removes what was shown, and only what one of [origins] shows.
 * - [show] and [stop] are called on [worker]; the bus is fed on the main thread.
 */
internal class StockPublisher(
    private val tag: String,
    private val worker: Handler,
    private val origins: Set<FytOrigin>,
    evaluate: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val repeat = Runnable(evaluate)
    private var published: FytTrack? = null
    private var publishedAtMs = 0L

    /** Publishes [track] if needed, null for nothing to show. */
    fun show(track: FytTrack?) {
        worker.removeCallbacks(repeat)
        if (track == null) {
            remove()
            return
        }
        val now = SystemClock.elapsedRealtime()
        val previous = published
        val changed = previous == null || previous.origin != track.origin || !previous.sameState(track)
        if (changed || (track.playing && now - publishedAtMs >= REPEAT_MS)) {
            // A repeat is sent with the time it is sent, at least REPEAT_MS after the one before,
            // so FytPlayerBus does not take it for a duplicate.
            val toSend = if (changed) track else track.copy(receivedAt = now)
            if (changed) Log.d(tag, "${track.origin}: ${if (track.playing) "playing" else "paused"} '${track.title}'")
            published = toSend
            publishedAtMs = now
            main.post { FytPlayerBus.publish(toSend) }
        }
        if (track.playing) worker.postDelayed(repeat, REPEAT_MS)
    }

    fun stop() {
        worker.removeCallbacks(repeat)
        remove()
    }

    private fun remove() {
        val last = published ?: return
        published = null
        Log.d(tag, "${last.origin}: nothing to show")
        main.post { FytPlayerBus.publishRemove(origins) }
    }

    private companion object {
        const val REPEAT_MS = 1000L
    }
}
