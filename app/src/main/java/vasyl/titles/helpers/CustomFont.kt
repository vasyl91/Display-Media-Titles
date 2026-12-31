package vasyl.titles.helpers

import android.content.SharedPreferences
import android.graphics.Typeface
import java.io.File

/**
 * The user's own font, kept in memory: the main thread draws with it and never opens its file.
 *
 * Rules:
 * - Only [load] touches the file, on a worker: when the process starts (AppPrefs) and when a font
 *   was imported.
 * - [of] answers from memory. A font that is not there, or no font at all, has no typeface.
 */
object CustomFont {

    const val PREF_TYPEFACE = "typeface"
    const val PREF_PATH = "typeface_ttf"

    /** The value of [PREF_TYPEFACE] for the user's own font. */
    const val TYPEFACE_TTF = 3

    /** [typeface] is null when the file is gone or no font. */
    class Font(val path: String, val typeface: Typeface?)

    @Volatile
    private var font: Font? = null

    /** Loads the font the settings name. Blocking. */
    fun load(prefs: SharedPreferences) {
        if (prefs.getInt(PREF_TYPEFACE, 0) != TYPEFACE_TTF) return
        prefs.getString(PREF_PATH, null)?.let(::load)
    }

    /** Loads the font [path]. Blocking. */
    fun load(path: String) {
        font = Font(path, typefaceOf(File(path)))
    }

    /** The font of [path], null when it has not been loaded. */
    fun of(path: String?): Font? = font?.takeIf { it.path == path }

    private fun typefaceOf(file: File): Typeface? = try {
        if (file.isFile) Typeface.createFromFile(file) else null
    } catch (e: RuntimeException) { // no font
        null
    }
}
