package vasyl.titles.widget

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.net.toUri
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import vasyl.titles.AppPrefs
import vasyl.titles.FytOrigin
import vasyl.titles.FytPlayerBus
import vasyl.titles.MusicService
import vasyl.titles.NotificationListener
import vasyl.titles.PlaybackStates
import vasyl.titles.device.DeviceIdentity
import vasyl.titles.excludeapps.AppScope
import vasyl.titles.fyt.Stock7870Source
import vasyl.titles.fyt.StockAction
import vasyl.titles.fyt.StockRadioSource
import vasyl.titles.fyt.SyuMediaProtocol

/**
 * Handles the widget buttons. Every system call is guarded: a widget click must never crash the app.
 *
 * Rules:
 * - The buttons control the player whose track the widget shows: a media session, com.syu.music
 *   (7862 / 8581, its "launcher music" commands), the radio (StockRadioSource) or a stock source of
 *   the FYT 7870 (com.syu.media's players, BT, the radio; see Stock7870Source.control). The title
 *   overlay only reads, and nothing is ever played without a press.
 * - A stock source that does not run or cannot be reached is not brought up: its page is opened
 *   instead, without playing anything. A press never goes on to another app's player.
 * - Play / pause: see [PlayPauseHold].
 */
object MusicControlHelper {

    private const val TAG = "MusicControlHelper"
    private const val SYU_MUSIC = MusicService.MUSIC_PKG

    /** How long a press waits for a stock source to take it before its page is opened. */
    private const val STOCK_CONTROL_WAIT_MS = 1_000L

    suspend fun onPreviousClicked(context: Context) {
        if (NotificationListener.excludeForWidget) return
        when (NotificationListener.source) {
            NotificationListener.SOURCE_FYT -> {
                val origin = directOrigin()
                if (origin != null) controlStock(context, origin, StockAction.PREVIOUS)
                else sendFytCommand(context, MusicService.PREVMUSIC)
            }
            NotificationListener.SOURCE_CONTROLLER -> withController(context) { it.transportControls.skipToPrevious() }
        }
    }

    suspend fun onPlayPauseClicked(context: Context) {
        if (NotificationListener.excludeForWidget) return
        when (NotificationListener.source) {
            NotificationListener.SOURCE_FYT -> {
                // The state the titles got from the player: MusicService.state only knows the
                // player's own updates, not the launcher's relay, and was always "not playing" then.
                if (!showPressed(context, fytPlaying(), ::fytPlaying)) return
                val origin = directOrigin()
                if (origin != null) controlStock(context, origin, StockAction.PLAY_PAUSE)
                else sendFytCommand(context, MusicService.PLAYPAUSEMUSIC)
            }

            NotificationListener.SOURCE_CONTROLLER -> withController(context) { controller ->
                val playing = PlaybackStates.isActive(controller.playbackState?.state)
                if (!showPressed(context, playing) { controllerPlaying(context) }) return
                if (playing) controller.transportControls.pause() else controller.transportControls.play()
            }
        }
    }

    suspend fun onNextClicked(context: Context) {
        if (NotificationListener.excludeForWidget) return
        when (NotificationListener.source) {
            NotificationListener.SOURCE_FYT -> {
                val origin = directOrigin()
                if (origin != null) controlStock(context, origin, StockAction.NEXT)
                else sendFytCommand(context, MusicService.NEXTMUSIC)
            }
            NotificationListener.SOURCE_CONTROLLER -> withController(context) { it.transportControls.skipToNext() }
        }
    }

    suspend fun openPlayer(context: Context) {
        if (NotificationListener.excludeForWidget) return
        when (NotificationListener.source) {
            NotificationListener.SOURCE_FYT -> {
                val origin = directOrigin()
                if (origin != null) openStockPage(context, origin) else openAppByPackageName(context, SYU_MUSIC)
            }

            NotificationListener.SOURCE_CONTROLLER -> {
                val pkg = NotificationListener.activeControllerPackage
                if (pkg.isNotEmpty()) openAppByPackageName(context, pkg)
            }

            else -> {
                AppPrefs.await()
                val lastController = AppPrefs.main(context).getString("lastMediaController", null)
                if (!lastController.isNullOrEmpty()) openAppByPackageName(context, lastController)
            }
        }
    }

    /** Every "playing" / "paused" on its way to the widgets goes through it (WidgetUpdater). */
    internal val hold = PlayPauseHold()

