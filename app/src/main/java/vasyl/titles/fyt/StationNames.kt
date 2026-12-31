package vasyl.titles.fyt

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.util.Log
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * The name the unit keeps for the radio station tuned in, for stations without RDS (see
 * [Stations] for where it comes from).
 *
 * Rules:
 * - Asked only while the radio is the source shown.
 * - com.syu.media fills its list a while after it starts, and the user may name a station while it
 *   plays; it announces both: the answers kept here are dropped then and the station is looked up
 *   again.
 * - The reads run on a thread of their own; [onFound] is called on [worker], with null for a
 *   station without a name. It is called for every look up, also when the name is the same: the
 *   station may have a logo now.
 *
 * Every method is called on [worker].
 */
internal class StationNames(
    private val app: Context,
    private val worker: Handler,
    private val stations: Stations,
    private val onFound: (freq: Int, name: String?) -> Unit,
) {
    private val reader: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "FytStations").apply { isDaemon = true }
    }
    private val known = HashMap<Int, String?>()
    private var wanted = 0
    private var observer: ContentObserver? = null

    /** The radio became the source shown: a logo added since the last time counts. */
    fun onRadioShown() {
        known.clear()
        val list = stations.watched ?: return
        if (observer != null) return
        val watcher = object : ContentObserver(worker) {
            override fun onChange(selfChange: Boolean) {
                known.clear()
                if (wanted > 0) request(wanted)
            }
        }
        try {
            app.contentResolver.registerContentObserver(list, true, watcher)
            observer = watcher
        } catch (e: RuntimeException) { // SecurityException: no such provider for this app
            Log.d(TAG, "the station list is not watched: $e")
        }
    }

    fun onRadioHidden() {
        wanted = 0
        val watcher = observer ?: return
        observer = null
        try {
            app.contentResolver.unregisterContentObserver(watcher)
        } catch (e: RuntimeException) {
            Log.d(TAG, "cannot stop watching the station list: $e")
        }
    }

    fun request(freq: Int) {
        wanted = freq
        if (freq <= 0) return
        if (known.containsKey(freq)) {
            onFound(freq, known[freq])
            return
        }
        try {
            reader.execute {
                val name = stations.nameOf(freq)
                worker.post {
                    known[freq] = name
                    if (freq == wanted) onFound(freq, name)
                }
            }
        } catch (_: RejectedExecutionException) { // stopped meanwhile
        }
    }

    fun stop() {
        onRadioHidden()
        reader.shutdown()
    }

    private companion object {
        const val TAG = "DmtStations"
    }
}
