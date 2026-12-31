package vasyl.titles.fyt

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.util.Log
import androidx.core.content.res.ResourcesCompat
import java.io.File

/**
 * The pictures of the stock sources that are no music files, for the widgets (after the FYT
 * Launcher Mod's StockCoverLoader). Files, a provider and other apps' resources are read: worker
 * threads only.
 *
 * Rules:
 * - An FM station has its own logo ([Stations.logoOf]). Without one the 7870 shows what
 *   com.syu.media does, one of its three pictures of a radio; elsewhere there is none.
 * - An internet radio station names its picture: a drawable of the icon pack [ICON_PACK], an APK
 *   that is not installed. It is opened once and again when the file changed.
 * - What cannot be read is no error: the widget has a picture of its own for that.
 */
internal object StockCovers {

    private const val TAG = "DmtStockCovers"
    private const val ICON_PACK = "/odm/app/cabinet.data"

    private class Pack(val resources: Resources, val packageName: String, val modified: Long)

    private var pack: Pack? = null
    private var unreadableLogged = false

    /** The station's own logo, the bytes of an image file; null for none. */
    fun stationLogo(context: Context, freq: Int, is7870: Boolean): ByteArray? =
        if (freq > 0) Stations.of(context.applicationContext, is7870).logoOf(freq) else null

    /** What com.syu.media shows for a station without a logo. */
    fun stationFallback(context: Context, freq: Int): Drawable? = try {
        val resources = context.packageManager.getResourcesForApplication(SyuMediaProtocol.PACKAGE)
        drawable(resources, SyuMediaProtocol.PACKAGE, StockLogoNames.fallbackDrawable(freq))
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    /** The picture [icon] of an internet radio station. */
    @Synchronized
    fun onlineIcon(context: Context, icon: String): Drawable? {
        if (icon.isBlank()) return null
        val from = openPack(context) ?: return null
        return drawable(from.resources, from.packageName, icon.substringBeforeLast('.'))
    }

    private fun openPack(context: Context): Pack? {
        val modified = File(ICON_PACK).lastModified()
        pack?.takeIf { it.modified == modified }?.let { return it }
        val pm = context.packageManager
        val info = if (modified > 0) pm.getPackageArchiveInfo(ICON_PACK, 0) else null
        val app = info?.applicationInfo
        if (info == null || app == null) {
            if (!unreadableLogged) {
                unreadableLogged = true
                Log.i(TAG, "$ICON_PACK cannot be read: internet radio stations have no picture")
            }
            return null
        }
        app.sourceDir = ICON_PACK
        app.publicSourceDir = ICON_PACK
        return try {
            Pack(pm.getResourcesForApplication(app), info.packageName, modified).also { pack = it }
        } catch (e: PackageManager.NameNotFoundException) {
            Log.w(TAG, "the icon pack has no resources: $e")
            null
        }
    }

    private fun drawable(resources: Resources, packageName: String, name: String): Drawable? {
        val id = resources.getIdentifier(name, "drawable", packageName)
        return try {
            if (id == 0) null else ResourcesCompat.getDrawable(resources, id, null)
        } catch (e: RuntimeException) { // Resources.NotFoundException, a drawable that needs the app's theme
            Log.w(TAG, "$name of $packageName cannot be drawn: $e")
            null
        }
    }
}
