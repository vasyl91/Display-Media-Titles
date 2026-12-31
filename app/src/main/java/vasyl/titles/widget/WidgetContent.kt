package vasyl.titles.widget

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlin.math.roundToInt

/** What a widget is composed from. The cover is decoded already: widgets are composed on the main thread. */
internal data class WidgetContent(val state: WidgetState, val cover: Bitmap?)

/**
 * The contents of one widget, from what is stored for all of them.
 *
 * Rules:
 * - The cover's file is read here, on a worker, and never while a widget is composed.
 * - It is decoded once per path, so what did not change is equal and nothing is drawn again.
 *
 * @param coverDp the size of the widget's cover; decoded in pixels
 */
internal class WidgetContents(private val context: Context, coverDp: Int) {

    private val coverPx = (coverDp * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)

    /** The cover decoded last, with its path; also when the file could not be read. */
    @Volatile
    private var decoded: Pair<String, Bitmap?>? = null

    val flow: Flow<WidgetContent> = context.widgetDataStore.data
        .catch { e ->
            Log.w("MusicWidget", "Cannot read widget data", e)
            emit(emptyPreferences())
        }
        .map { prefs ->
            val state = prefs.toWidgetState()
            WidgetContent(state, state.albumCoverPath?.takeIf { it.isNotEmpty() }?.let(::coverOf))
        }
        .flowOn(Dispatchers.IO)

    private fun coverOf(path: String): Bitmap? {
        decoded?.let { (decodedPath, cover) -> if (decodedPath == path) return cover }
        return loadAlbumCoverOptimized(path, coverPx).also { decoded = path to it }
    }
}
