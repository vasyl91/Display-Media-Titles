package vasyl.titles

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import vasyl.titles.excludeapps.AppScope
import vasyl.titles.helpers.CustomFont

/**
 * The app's preference files, read from disk once and off the main thread.
 *
 * Rules (StrictMode must have nothing to say about the main thread):
 * - [preload] reads the files, and the font chosen in them, on a worker when the process starts.
 *   Whatever needs a setting on the main thread waits for it without blocking ([await],
 *   [whenLoaded]) and only then reads: a read before that blocks on the disk.
 * - Every caller gets the preferences of the application context. A Context looks the file up on
 *   disk the first time it is asked for it, so an activity or a service asked for its own touched
 *   the disk although the file was loaded long ago.
 * - Changes are written with apply() on the main thread; commit() is for workers only.
 */
object AppPrefs {

    /** The settings and what the app remembers. */
    const val MAIN = "savedPrefs"

    /** The packages left out of the titles. */
    private const val EXCLUDED = "ExcludeAppsPrefs"
    private const val KEY_EXCLUDED = "exclude_apps"

    private val loaded = CompletableDeferred<Unit>()

    /** Called once by the Application. */
    fun preload(app: Context) {
        AppScope.launch(Dispatchers.IO) {
            try {
                excluded(app).contains(KEY_EXCLUDED) // waits for the file
                CustomFont.load(main(app))
            } finally {
                loaded.complete(Unit)
            }
        }
    }

    /** Returns when the files are in memory; at once when they are. */
    suspend fun await() = loaded.await()

    /** Runs [block] on the main thread when the files are in memory: at once when they are. Main thread. */
    fun whenLoaded(block: () -> Unit) {
        if (loaded.isCompleted) {
            block()
            return
        }
        AppScope.launch(Dispatchers.Main) {
            await()
            block()
        }
    }

    fun main(context: Context): SharedPreferences = of(context, MAIN)

    fun excluded(context: Context): SharedPreferences = of(context, EXCLUDED)

    fun excludedPackages(context: Context): Set<String> =
        excluded(context).getStringSet(KEY_EXCLUDED, null).orEmpty()

    fun saveExcludedPackages(context: Context, packages: Set<String>) {
        // A new set: the one given to the preferences must never change afterwards.
        excluded(context).edit().putStringSet(KEY_EXCLUDED, HashSet(packages)).apply()
    }

    private fun of(context: Context, name: String): SharedPreferences =
        context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)
}
