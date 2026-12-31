package vasyl.titles.fyt

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Environment
import android.util.Log
import java.io.File
import java.io.IOException

/**
 * The names and logos an FYT unit keeps for its radio stations. Every method reads files or asks a
 * provider: worker threads only.
 */
internal interface Stations {

    /** The authority that announces changes of the list; null for none. */
    val watched: Uri?

    /** The station's name, null for none. */
    fun nameOf(freq: Int): String?

    /** The station's own picture as the bytes of an image file, null for none. */
    fun logoOf(freq: Int): ByteArray?

    companion object {
        fun of(app: Context, is7870: Boolean): Stations = if (is7870) MediaStations(app) else RadioAppStations()

        /** A picture larger than this is no logo. */
        private const val MAX_BYTES = 8L * 1024 * 1024

        fun read(file: File): ByteArray? = try {
            if (file.isFile && file.length() in 1..MAX_BYTES) file.readBytes() else null
        } catch (e: IOException) {
            null
        }
    }
}

/**
 * The stations of com.syu.media, the FYT 7870's radio app (after the FYT Launcher Mod's
 * StockRadioSource and SyuMediaRadioFavorites).
 *
 * Rules:
 * - The name the user gave the station in the app (city_station, [StationRows]) comes first, then
 *   the one of its logo: from com.syu.media's own list (local_assert), or, where that cannot be
 *   read, from the folder of the logos by com.syu.media's rules ([StockLogoNames.parse]).
 * - The picture is the station's logo, else the cover the user gave it.
 * - The authority com.syu.radio is the radio app's own on other units, so its owner is checked.
 * - Asked only while the radio is the source shown: com.syu.media runs then, so a query starts
 *   nothing.
 */
private class MediaStations(private val app: Context) : Stations {

    override val watched: Uri = Uri.parse("content://$AUTHORITY")

    private val isMedias: Boolean by lazy {
        try {
            app.packageManager.resolveContentProvider(AUTHORITY, 0)?.packageName == SyuMediaProtocol.PACKAGE
        } catch (e: RuntimeException) {
            false
        }
    }

    override fun nameOf(freq: Int): String? = StationRows.titleOf(kept(freq)) ?: logoEntry(freq)?.name

    override fun logoOf(freq: Int): ByteArray? =
        logoEntry(freq)?.path?.let { Stations.read(File(it)) }
            ?: StationRows.coverOf(kept(freq))?.let { Stations.read(File(it)) }

    private class Entry(val name: String?, val path: String?)

    private fun logoEntry(freq: Int): Entry? {
        if (isMedias) {
            try {
                return fromList(freq)
            } catch (e: RuntimeException) { // another firmware
                Log.w(TAG, "the station list is not readable, reading the folder: $e")
            }
        }
        return fromFolder(freq)
    }

    private fun fromList(freq: Int): Entry? {
        val cursor = app.contentResolver.query(LOGOS, arrayOf("freq", "cover_path", "title"), null, null, null)
            ?: throw IllegalStateException("no cursor")
        cursor.use { c ->
            // By name: the provider need not keep the order of the columns asked for.
            val freqColumn = c.getColumnIndexOrThrow("freq")
            while (c.moveToNext()) {
                if (c.getInt(freqColumn) == freq) return Entry(StockText.validTag(c.text("title")), c.text("cover_path"))
            }
        }
        return null
    }

    /** /sdcard/radio_logo and the folders of cities in it. Without storage access: nothing. */
    private fun fromFolder(freq: Int): Entry? {
        val top = File(LOGO_DIR).listFiles() ?: return null
        return top.asSequence()
            .flatMap { if (it.isDirectory) it.listFiles().orEmpty().asSequence() else sequenceOf(it) }
            .firstNotNullOfOrNull { file ->
                StockLogoNames.parse(file.name)?.takeIf { it.freq == freq }?.let { Entry(it.name, file.path) }
            }
    }

    /** What the user keeps of the station; nothing where the list cannot be read. */
    private fun kept(freq: Int): List<StationRows.Row> {
        if (!isMedias) return emptyList()
        return try {
            app.contentResolver.query(
                KEPT, arrayOf("favorite", "cover_path", "title", "city"), "freq=?", arrayOf(freq.toString()), null
            )?.use { c ->
                buildList {
                    while (c.moveToNext()) {
                        add(StationRows.Row(c.text("favorite") == "1", c.text("cover_path"), c.text("title"), c.text("city")))
                    }
                }
            }.orEmpty()
        } catch (e: RuntimeException) { // another firmware
            Log.d(TAG, "the user's stations are not readable: $e")
            emptyList()
        }
    }

    private fun Cursor.text(column: String): String? = getString(getColumnIndexOrThrow(column))

    private companion object {
        const val TAG = "DmtStock7870"
        const val AUTHORITY = "com.syu.radio"
        const val LOGO_DIR = "/storage/emulated/0/radio_logo"
        val LOGOS: Uri = Uri.parse("content://$AUTHORITY/local_assert")
        val KEPT: Uri = Uri.parse("content://$AUTHORITY/city_station")
    }
}

/**
 * The stations of com.syu.radio, the radio app of the FYT 7862 and the units like it: its logos in
 * /sdcard/radio_logo, then the list of /sdcard/fmbd ([StockLogoNames]). Its provider is not
 * exported. Without storage access there is nothing to find.
 */
private class RadioAppStations : Stations {

    override val watched: Uri? = null

    @Suppress("DEPRECATION") // the files are the radio app's; there is no other way to them
    private val storage: File by lazy { Environment.getExternalStorageDirectory() } // asks the system: a worker's

    override fun nameOf(freq: Int): String? = logo(freq)?.first ?: listed(freq)?.name

    override fun logoOf(freq: Int): ByteArray? {
        logo(freq)?.let { return Stations.read(it.second) }
        val name = listed(freq)?.logo?.ifEmpty { null } ?: return null
        return Stations.read(File(listFolder, name)) ?: Stations.read(File(listFolder, "$name.bmp"))
    }

    private fun logo(freq: Int): Pair<String, File>? =
        File(storage, "radio_logo").listFiles()?.firstNotNullOfOrNull { file ->
            StockLogoNames.parseRadioApp(file.name, freq)?.let { it to file }
        }

    private val listFolder get() = File(storage, "fmbd")

    private fun listed(freq: Int): StockLogoNames.Station? =
        Stations.read(File(listFolder, "fmbd.txt"))?.let { StockLogoNames.findInList(it.toString(Charsets.UTF_8), freq) }
}
