package vasyl.titles.overlay

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.view.Display
import androidx.core.content.edit
import vasyl.titles.helpers.CustomFont
import vasyl.titles.helpers.MarqueeDrawView
import kotlin.math.roundToInt

/**
 * How and where the caption is drawn: the settings of the current orientation, read for the window
 * (NotificationListener) and for the placement editor alike, so the editor shows what will be.
 */
class OverlayStyle private constructor(
    val box: CaptionBox,
    /** The box counts from the display's corner; otherwise the window lies on the status bar. */
    val isFree: Boolean,
    val size: Int,
    val typeface: Int,
    val outlined: Boolean,
    /** The user's own font, with a typeface; null for one of the system's. */
    val font: CustomFont.Font?,
    val ttfOffset: Float,
    val textColor: Int,
    val bgColor: Int,
    /** The text follows what lies under it, see [vasyl.titles.color.BackgroundColors]. */
    val matchBackground: Boolean,
    val displayArtist: Boolean,
) {

    /** Gives [view] everything but its text and place. */
    fun applyTo(view: MarqueeDrawView) {
        view.setTextColor(textColor)
        view.setTextSizeSp(size.toFloat())
        view.setBgColorInt(bgColor, 0f)
        view.setCustomTypeface(font?.typeface)
        if (font != null) {
            view.translationY = ttfOffset
        } else {
            view.setTypefaceMode(typeface)
        }
        view.setOutlined(outlined)
    }

    companion object {
        const val PREF_MATCH_BACKGROUND = "match_background"

        /** "Outlined" used to be a typeface of its own. */
        private const val LEGACY_TYPEFACE_OUTLINED = 4

        fun read(context: Context, prefs: SharedPreferences): OverlayStyle {
            val size = prefs.getInt("size", 16)
            var typeface = prefs.getInt("typeface", 0)
            var outlined = prefs.getBoolean("typeface_outlined", false)
            if (typeface == LEGACY_TYPEFACE_OUTLINED) {
                typeface = 0
                outlined = true
                prefs.edit { putInt("typeface", 0).putBoolean("typeface_outlined", true) }
            }
            var font: CustomFont.Font? = null
            if (typeface == CustomFont.TYPEFACE_TTF) {
                val path = prefs.getString(CustomFont.PREF_PATH, null)
                val loaded = CustomFont.of(path)
                font = loaded?.takeIf { it.typeface != null }
                if (font == null) {
                    typeface = 0
                    // Only a font known to be gone is given up, not one that is not loaded.
                    if (path == null || loaded != null) prefs.edit { putInt("typeface", 0) }
                }
            }
            val ttfUp = prefs.getInt("ttf_up", 0)
            val ttfDown = prefs.getInt("ttf_down", 0)

            val statusBarHeight = statusBarHeight(context)
            var height = when {
                font != null -> statusBarHeight + size * 2.5f
                size > 22 -> (statusBarHeight + size).toFloat()
                else -> statusBarHeight.toFloat()
            }.roundToInt().coerceAtLeast(1)

            val position = readPosition(context, prefs)
            if (position.isFree) {
                // Away from the status bar its height says nothing: the line of text has to fit.
                height = maxOf(height, MarqueeDrawView.lineHeight(context, size.toFloat(), typeface, font?.typeface))
            }
            val screen = screenSize(context)
            return OverlayStyle(
                box = position.box(height, screen.x, screen.y),
                isFree = position.isFree,
                size = size,
                typeface = typeface,
                outlined = outlined,
                font = font,
                ttfOffset = when {
                    ttfDown > 0 -> ttfDown.toFloat()
                    ttfUp > 0 -> -ttfUp.toFloat()
                    else -> 0f
                },
                textColor = parseColorOr(prefs.getString("color", "#FFFFFF"), Color.WHITE),
                bgColor = parseColorOr(prefs.getString("bg_color", "transparent"), Color.TRANSPARENT),
                matchBackground = prefs.getBoolean(PREF_MATCH_BACKGROUND, false),
                displayArtist = prefs.getBoolean("artist_box", true),
            )
        }

        /** The position stored for the current orientation. */
        fun readPosition(context: Context, prefs: SharedPreferences): CaptionPosition {
            val keys = Keys.of(context)
            val width = context.resources.displayMetrics.widthPixels
            val up = prefs.getInt("up", 0)
            val down = prefs.getInt("down", 0)
            return CaptionPosition(
                margin = prefs.getInt(
                    keys.margin, prefs.getInt("marginPercentage", CaptionPosition.defaultMargin(width))
                ),
                width = prefs.getInt(
                    keys.width, prefs.getInt("widthPercentage", CaptionPosition.defaultWidth(width))
                ).coerceAtLeast(1),
                top = if (prefs.contains(keys.top)) prefs.getInt(keys.top, 0) else null,
                offset = when {
                    down > 0 -> down
                    up > 0 -> -up
                    else -> 0
                },
            )
        }

        fun savePosition(context: Context, prefs: SharedPreferences, position: CaptionPosition) {
            val keys = Keys.of(context)
            prefs.edit {
                putInt(keys.margin, position.margin)
                putInt(keys.width, position.width)
                if (position.top != null) putInt(keys.top, position.top) else remove(keys.top)
            }
        }

        /** Back to the status bar, with the default margin and width, in the current orientation. */
        fun resetPosition(context: Context, prefs: SharedPreferences) {
            val keys = Keys.of(context)
            prefs.edit { remove(keys.margin).remove(keys.width).remove(keys.top) }
        }

        /** The whole display in its current orientation, with the system bars. */
        fun screenSize(context: Context): Point {
            val size = Point()
            @Suppress("DEPRECATION") // WindowMetrics needs a visual context and API 30
            context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.getRealSize(size)
            if (size.x <= 0 || size.y <= 0) {
                val metrics = context.resources.displayMetrics
                size.set(metrics.widthPixels, metrics.heightPixels)
            }
            return size
        }

        private fun statusBarHeight(context: Context): Int {
            val res = context.resources
            val id = res.getIdentifier("status_bar_height", "dimen", "android")
            return if (id > 0) res.getDimensionPixelSize(id) else 0
        }

        private fun parseColorOr(value: String?, fallback: Int): Int = when {
            value.isNullOrBlank() -> fallback
            value.equals("transparent", ignoreCase = true) -> Color.TRANSPARENT
            else -> try {
                Color.parseColor(value)
            } catch (_: IllegalArgumentException) {
                fallback
            }
        }
    }

    /** The preferences of one orientation. */
    private class Keys(val margin: String, val width: String, val top: String) {
        companion object {
            fun of(context: Context): Keys =
                if (context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                    Keys("margin_landscape", "width_landscape", "top_landscape")
                } else {
                    Keys("margin_portrait", "width_portrait", "top_portrait")
                }
        }
    }
}
