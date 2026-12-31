package vasyl.titles.fyt

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.util.Log
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * The name the FYT 7870 keeps for a radio station without RDS: the one its radio app shows, taken
 * from the station logos in /sdcard/radio_logo (after the FYT Launcher Mod's StockRadioSource).
 *
 * Rules:
 * - com.syu.media's own list is asked first (content://com.syu.radio/local_assert). The authority
 *   is com.syu.radio's on other units, so its owner is checked. Where the list cannot be read, the
 *   folder is, by com.syu.media's rules ([StockLogoNames]).
 * - Asked only while the radio is the source shown: com.syu.media runs then, so the query starts
 *   nothing.
 * - com.syu.media fills its list a while after it starts and announces it: the answers kept here
 *   are dropped then and the station is looked up again.
 * - The reads run on a thread of their own; [onName] is called on [worker].
 *
 * Every method is called on [worker].
 */
internal class StationNames(
    private val app: Context,
    private val worker: Handler,
    private val onName: (freq: Int, name: String?) -> Unit,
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
        if (observer != null) return
        val watcher = object : ContentObserver(worker) {
            override fun onChange(selfChange: Boolean) {
                known.clear()
                if (wanted > 0) request(wanted)
            }
        }
        try {
            app.contentResolver.registerContentObserver(LIST, false, watcher)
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
            onName(freq, known[freq])
            return
        }
        try {
            reader.execute {
                val name = lookUp(freq)
                worker.post {
                    known[freq] = name
                    if (freq == wanted) onName(freq, name)
                }
            }
        } catch (_: RejectedExecutionException) { // stopped meanwhile
        }
    }

    fun stop() {
        onRadioHidden()
        reader.shutdown()
    }

    private fun lookUp(freq: Int): String? {
        if (listIsMedias()) {
            try {
                return fromList(freq)
            } catch (e: RuntimeException) { // another firmware
                Log.w(TAG, "the station list is not readable, reading the folder: $e")
            }
        }
        return fromFolder(freq)
    }

    private fun listIsMedias(): Boolean = try {
        app.packageManager.resolveContentProvider(AUTHORITY, 0)?.packageName == SyuMediaProtocol.PACKAGE
    } catch (e: RuntimeException) {
        false
    }

    private fun fromList(freq: Int): String? {
        val cursor = app.contentResolver.query(LIST, arrayOf("freq", "title"), null, null, null)
            ?: throw IllegalStateException("no cursor")
        cursor.use { c ->
            // By name: the provider need not keep the order of the columns asked for.
            val freqColumn = c.getColumnIndexOrThrow("freq")
            val titleColumn = c.getColumnIndexOrThrow("title")
            while (c.moveToNext()) {
                if (c.getInt(freqColumn) == freq) return StockText.validTag(c.getString(titleColumn))
            }
        }
        return null
    }

    /** /sdcard/radio_logo and the folders of cities in it. Without storage access: nothing. */
    private fun fromFolder(freq: Int): String? {
        val top = File(LOGO_DIR).listFiles() ?: return null
        return top.asSequence()
            .flatMap { if (it.isDirectory) it.listFiles().orEmpty().asSequence() else sequenceOf(it) }
            .firstNotNullOfOrNull { file -> StockLogoNames.parse(file.name)?.takeIf { it.freq == freq } }
            ?.name
    }

    private companion object {
        const val TAG = "DmtStock7870"
        const val AUTHORITY = "com.syu.radio"
        const val LOGO_DIR = "/storage/emulated/0/radio_logo"
        val LIST: Uri = Uri.parse("content://$AUTHORITY/local_assert")
    }
}