    /**
     * Shows the opposite symbol at once, and the player's real state [PlayPauseHold.HOLD_MS] later.
     *
     * @return false for a press that is not taken: nothing is to be sent
     */
    private fun showPressed(context: Context, playing: Boolean, actual: () -> Boolean): Boolean {
        val app = context.applicationContext
        if (!hold.press(playing, SystemClock.elapsedRealtime())) {
            Log.d(TAG, "play/pause ignored: the player has not answered the press before")
            return false
        }
        updateWidgetPlayState(app, playing) // as reported; the hold turns it into the opposite
        AppScope.launch {
            delay(PlayPauseHold.HOLD_MS)
            updateWidgetPlayState(app, actual())
        }
        return true
    }

    private fun fytPlaying(): Boolean = FytPlayerBus.last.value?.playing == true

    private fun controllerPlaying(context: Context): Boolean {
        var playing = false
        withController(context) { playing = PlaybackStates.isActive(it.playbackState?.state) }
        return playing
    }

    /** The stock source read directly whose track the widget shows; null for com.syu.music. */
    private fun directOrigin(): FytOrigin? = FytPlayerBus.last.value?.origin?.takeIf { it.isDirectStock }

    /** Sends [action] to a stock source; its page opens when it does not take it within a second. */
    private suspend fun controlStock(context: Context, origin: FytOrigin, action: StockAction) {
        val result = CompletableDeferred<Boolean>()
        if (DeviceIdentity.is7870()) {
            Stock7870Source.control(origin, action) { result.complete(it) }
        } else {
            StockRadioSource.control(action) { result.complete(it) }
        }
        val sent = withTimeoutOrNull(STOCK_CONTROL_WAIT_MS) { result.await() } == true
        if (!sent) {
            Log.i(TAG, "$origin did not take $action: opening its page")
            openStockPage(context, origin)
        }
    }

    /**
     * The page of a stock source. On the 7870 it is one of com.syu.media (the FYT Launcher Mod's
     * StockSources.pageAction): all of them are actions of its main activity; without it,
     * com.syu.media's launch activity. Elsewhere it is the radio app.
     */
    @Suppress("DEPRECATION") // the ResolveInfoFlags overload of resolveActivity() needs API 33
    private fun openStockPage(context: Context, origin: FytOrigin): Boolean {
        if (!DeviceIdentity.is7870()) return openAppByPackageName(context, StockRadioSource.PACKAGE)
        val action = when (origin) {
            FytOrigin.MEDIA_MUSIC -> "com.syu.music"
            FytOrigin.MEDIA_ONLINE -> "com.syu.online"
            FytOrigin.MEDIA_BT -> "com.syu.btmusic"
            FytOrigin.RADIO -> "com.syu.radio"
            else -> null
        }
        return try {
            val pm = context.packageManager
            val page = action?.let { Intent(it).setPackage(SyuMediaProtocol.PACKAGE) }
                ?.takeIf { pm.resolveActivity(it, 0) != null }
                ?: pm.getLaunchIntentForPackage(SyuMediaProtocol.PACKAGE)
                ?: return false
            context.startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (e: RuntimeException) { // ActivityNotFoundException, background start restrictions
            Log.w(TAG, "Cannot open the page of $origin", e)
            false
        }
    }

    fun openAppByPackageName(context: Context, packageName: String): Boolean {
        return try {
            val packageManager = context.packageManager
            @Suppress("DEPRECATION") // the PackageInfoFlags overload needs API 33
            packageManager.getPackageInfo(packageName, 0) // throws if the app is not installed

            val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launchIntent)
                true
            } else {
                // No launcher activity: open the app info page instead.
                openAppInfoInSettings(context, packageName)
            }
        } catch (_: PackageManager.NameNotFoundException) {
            false
        } catch (e: RuntimeException) { // ActivityNotFoundException, SecurityException
            Log.w(TAG, "Cannot open $packageName", e)
            false
        }
    }

    fun openAppInfoInSettings(context: Context, packageName: String): Boolean {
        return try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData("package:$packageName".toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (e: RuntimeException) {
            Log.w(TAG, "Cannot open app info of $packageName", e)
            false
        }
    }

    private fun sendFytCommand(context: Context, action: String) {
        try {
            context.startService(Intent(action).setPackage(SYU_MUSIC))
        } catch (e: RuntimeException) { // IllegalStateException (background start), SecurityException
            Log.w(TAG, "Cannot send $action to $SYU_MUSIC", e)
        }
    }

    /** Runs [block] with the controller of the active player; getActiveSessions throws without access. */
    private inline fun withController(context: Context, block: (MediaController) -> Unit) {
        val pkg = NotificationListener.activeControllerPackage
        if (pkg.isEmpty()) return
        try {
            val manager = context.getSystemService(MediaSessionManager::class.java) ?: return
            val component = ComponentName(context, NotificationListener::class.java)
            manager.getActiveSessions(component).firstOrNull { it.packageName == pkg }?.let(block)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Media control failed for $pkg", e)
        }
    }
}
