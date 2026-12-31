package vasyl.titles

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.MediaMetadata
import android.media.MediaMetadataRetriever
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vasyl.titles.color.BackgroundColors
import vasyl.titles.color.TextContrast
import vasyl.titles.excludeapps.AppScope
import vasyl.titles.device.DeviceIdentity
import vasyl.titles.fyt.Stock7870Source
import vasyl.titles.fyt.StockText
import vasyl.titles.fyt.RadioCaption
import vasyl.titles.fyt.RadioSettings
import vasyl.titles.fyt.RadioState
import vasyl.titles.fyt.StockCovers
import vasyl.titles.fyt.StockRadioSource
import vasyl.titles.fyt.SyuMediaProtocol
import vasyl.titles.helpers.Helpers
import vasyl.titles.overlay.CaptionBox
import vasyl.titles.overlay.OverlayStyle
import vasyl.titles.privileged.OverlayAlpha
import vasyl.titles.helpers.MarqueeDrawView
import vasyl.titles.receivers.PhoneListener
import vasyl.titles.widget.FolderCover
import vasyl.titles.widget.Lrc
import vasyl.titles.widget.updateWidgetCover
import vasyl.titles.widget.updateWidgetFromService
import vasyl.titles.widget.updateWidgetPlayState
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.lang.ref.WeakReference
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Shows the current track as an overlay (status bar area) and feeds the home screen widgets.
 *
 * Sources:
 *  - media sessions of regular players ([MediaController]),
 *  - the FYT player (com.syu.music), which has no media session and reports through [MusicService],
 *  - on the FYT 7870 (by its chipset) its stock sources, read by [Stock7870Source]: com.syu.media's
 *    music and internet radio, BT audio and the radio. They take the FYT player's place, and
 *    com.syu.media's own session (no metadata) is left out,
 *  - on the other FYT units the radio, read by [StockRadioSource], when the user turned it on
 *    ([RadioSettings]).
 *
 * Which of them is shown: [TitleArbiter] decides for the FYT player, [PlaybackStates] says what a
 * session's state means; only what plays is shown.
 *
 * Touches always pass through the title. In the standard flavor on Android 12+ that costs it a
 * fifth of its opacity, unless "Use Shizuku / root" is on ([vasyl.titles.privileged.OverlayAlpha]).
 *
 * Threading: everything that touches state or windows runs on the main thread. File access, bitmap
 * decoding and scaling run on [Dispatchers.IO] inside [scope], which only lives between
 * [onListenerConnected] and [onListenerDisconnected]; nothing can fire after a disconnect anymore.
 * The settings are read once they are in memory ([AppPrefs]): the work of a connection starts then
 * ([onReady]).
 */
class NotificationListener : NotificationListenerService() {

    companion object {
        /** Outlined used to be a typeface of its own (value 4); it is now a separate option. */
        private const val TAG = "NotificationListener"

        /** Values accepted by [setStatus]. */
        const val MEDIA_SOURCE_ANY = 0
        const val MEDIA_SOURCE_FYT = 1
        const val MEDIA_SOURCE_CONTROLLER = 2

        const val SOURCE_FYT = "fyt"
        const val SOURCE_CONTROLLER = "mediaController"
        private const val FYT_PACKAGE = MusicService.MUSIC_PKG

        /** For these players the "artist" is the channel name, so only the title is displayed. */
        private val YOUTUBE_PACKAGES = setOf(
            "com.google.android.youtube", "app.revanced.android.youtube", "app.rvx.android.youtube",
        )

        private const val DEFAULT_STATUS_DELAY_MS = 2_000L
        private const val CONFIG_CHANGE_DELAY_MS = 500L
        private const val RECONNECT_CHECK_DELAY_MS = 15_000L
        private const val FYT_BLOCK_AFTER_CONTROLLER_MS = 2_500L
        private const val WATCHDOG_ACTIVE_MS = 2_000L
        private const val WATCHDOG_IDLE_MS = 2_000L
        private const val SESSION_CHECK_DEBOUNCE_MS = 250L
        private const val SESSION_RECHECK_MS = 1_000L
        /** Between the checks of [SyuMusicSilence], and how many follow one audio change. */
        private const val SILENCE_CHECK_MS = 1_500L
        private const val SILENCE_CHECKS = 4
        /** How long a session may buffer, connect, skip or seek before its title goes. */
        private const val TRANSITIONAL_HIDE_MS = 1_500L
        /** Players send the picture in one or more updates after the title. */
        private const val COVER_REFRESH_DELAY_MS = 300L
        /** A file that could not be opened (a drive just plugged in) is read once more after this. */
        private const val COVER_RETRY_MS = 1_500L
        private const val COVER_MAX_PX = 512
        private const val FALLBACK_ICON_PX = 256
        private const val COVER_CORNER_RATIO = 0.07f

        /** Settings preview shown when appearance settings change and no title is on screen. */
        private const val PREVIEW_DURATION_MS = 3_000L
        /** The preview text is made at least this much wider than the caption, so it scrolls. */
        private const val PREVIEW_MIN_WIDTH_FACTOR = 1.5f
        private const val PREVIEW_SEPARATOR = "  \u2022  "

        private const val OVERLAY_FLAGS =
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

        @Volatile @JvmStatic var source: String = ""
        @Volatile @JvmStatic var activeControllerPackage: String = ""
        @Volatile @JvmStatic var excludeForWidget: Boolean = false

        @Volatile private var instanceRef: WeakReference<NotificationListener>? = null
        @Volatile private var cacheTrimmed = false
        private var placementEditorOpen = false // main thread only

        fun setInstance(instance: NotificationListener) {
            instanceRef = WeakReference(instance)
        }

        /** True while the system has the listener connected (checked by [ListenerGuard]). */
        @JvmStatic
        val isConnected: Boolean
            get() = instanceRef?.get()?.bound == true

        /** Re-evaluates the current player and shows it again. Safe to call from any thread. */
        @JvmStatic
        fun setDefaultStatusFromCompanion() {
            val service = instanceRef?.get() ?: return
            service.mainHandler.post { service.setDefaultStatus() }
        }

        /**
         * Appearance settings changed (font, colors, size, position, margin, width): the title on
         * screen is re-created with them right away; without one, a scrolling preview is shown for
         * three seconds. Safe to call from any thread.
         */
        @JvmStatic
        fun previewAppearance() {
            val service = instanceRef?.get() ?: return
            service.mainHandler.post { service.onAppearanceChanged() }
        }

        /**
         * The placement editor is open: it draws the caption itself, so the window stays unseen
         * (but goes on following the player). Closed, the window or a preview appears at the new
         * place. Main thread.
         */
        @JvmStatic
        fun setPlacementEditorOpen(open: Boolean) {
            if (placementEditorOpen == open) return
            placementEditorOpen = open
            val service = instanceRef?.get() ?: return
            if (open) service.overlayView?.visibility = View.INVISIBLE else service.onPlacementEditorClosed()
        }

        /**
         * "Use Shizuku / root" was turned on or off: a title on screen gets the touch opacity limit
         * raised, or the limit goes back at once. Safe to call from any thread.
         */
        @JvmStatic
        fun onPrivilegedHelperChanged(context: Context, enabled: Boolean) {
            val app = context.applicationContext
            Handler(Looper.getMainLooper()).post {
                val service = instanceRef?.get()
                if (enabled) {
                    if (service?.overlayView != null) OverlayAlpha.onWindowShown(app)
                } else {
                    OverlayAlpha.onWindowHiddenNow(app)
                }
            }
        }

        /** "Show the radio" was turned on or off: the radio appears or goes at once. Any thread. */
        @JvmStatic
        fun onRadioSettingChanged() {
            val service = instanceRef?.get() ?: return
            service.mainHandler.post { if (service.connected) service.applyRadioSetting() }
        }

        /**
         * Display settings changed (titles on/off, artist, station, FYT title source, excluded apps): the
         * current player is re-evaluated immediately instead of after the usual delay.
         */
        @JvmStatic
        fun refreshNow() {
            val service = instanceRef?.get() ?: return
            service.mainHandler.post { service.setDefaultStatus(0L) }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // State (main thread only)
    // ---------------------------------------------------------------------------------------------

    private val mainHandler = Handler(Looper.getMainLooper())
    private val prefs: SharedPreferences by lazy { AppPrefs.main(this) }
    /** What the title's window is made from, and for which [overlayType]; see [windowContext]. */
    private var windowContext: Pair<Int, Context>? = null
    private val defaultCover: Bitmap by lazy { createDefaultCover() }

    private var scope: CoroutineScope? = null
    /** The system has the listener connected. */
    @Volatile private var bound = false
    /** [bound], and the settings are loaded: the listener works. */
    private var connected = false
    private var destroyed = false

    private var mediaSessionManager: MediaSessionManager? = null
    private var audioManager: AudioManager? = null
    private var listenerComponent: ComponentName? = null
    private var sessionListenerRegistered = false
    private var playbackCallbackRegistered = false
    private var compatReceiverRegistered = false
    private val sessionListener = SessionListener(WeakReference(this))
    private val playbackCallback = PlaybackCallback(WeakReference(this))
    private val compatReceiver = CompatReceiver(WeakReference(this))

    // Overlay
    private var privileged = false

    // FYT 7870 (by its chipset): its stock sources come through Stock7870Source
    private var is7870 = false
    private var relayIgnoredLogged = false
    private var overlayType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    private var overlayView: View? = null
    /** The layout of [overlayView], for switching its touch mode when the opacity limit changes. */
    private var overlayParams: WindowManager.LayoutParams? = null
    private val obscuringLimitListener: (Boolean) -> Unit = { full -> onObscuringLimitChanged(full) }
    private var overlaySpec: OverlaySpec? = null
    /** "Match the background": colours the text of [overlayView] while it is on screen. */
    private val backgroundColors by lazy { BackgroundColors(applicationContext) }
    /** Track shown by [overlayView]; null when nothing or only the settings preview is on screen. */
    private var displayedContent: StatusContent? = null
    private var previewShowing = false
    private var previewJob: Job? = null

    // Media session source
    private var mediaController: MediaController? = null
    private var controllerCallback: ControllerCallback? = null
    private var meta: MediaMetadata? = null
    private var currentState: Int? = null
    private var songCur: String? = null
    private var songPrev: String? = null   // in memory only (was persisted and hid the overlay after restarts)
    private var prevState: Int = PlaybackState.STATE_STOPPED

    // FYT source
    /** The FYT player's state and what it makes the titles do (playing, shown, start, window). */
    private val arbiter = TitleArbiter()
    private var fytInfo: FytInfo? = null
    private var fytGeneration = 0
    private var fytTotalMinutes = 0L
    private var fytCurMinutes = 0L
    @Volatile private var fytMetadataCache: FytMetadata? = null

    // Last applied content
    private var song: String = ""
    private var artist: String = ""
    private var shouldExclude = false
    private var lastWidgetSong: String? = null
    private var lastWidgetArtist: String? = null
    private var lastSavedController: String? = null
    /** What was applied last, for a picture that comes after its title. */
    private var lastContent: StatusContent? = null

    private var defaultStatusJob: Job? = null
    private var fytAllowedJob: Job? = null
    private var sessionCheckJob: Job? = null
    private var silenceCheckJob: Job? = null
    private var transitionalHideJob: Job? = null
    private var coverJob: Job? = null
    private var coverRefreshJob: Job? = null
    private var fytResolveJob: Job? = null

    /** Duration / position of the current track in milliseconds. */
    var totalMinutes: Long = 0
    var curMinutes: Long = 0

    // ---------------------------------------------------------------------------------------------
    // Lifecycle
    // ---------------------------------------------------------------------------------------------

    override fun onCreate() {
        super.onCreate()
        setInstance(this)
        updateWidgetPlayState(this, false)
        // A process that died with the touch opacity limit raised: it goes back now.
        OverlayAlpha.listener = obscuringLimitListener
        OverlayAlpha.onWindowHiddenNow(this)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        if (destroyed) return
        disconnectInternal() // tolerate a second connect without a disconnect in between

        val newScope = CoroutineScope(
            SupervisorJob() + Dispatchers.Main.immediate +
                CoroutineExceptionHandler { _, t -> Log.e(TAG, "Listener coroutine failed", t) }
        )
        scope = newScope
        bound = true
        // At once when the settings are in memory, which they are except right after the start.
        newScope.launch {
            AppPrefs.await()
            onReady(newScope)
        }
    }

    /** The listener is connected and the settings are loaded. */
    private fun onReady(newScope: CoroutineScope) {
        connected = true
        listenerComponent = ComponentName(this, NotificationListener::class.java)
        privileged = Privileges.canUseSystemOverlay(this)
        overlayType = Privileges.overlayWindowType(this)
        mediaSessionManager = getSystemService(MediaSessionManager::class.java)
        audioManager = getSystemService(AudioManager::class.java)

        // The FYT state of an earlier connection may be stale (updates are dropped while
        // disconnected); setDefaultStatus() below restores it from FytPlayerBus.last.
        arbiter.reset()
        songPrev = null
        prevState = PlaybackState.STATE_STOPPED
        lastWidgetSong = null
        lastWidgetArtist = null
        lastContent = null

        registerSessionListener()
        registerPlaybackCallback()
        registerCompatReceiver()
        newScope.launch { FytPlayerBus.events.collect { onFytEvent(it) } }

        // The stock sources read directly: on the FYT 7870 com.syu.media, BT and the radio, on the
        // other FYT units the radio. After the collector above runs and before the sessions are
        // looked at (com.syu.media's is left out).
        is7870 = DeviceIdentity.is7870()
        applyRadioSetting()
        if (is7870) Stock7870Source.start(applicationContext)

        checkActiveSessions()
        setDefaultStatus(DEFAULT_STATUS_DELAY_MS)

        // Call state tracking. This used to be an explicit broadcast to PhoneStateBroadcastReceiver
        // (which registered one more listener each time) plus a broadcast to SecretCode that did
        // nothing without the secret code action.
        PhoneListener.register(this)

        startSessionWatchdog(newScope)
        trimCacheOnce()
    }

    private fun applyRadioSetting() {
        val shown = RadioSettings.isShown(this)
        when {
            is7870 -> Stock7870Source.radioShown = shown
            shown -> StockRadioSource.start(applicationContext)
            else -> StockRadioSource.stop()
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        disconnectInternal()
        if (!destroyed) {
            // The system retries a lost binding only once; repair it if it does not come back.
            // (requestRebind() was used here before; it only undoes requestUnbind().)
            ListenerGuard.check(applicationContext, RECONNECT_CHECK_DELAY_MS)
        }
    }

    override fun onDestroy() {
        destroyed = true
        // Not in disconnectInternal(), which also runs at the start of every connect.
        Stock7870Source.stop()
        StockRadioSource.stop()
        disconnectInternal()
        OverlayAlpha.onWindowHiddenNow(this)
        if (OverlayAlpha.listener === obscuringLimitListener) OverlayAlpha.listener = null
        if (instanceRef?.get() === this) instanceRef = null
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!connected) return
        removeWindowView()
        setDefaultStatus(CONFIG_CHANGE_DELAY_MS)
    }

    private fun disconnectInternal() {
        bound = false
        connected = false
        scope?.cancel()
        scope = null
        defaultStatusJob = null
        fytAllowedJob = null
        sessionCheckJob = null
        silenceCheckJob = null
        transitionalHideJob = null
        coverJob = null
        coverRefreshJob = null
        fytResolveJob = null
        arbiter.allowFyt()

        removeWindowView()
        unregisterCompatReceiver()
        unregisterPlaybackCallback()
        unregisterSessionListener()
        detachController()
        mainHandler.removeCallbacksAndMessages(null)
    }

    // ---------------------------------------------------------------------------------------------
    // Registrations
    // ---------------------------------------------------------------------------------------------

    private fun registerSessionListener() {
        val manager = mediaSessionManager ?: return
        try {
            manager.addOnActiveSessionsChangedListener(sessionListener, listenerComponent, mainHandler)
            sessionListenerRegistered = true
        } catch (e: RuntimeException) { // SecurityException when notification access is missing
            Log.e(TAG, "Cannot register the active sessions listener", e)
        }
    }

    private fun unregisterSessionListener() {
        if (!sessionListenerRegistered) return
        sessionListenerRegistered = false
        try {
            mediaSessionManager?.removeOnActiveSessionsChangedListener(sessionListener)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Cannot remove the active sessions listener", e)
        }
    }

    private fun registerPlaybackCallback() {
        val manager = audioManager ?: return
        try {
            manager.registerAudioPlaybackCallback(playbackCallback, mainHandler)
            playbackCallbackRegistered = true
        } catch (e: RuntimeException) {
            Log.w(TAG, "Cannot register the audio playback callback", e)
        }
    }

    private fun unregisterPlaybackCallback() {
        if (!playbackCallbackRegistered) return
        playbackCallbackRegistered = false
        try {
            audioManager?.unregisterAudioPlaybackCallback(playbackCallback)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Cannot unregister the audio playback callback", e)
        }
    }

    /**
     * Legacy in-app broadcasts ("titlesReceiver" / "removeReceiver"). The receiver is NOT exported
     * anymore, so only this app (and the system UID) can reach it. MusicService uses [FytPlayerBus].
     */
    private fun registerCompatReceiver() {
        val filter = IntentFilter().apply {
            addAction(MusicService.TITLES_RECEIVER)
            addAction(MusicService.REMOVE_RECEIVER)
        }
        try {
            ContextCompat.registerReceiver(this, compatReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            compatReceiverRegistered = true
        } catch (e: RuntimeException) {
            Log.e(TAG, "Cannot register the compat receiver", e)
        }
    }

    private fun unregisterCompatReceiver() {
        if (!compatReceiverRegistered) return
        compatReceiverRegistered = false
        try {
            unregisterReceiver(compatReceiver)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Compat receiver was not registered", e)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Media sessions
    // ---------------------------------------------------------------------------------------------

    /**
     * Re-reads the active sessions and switches to the one that is playing. Replaces the old 10 ms
     * polling loop: it is triggered by [AudioManager.AudioPlaybackCallback] and a slow watchdog.
     */
    fun checkActiveSessions() {
        if (!connected) return
        val controllers = try {
            mediaSessionManager?.getActiveSessions(listenerComponent)
        } catch (e: RuntimeException) { // SecurityException while access is being revoked
            Log.w(TAG, "getActiveSessions failed", e)
            null
        }
        onSessionsChanged(controllers)
    }

    private fun onSessionsChanged(controllers: List<MediaController>?) {
        if (!connected || controllers.isNullOrEmpty()) return
        mediaController?.let { if (isIgnoredSession(it)) detachController() }
        val candidate = pickController(controllers) ?: return
        val current = mediaController
        if (current != null && current.sessionToken == candidate.sessionToken) return

        detachController()
        if (!arbiter.fytPlaying) hideTitle()
        attachController(candidate)
    }

    private fun pickController(controllers: List<MediaController>): MediaController? {
        val candidates = controllers.filterNot(::isIgnoredSession)
        return candidates.firstOrNull { playbackStateOf(it)?.state == PlaybackState.STATE_PLAYING }
            ?: candidates.firstOrNull()
    }

    /**
     * On the FYT 7870 com.syu.media's session has a play state but no metadata (it only takes media
     * buttons); its track comes through Stock7870Source. Taken as the controller, its "playing"
     * would make the controller the source on screen with nothing to show.
     */
    private fun isIgnoredSession(controller: MediaController): Boolean =
        is7870 && controller.packageName == SyuMediaProtocol.PACKAGE

    /**
     * A launcher's relay on the FYT 7870 is a copy of what Stock7870Source reads directly (the
     * unit has no com.syu.music), so it is left out there.
     */
    private fun ignoresRelay(): Boolean {
        if (!is7870) return false
        if (!relayIgnoredLogged) {
            relayIgnoredLogged = true
            Log.i(TAG, "FYT 7870: a launcher's titlesReceiver relay is ignored, the stock sources are read directly")
        }
        return true
    }

    private fun attachController(controller: MediaController) {
        mediaController = controller
        meta = null
        currentState = null
        songPrev = null // make sure the new player is displayed
        val callback = ControllerCallback(WeakReference(this), controller.sessionToken)
        controllerCallback = callback
        try {
            controller.registerCallback(callback, mainHandler)
        } catch (e: RuntimeException) {
            Log.w(TAG, "registerCallback failed for ${controller.packageName}", e)
        }
        metadataOf(controller)?.let { onControllerMetadataChanged(it) }
        playbackStateOf(controller)?.let { onControllerPlaybackStateChanged(it) }
    }

    private fun detachController() {
        val controller = mediaController
        val callback = controllerCallback
        if (controller != null && callback != null) {
            try {
                controller.unregisterCallback(callback)
            } catch (e: RuntimeException) {
                Log.w(TAG, "unregisterCallback failed", e)
            }
        }
        mediaController = null
        controllerCallback = null
        meta = null
        currentState = null
        cancelTransitionalHide()
    }

    private fun isCurrent(token: MediaSession.Token): Boolean =
        connected && mediaController?.sessionToken == token

    private fun onControllerSessionDestroyed() {
        perform(arbiter.onControllerStopped())
        detachController()
        checkActiveSessions() // attach the next session, if there is one
    }

    private fun onControllerMetadataChanged(metadata: MediaMetadata?) {
        Helpers.counter = 0
        meta = metadata
        set()
        // Many players send the title first and the picture a moment later: the widgets get it too.
        if (source == SOURCE_CONTROLLER && metadata?.art() != null) buildControllerContent()?.let(::refreshCover)
    }

    private fun onControllerPlaybackStateChanged(state: PlaybackState?) {
        val newState = state?.state
        currentState = newState
        when (PlaybackStates.classify(newState)) {
            // ERROR and NONE included: a stream that lost its connection kept its title.
            PlaybackStates.Kind.STOPPED -> {
                cancelTransitionalHide()
                takeControllerTitleOff(newState ?: PlaybackState.STATE_NONE)
            }

            PlaybackStates.Kind.TRANSITIONAL -> scheduleTransitionalHide()

            PlaybackStates.Kind.PLAYING -> {
                cancelTransitionalHide()
                set()
                updateWidgetPlayState(this, true)
            }

            PlaybackStates.Kind.UNKNOWN -> Unit
        }
    }

    /** The session does not play ([state]): its title goes, unless the FYT player has the screen. */
    private fun takeControllerTitleOff(state: Int) {
        prevState = state
        Helpers.counter = 0
        perform(arbiter.onControllerStopped())
    }

    /**
     * Buffering, connecting, skipping or seeking: players go through these between two tracks
     * (Spotify buffers at every track change), and the title used to go and come back each time.
     * It now goes only if the session has not played again within [TRANSITIONAL_HIDE_MS]; the
     * clock starts with the first of these states. While it runs prevState is left alone, so the
     * title is not put on screen again when the session plays on.
     */
    private fun scheduleTransitionalHide() {
        if (transitionalHideJob?.isActive == true) return
        val scope = scope ?: return
        transitionalHideJob = scope.launch {
            delay(TRANSITIONAL_HIDE_MS)
            transitionalHideJob = null
            val state = currentState
            if (PlaybackStates.classify(state) == PlaybackStates.Kind.TRANSITIONAL && state != null) {
                takeControllerTitleOff(state)
            }
        }
    }

    private fun cancelTransitionalHide() {
        transitionalHideJob?.cancel()
        transitionalHideJob = null
    }

    /** Decides whether the playing media session track has to be (re)displayed. */
    private fun set() {
        when (currentState) {
            PlaybackState.STATE_PAUSED, PlaybackState.STATE_STOPPED -> Helpers.counter = 0

            PlaybackState.STATE_PLAYING -> {
                val metadata = meta
                // Live streams report duration 0 (YouTube live would re-add the view every second).
                val duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
                // Keep the previous title if the new metadata has none (prevents flickering).
                metadata.titleOrNull()?.let { songCur = it }

                // After any state that took the title off (paused, stopped, error, buffering).
                val changed = songCur != songPrev || prevState != PlaybackState.STATE_PLAYING
                if (!changed) return

                songPrev = songCur
                prevState = PlaybackState.STATE_PLAYING
                if (duration != 0L) {
                    setStatus(MEDIA_SOURCE_CONTROLLER)
                } else if (Helpers.counter == 0) { // live: only once until metadata / state changes
                    Helpers.counter++
                    curMinutes = 0
                    setStatus(MEDIA_SOURCE_CONTROLLER)
                } else {
                    hideTitle()
                }
            }
        }
    }

    private fun startSessionWatchdog(scope: CoroutineScope) {
        scope.launch {
            while (isActive) {
                val musicActive = audioManager?.isMusicActive == true
                // Players that start while another session is paused do not always trigger
                // onActiveSessionsChanged; the FYT player sometimes makes us lose the session.
                // Starts are mostly seen by the audio playback callback (scheduleSessionCheck);
                // this only catches what it misses, so every 2 s is enough while music plays (it
                // was 700 ms, about 1.4 session lists a second for as long as the FYT player played).
                if (musicActive && !PhoneListener.CALLING && (overlayView == null || arbiter.fytPlaying)) {
                    checkActiveSessions()
                }
                delay(if (musicActive) WATCHDOG_ACTIVE_MS else WATCHDOG_IDLE_MS)
            }
        }
    }

    /** Android's audio changed: a player started, paused or stopped. */
    private fun onAudioPlaybackChanged() {
        scheduleSessionCheck()
        scheduleSilenceCheck()
    }

    /**
     * com.syu.music may stop without the titles hearing "stopped" (Back in it, see
     * [SyuMusicSilence]): after an audio change, and whenever its title is put on screen, its track
     * is taken as stopped once no sound is heard and it has not reported "playing" since.
     */
    private fun scheduleSilenceCheck() {
        val scope = scope ?: return
        silenceCheckJob?.cancel()
        if (!arbiter.fytPlaying) {
            silenceCheckJob = null
            return
        }
        val changedAt = SystemClock.elapsedRealtime()
        silenceCheckJob = scope.launch {
            repeat(SILENCE_CHECKS) {
                delay(SILENCE_CHECK_MS)
                val last = FytPlayerBus.last.value
                val musicActive = audioManager?.isMusicActive == true
                when (SyuMusicSilence.check(last, arbiter.fytPlaying, changedAt, musicActive)) {
                    SyuMusicSilence.Verdict.WAIT -> Unit
                    SyuMusicSilence.Verdict.STOPPED -> {
                        Log.i(TAG, "com.syu.music fell silent without saying it stopped: '${last?.title}' removed")
                        FytPlayerBus.publishRemove(SyuMusicSilence.ORIGINS)
                        return@launch
                    }
                    else -> return@launch
                }
            }
        }
    }

    private fun scheduleSessionCheck() {
        val scope = scope ?: return
        if (PhoneListener.CALLING) return
        sessionCheckJob?.cancel()
        sessionCheckJob = scope.launch {
            delay(SESSION_CHECK_DEBOUNCE_MS)
            checkActiveSessions()
            delay(SESSION_RECHECK_MS) // players often update their session after starting audio
            checkActiveSessions()
        }
    }

    // ---------------------------------------------------------------------------------------------
    // FYT player
    // ---------------------------------------------------------------------------------------------

    private fun onFytEvent(event: FytPlayerBus.Event) {
        if (!connected) return
        when (event) {
            is FytPlayerBus.Event.Data -> onFytData(event.track)
            FytPlayerBus.Event.Remove -> onFytRemove()
            FytPlayerBus.Event.Cover -> if (source == SOURCE_FYT) lastContent?.let(::refreshCover)
        }
    }

    private fun onFytData(track: FytTrack) {
        // A stock source read directly always sends its title; without one there is nothing to show, and
        // the state must not change for it (com.syu.music's updates are checked by their path).
        if (track.origin.isDirectStock && StockText.validTag(track.title) == null) return
        arbiter.onFytUpdate(track.playing)
        fytCurMinutes = track.positionMs
        if (track.path.isBlank()) {
            // "Not playing" without a track (a player that closed) still means nothing plays.
            if (!track.playing) hideStoppedFyt()
            return
        }
        val scope = scope ?: return

        val generation = ++fytGeneration
        fytResolveJob?.cancel()
        fytResolveJob = scope.launch {
            val info = withContext(Dispatchers.IO) { resolveFytInfo(track) }
            if (generation != fytGeneration) return@launch
            if (info != null) {
                applyFytUpdate(info)
            } else if (!track.playing) {
                hideStoppedFyt() // its file is gone, but it does not play either
            }
        }
    }

    /** The FYT player does not play and its update cannot be resolved: the title on screen goes. */
    private fun hideStoppedFyt() {
        perform(arbiter.onFytUnresolvedStop(controllerPlaying = currentState == PlaybackState.STATE_PLAYING))
        giveWayToSession()
    }

    private fun applyFytUpdate(info: FytInfo) {
        fytInfo = info
        fytTotalMinutes = info.durationMs
        // The title on screen is this track's (a new track has to be applied again).
        val sameTrack = song == info.title || song == info.fileName
        val otherArtist = sameTrack && source == SOURCE_FYT && artist != fytArtist(info)
        perform(arbiter.onFytResolved(sameTrack, info.origin.isDirectStock, currentState, otherArtist))
        if (!arbiter.fytPlaying) giveWayToSession()
    }

    private fun onFytRemove() {
        perform(arbiter.onFytRemove(controllerPlaying = currentState == PlaybackState.STATE_PLAYING))
        giveWayToSession()
    }

    /**
     * The FYT player stopped while a session plays (the radio was left for another app, say). The
     * arbiter leaves the screen alone then, and it is still the FYT player's: the session's title
     * takes it.
     */
    private fun giveWayToSession() {
        if (!connected || source != SOURCE_FYT || currentState != PlaybackState.STATE_PLAYING) return
        if (buildControllerContent() == null) {
            hideTitle()
            return
        }
        setStatus(MEDIA_SOURCE_CONTROLLER)
        updateWidgetPlayState(this, true)
    }

    /** Carries out [TitleArbiter]'s decisions, in their order. */
    private fun perform(actions: List<TitleArbiter.Action>) {
        for (action in actions) {
            when (action) {
                TitleArbiter.Action.PAUSE_OTHER -> pauseOtherPlayer()
                TitleArbiter.Action.HIDE -> hideTitle()
                TitleArbiter.Action.SHOW_FYT -> setStatus(MEDIA_SOURCE_FYT)
                TitleArbiter.Action.WIDGET_PLAYING -> updateWidgetPlayState(this, true)
                TitleArbiter.Action.WIDGET_PAUSED -> updateWidgetPlayState(this, false)
                // Shown again from an old update (after a reconnect, say), com.syu.music may long
                // have stopped: its sound tells (SyuMusicSilence).
                TitleArbiter.Action.CHECK_SILENCE -> scheduleSilenceCheck()
            }
        }
    }

    private fun pauseOtherPlayer() {
        val controller = mediaController ?: return
        if (currentState != PlaybackState.STATE_PLAYING) return
        // com.syu.media's session only takes media buttons and has no metadata; it is never the
        // "other" player.
        if (controller.packageName == FYT_PACKAGE || controller.packageName == SyuMediaProtocol.PACKAGE) return
        try {
            controller.transportControls.pause()
        } catch (e: RuntimeException) {
            Log.w(TAG, "Cannot pause ${controller.packageName}", e)
        }
    }

    private fun blockFytTemporarily() {
        arbiter.blockFyt()
        fytAllowedJob?.cancel()
        val scope = scope
        if (scope == null) {
            arbiter.allowFyt()
            return
        }
        fytAllowedJob = scope.launch {
            delay(FYT_BLOCK_AFTER_CONTROLLER_MS)
            arbiter.allowFyt()
        }
    }

    /**
     * Runs on [Dispatchers.IO]. Returns null when the file does not exist (same as before), except
     * for the stock sources read directly, see [resolveStockInfo].
     */
    private fun resolveFytInfo(track: FytTrack): FytInfo? {
        if (track.origin.isDirectStock) return resolveStockInfo(track)
        val file = File(track.path)
        if (!file.isFile) return null

        val lastModified = file.lastModified()
        val length = file.length()
        val cached = fytMetadataCache
        val metadata = if (cached != null && cached.path == track.path &&
            cached.lastModified == lastModified && cached.length == length
        ) {
            cached
        } else {
            readFytMetadata(file, lastModified, length).also(::keepMetadata)
        }

        val fileName = file.nameWithoutExtension.ifBlank { file.name }
        return FytInfo(
            path = track.path,
            // Title fallback: tags -> title reported by the player -> file name. Before, a file
            // without a title tag was never displayed.
            title = metadata.title.validTag() ?: track.title.validTag() ?: fileName,
            artist = metadata.artist.validTag() ?: track.artist.validTag() ?: "",
            album = metadata.album.validTag() ?: track.album.validTag() ?: "",
            fileName = fileName,
            durationMs = metadata.durationMs.takeIf { it > 0 } ?: track.durationMs,
            picture = metadata.picture,
            unread = metadata.unread,
            origin = track.origin,
            localFile = true,
        )
    }

    /** A file that could not be opened is not remembered as one without tags. */
    private fun keepMetadata(metadata: FytMetadata) {
        if (!metadata.unread) fytMetadataCache = metadata
    }

    /**
     * A track of a stock source read directly (com.syu.media, BT, radio), on [Dispatchers.IO]. Its
     * title and artist are the source's own: nothing has to be read, and the path may be a stream,
     * a key or a file this app is not allowed to read (the standard flavor has no storage access).
     * Only a readable local file is opened, for its cover. For anything that is not a local file
     * the "file name" is the title, so the "File name" setting shows the title for it.
     */
    private fun resolveStockInfo(track: FytTrack): FytInfo? {
        val title = StockText.validTag(track.title) ?: return null
        val local = StockText.isLocalFile(track.path)
        val file = if (local) File(track.path).takeIf { it.isFile && it.canRead() } else null
        val metadata = file?.let { f ->
            val lastModified = f.lastModified()
            val length = f.length()
            val cached = fytMetadataCache
            if (cached != null && cached.path == track.path && cached.lastModified == lastModified &&
                cached.length == length
            ) {
                cached
            } else {
                readFytMetadata(f, lastModified, length).also(::keepMetadata)
            }
        }
        return FytInfo(
            path = track.path,
            title = title,
            artist = StockText.validTag(track.artist).orEmpty(),
            album = StockText.validTag(track.album).orEmpty(),
            fileName = StockText.fileBaseName(track.path) ?: title,
            durationMs = track.durationMs,
            picture = metadata?.picture,
            unread = metadata?.unread ?: local,
            origin = track.origin,
            localFile = local,
            radioText = track.radioText,
            icon = track.icon,
        )
    }

    private fun readFytMetadata(file: File, lastModified: Long, length: Long): FytMetadata {
        val retriever = MediaMetadataRetriever()
        try {
            try {
                FileInputStream(file).use { input -> retriever.setDataSource(input.fd, 0, length) }
            } catch (e: IOException) {
                retriever.setDataSource(file.absolutePath)
            } catch (e: RuntimeException) {
                retriever.setDataSource(file.absolutePath)
            }
            return FytMetadata(
                path = file.path,
                lastModified = lastModified,
                length = length,
                title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L,
                picture = retriever.embeddedPicture,
            )
        } catch (e: RuntimeException) {
            Log.w(TAG, "Cannot read metadata of ${file.path}", e)
            return FytMetadata(file.path, lastModified, length, null, null, null, 0L, null, unread = true)
        } finally {
            try {
                retriever.release()
            } catch (e: Exception) {
                Log.w(TAG, "MediaMetadataRetriever.release failed", e)
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Status (overlay + widget)
    // ---------------------------------------------------------------------------------------------

    private fun setDefaultStatus(delayMs: Long = DEFAULT_STATUS_DELAY_MS) {
        if (!connected) return
        val scope = scope ?: return
        defaultStatusJob?.cancel()
        defaultStatusJob = scope.launch {
            delay(delayMs)
            val controller = mediaController
            val controllerPlaying = controller != null &&
                playbackStateOf(controller)?.state == PlaybackState.STATE_PLAYING
            if (controller != null && controllerPlaying) {
                val metadata = metadataOf(controller)
                if (metadata != null) {
                    meta = metadata
                    currentState = PlaybackState.STATE_PLAYING
                    setStatus(MEDIA_SOURCE_CONTROLLER)
                }
            } else {
                // The last FYT state is only restored when no media session is playing. It can be
                // stale (e.g. the FYT player was killed while playing and never sent "stopped");
                // replaying it would pause the player that actually plays and keep the FYT state stuck.
                // Live FYT updates still take priority through onFytData().
                val lastFyt = FytPlayerBus.last.value
                if (lastFyt != null && lastFyt.playing) {
                    arbiter.forgetShown()
                    onFytData(lastFyt)
                }
            }
        }
    }

    /**
     * Shows the current track of the given source ([MEDIA_SOURCE_FYT], [MEDIA_SOURCE_CONTROLLER] or
     * [MEDIA_SOURCE_ANY]). Non-blocking: the overlay is added immediately, the cover for the widget
     * is loaded in the background.
     */
    fun setStatus(mediaSource: Int) {
        if (!connected) return
        if (mediaSource == MEDIA_SOURCE_CONTROLLER) arbiter.onControllerShown()
        val content = when {
            arbiter.fytPlaying && arbiter.fytAllowed &&
                (mediaSource == MEDIA_SOURCE_ANY || mediaSource == MEDIA_SOURCE_FYT) ->
                buildFytContent()

            !arbiter.fytPlaying && (mediaSource == MEDIA_SOURCE_ANY || mediaSource == MEDIA_SOURCE_CONTROLLER) ->
                buildControllerContent()

            else -> null
        } ?: return // nothing valid to show (previously stale text was displayed)
        applyContent(content)
    }

    private fun buildFytContent(): StatusContent? {
        val info = fytInfo ?: return null
        return StatusContent(
            source = SOURCE_FYT,
            // Excluded apps and the last player go by this package: com.syu.media on the 7870, the
            // radio app for the radio of the other units.
            packageName = when {
                !info.origin.isDirectStock -> FYT_PACKAGE
                is7870 -> SyuMediaProtocol.PACKAGE
                else -> StockRadioSource.PACKAGE
            },
            song = if (showsFileName(info)) info.fileName else info.title,
            artist = fytArtist(info),
            totalMs = info.durationMs.takeIf { it > 0 } ?: fytTotalMinutes,
            positionMs = fytCurMinutes,
            roundCover = true,
            loadCover = { loadFytCover(info) },
            coverMayFollow = info.unread,
            // The radio is one piece: its station, and what the station says is on air.
            caption = if (info.origin == FytOrigin.RADIO) {
                { RadioCaption.text(info.title, info.radioText, RadioSettings.placeIfBeside(prefs)) }
            } else {
                null
            },
        )
    }

    /** The file name only exists for a local file (a stream or a station has none). */
    private fun showsFileName(info: FytInfo): Boolean = prefs.getInt("fytData", 1) == 2 && info.localFile

    private fun fytArtist(info: FytInfo): String = when {
        showsFileName(info) -> ""
        info.artist.isBlank() || info.artist == "Unknown" -> info.album
        else -> info.artist
    }

    private fun buildControllerContent(): StatusContent? {
        val controller = mediaController ?: return null
        val metadata = meta ?: metadataOf(controller) ?: return null
        val title = metadata.titleOrNull() ?: return null
        val artistText = ARTIST_KEYS.firstNotNullOfOrNull { key -> metadata.getString(key)?.trim()?.ifEmpty { null } }
            ?: ""
        val total = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION)
        val position = if (total == 0L) 0L else playbackStateOf(controller)?.position ?: 0L
        val packageName = controller.packageName
        return StatusContent(
            source = SOURCE_CONTROLLER,
            packageName = packageName,
            song = title,
            artist = artistText,
            totalMs = total,
            positionMs = position,
            roundCover = false,
            loadCover = { loadControllerCover(metadata, packageName) },
        )
    }

    private fun applyContent(content: StatusContent) {
        song = content.song
        artist = content.artist
        source = content.source
        totalMinutes = content.totalMs
        curMinutes = content.positionMs
        shouldExclude = isExcludedPackage(content.packageName)
        if (content.source == SOURCE_CONTROLLER) {
            activeControllerPackage = content.packageName
            blockFytTemporarily() // a late FYT update must not override the player that just started
        }
        rememberLastController(content.packageName)
        lastContent = content

        val displayTitles = prefs.getBoolean("titles_box", true)
        if (displayTitles && !shouldExclude && content.song.isNotBlank()) {
            showOverlay(content)
        } else {
            hideTitle()
        }

        excludeForWidget = prefs.getBoolean("exclude_box", true) && shouldExclude
        if (!excludeForWidget && content.song.isNotBlank() &&
            (content.song != lastWidgetSong || content.artist != lastWidgetArtist)
        ) {
            lastWidgetSong = content.song
            lastWidgetArtist = content.artist
            updateWidgetAsync(content)
        }
    }

    private fun updateWidgetAsync(content: StatusContent) {
        val scope = scope ?: return
        val appContext = applicationContext
        coverRefreshJob?.cancel()
        coverJob?.cancel()
        coverJob = scope.launch {
            val cover = loadWidgetCover(content)
            val orDefault = cover ?: withContext(Dispatchers.IO) { defaultCover }
            updateWidgetFromService(appContext, content.song, content.artist, orDefault)
            if (cover == null && content.coverMayFollow) refreshCover(content, COVER_RETRY_MS)
        }
    }

    /**
     * The picture of [content], a track the widgets already show, is there now or may be: it is
     * loaded and replaces the one shown. Without one nothing changes.
     */
    private fun refreshCover(content: StatusContent) = refreshCover(content, COVER_REFRESH_DELAY_MS)

    private fun refreshCover(content: StatusContent, delayMs: Long) {
        val scope = scope ?: return
        if (excludeForWidget || content.song != lastWidgetSong || content.artist != lastWidgetArtist) return
        val appContext = applicationContext
        val first = coverJob
        coverRefreshJob?.cancel()
        coverRefreshJob = scope.launch {
            delay(delayMs)
            first?.join() // the track itself is on its way to the widgets
            val cover = loadWidgetCover(content) ?: return@launch
            updateWidgetCover(appContext, content.song, content.artist, cover)
        }
    }

    private suspend fun loadWidgetCover(content: StatusContent): Bitmap? = withContext(Dispatchers.IO) {
        try {
            content.loadCover()?.let { if (content.roundCover) roundCorners(it) else it }
        } catch (e: Exception) {
            Log.w(TAG, "Cover loading failed", e)
            null
        }
    }

    /** Shows [content] with the current settings (no-op if exactly this is already on screen). */
    private fun showOverlay(content: StatusContent) {
        val style = OverlayStyle.read(this, prefs)
        if (!addOverlay(style, buildDisplayText(content, style.displayArtist))) return
        displayedContent = content
        // A real title always replaces the settings preview (e.g. a track change during it).
        previewShowing = false
        previewJob?.cancel()
        previewJob = null
    }

    /**
     * Applies changed appearance settings immediately. The title on screen is re-created with them;
     * when nothing is shown, a preview wider than the caption (so it scrolls) appears for
     * [PREVIEW_DURATION_MS]. Changing settings again restarts the preview.
     */
    private fun onAppearanceChanged() {
        if (!connected) return
        val content = displayedContent
        if (content != null && overlayView != null) {
            showOverlay(content)
        } else {
            showPreview()
        }
    }

    private fun onPlacementEditorClosed() {
        overlayView?.visibility = View.VISIBLE // stays when the place is the same
        onAppearanceChanged()
    }

    private fun showPreview() {
        val scope = scope ?: return
        if (!prefs.getBoolean("titles_box", true)) return // titles are switched off: nothing to preview
        val style = OverlayStyle.read(this, prefs)
        if (!addOverlay(style, previewText(style))) return
        displayedContent = null
        previewShowing = true
        previewJob?.cancel() // still running if the preview on screen was identical (restart the timer)
        previewJob = scope.launch {
            delay(PREVIEW_DURATION_MS)
            previewJob = null
            if (previewShowing) removeWindowView()
        }
    }

    /** Sample text repeated until it is at least [PREVIEW_MIN_WIDTH_FACTOR] x the caption width. */
    private fun previewText(style: OverlayStyle): String {
        val unit = getString(R.string.overlay_preview_text) + PREVIEW_SEPARATOR
        val unitWidth = MarqueeDrawView.measureText(this, unit, style.size.toFloat(), style.typeface, style.font?.typeface)
        val repeats = if (unitWidth > 0f) ceil(style.box.width * PREVIEW_MIN_WIDTH_FACTOR / unitWidth).toInt() else 1
        return unit.repeat(repeats.coerceIn(1, 50)).removeSuffix(PREVIEW_SEPARATOR)
    }

    /**
     * The context for the title's window and its view. Android 12 and later want one made for the
     * type of the window: the app's own knows nothing of the display area the window lies in
     * (StrictMode, IncorrectContextUseViolation). It is kept, as the system gives an app only a
     * limited number of them.
     */
    private fun windowContext(): Context {
        val type = overlayType
        windowContext?.let { (madeFor, context) -> if (madeFor == type) return context }
        val display = getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
        val context = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && display != null) {
            try {
                applicationContext.createWindowContext(display, type, null)
            } catch (e: RuntimeException) {
                Log.w(TAG, "No window context, the app's own is used", e)
                applicationContext
            }
        } else {
            applicationContext
        }
        windowContext = type to context
        return context
    }

    private fun windowManager(): WindowManager = windowContext().getSystemService(WindowManager::class.java)

    /**
     * Puts [text] with [style] on screen, replacing whatever overlay is shown.
     * @return true if exactly this is on screen afterwards
     */
    private fun addOverlay(style: OverlayStyle, text: String): Boolean {
        val pixelFormat = if (Color.alpha(style.bgColor) == 0) PixelFormat.RGBA_8888 else PixelFormat.OPAQUE
        val box = style.box
        val params = WindowManager.LayoutParams(box.width, box.height, overlayType, OVERLAY_FLAGS, pixelFormat).apply {
            gravity = Gravity.TOP or Gravity.LEFT // the box counts from the left in every language
            x = box.left
            y = box.top
            title = "DisplayMediaTitles"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (style.isFree && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0 // counted from the display's corner, not from inside a side bar
            }
        }
        Privileges.applyOverlayTouchMode(this, params, privileged)

        val spec = OverlaySpec(
            text, box, style.isFree, overlayType, style.textColor, style.bgColor, style.matchBackground,
            style.size, style.typeface, style.outlined, style.font?.path, style.ttfOffset, params.alpha
        )
        val shown = overlayView
        val shownSpec = overlaySpec
        if (shown != null && spec == shownSpec) return true // exactly this is already on screen
        if (shown is MarqueeDrawView && shownSpec != null && spec.copy(text = shownSpec.text) == shownSpec) {
            // Only the text changed (another track): the window stays, no remove/add and no flicker.
            shown.setText(text)
            overlaySpec = spec
            return true
        }
        removeWindowView()

        val view = MarqueeDrawView(windowContext()).apply {
            setText(text)
            style.applyTo(this)
            enableScroll(true)
            background = null
            alpha = 1f
            visibility = if (placementEditorOpen) View.INVISIBLE else View.VISIBLE
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
        }

        return try {
            windowManager().addView(view, params)
            overlayView = view
            overlayParams = params
            overlaySpec = spec
            // Standard flavor with "Use Shizuku / root": the touch opacity limit goes to 1.
            OverlayAlpha.onWindowShown(this)
            if (style.matchBackground) matchBackground(view, style)
            true
        } catch (e: WindowManager.BadTokenException) {
            Log.e(TAG, "Overlay rejected (missing overlay permission?)", e)
            false
        } catch (e: RuntimeException) { // SecurityException, IllegalStateException
            Log.e(TAG, "Cannot add the overlay", e)
            false
        }
    }

    /** Gives the text of [view] a colour that can be read on what lies under it, now and later. */
    private fun matchBackground(view: MarqueeDrawView, style: OverlayStyle) {
        if (Color.alpha(style.bgColor) == 0) {
            backgroundColors.start(view, style.textColor)
        } else { // the caption's own background never changes
            view.setSliceColors(TextContrast.choose(intArrayOf(style.bgColor), null, style.textColor))
        }
    }

    private fun buildDisplayText(content: StatusContent, displayArtist: Boolean): String {
        content.caption?.let { return it() + getString(R.string.space) }
        val artistText = content.artist
        val withArtist = displayArtist &&
            artistText.isNotBlank() &&
            artistText != "Unknown" &&
            content.packageName !in YOUTUBE_PACKAGES &&
            !content.song.contains(artistText)
        val base = if (withArtist) {
            getString(R.string.artist_and_song_str, artistText, content.song)
        } else {
            getString(R.string.song_str, content.song)
        }
        return base + getString(R.string.space)
    }

    /**
     * The touch opacity limit changed (OverlayAlpha): the standard flavor's window is as opaque as
     * it allows. Touches pass through it either way.
     */
    private fun onObscuringLimitChanged(full: Boolean) {
        val view = overlayView ?: return
        val params = overlayParams ?: return
        if (privileged || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val before = params.alpha
        Privileges.applyOverlayTouchMode(this, params, privileged)
        if (params.alpha == before) return
        try {
            windowManager().updateViewLayout(view, params)
            overlaySpec = overlaySpec?.copy(alpha = params.alpha) // the next title keeps this window
            Log.i(TAG, "Overlay opacity $before -> ${params.alpha}: limit ${if (full) "full" else "below 1"}")
        } catch (e: RuntimeException) {
            Log.w(TAG, "Cannot update the overlay's touch mode", e)
        }
    }

    /** Removes whatever overlay is shown, including the settings preview. */
    fun removeWindowView() {
        previewShowing = false
        previewJob?.cancel()
        previewJob = null
        displayedContent = null
        val view = overlayView ?: return
        overlayView = null
        overlayParams = null
        overlaySpec = null
        backgroundColors.stop()
        OverlayAlpha.onWindowHidden(this)
        try {
            windowManager().removeViewImmediate(view)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Overlay was not attached", e)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Cannot remove the overlay", e)
        }
    }

    /**
     * Removes the track title because of a playback state change. A settings preview stays until
     * its timer ends or a real title replaces it.
     */
    private fun hideTitle() {
        if (previewShowing) return
        removeWindowView()
    }

    // ---------------------------------------------------------------------------------------------
    // Covers (called on Dispatchers.IO)
    // ---------------------------------------------------------------------------------------------

    private fun loadFytCover(info: FytInfo): Bitmap? {
        when (info.origin) {
            FytOrigin.RADIO -> return loadStationCover(RadioState.freqOf(info.path))
            FytOrigin.MEDIA_BT -> return Stock7870Source.btCover?.let { decodeSampled(it, COVER_MAX_PX) }
            FytOrigin.MEDIA_ONLINE -> return StockCovers.onlineIcon(this, info.icon)?.let(::drawableToBitmap)
            else -> if (!info.localFile) return null
        }
        val bytes = info.picture
            ?: (if (info.unread) readAgain(info.path) else null)
            ?: try {
                Lrc().getId3Info(info.path).dataPic
            } catch (e: Exception) {
                Log.w(TAG, "ID3 cover parsing failed for ${info.path}", e)
                null
            }
        val embedded = bytes?.takeIf { it.isNotEmpty() }?.let { decodeSampled(it, COVER_MAX_PX) }
        return embedded ?: loadFolderCover(info.path)
    }

    /** The picture in the tags of a file that could not be opened the first time. */
    private fun readAgain(path: String): ByteArray? {
        val file = File(path).takeIf { it.isFile && it.canRead() } ?: return null
        return readFytMetadata(file, file.lastModified(), file.length()).also(::keepMetadata).picture
    }

    private fun loadStationCover(freq: Int): Bitmap? =
        StockCovers.stationLogo(this, freq, is7870)?.let { decodeSampled(it, COVER_MAX_PX) }
            ?: if (is7870) StockCovers.stationFallback(this, freq)?.let(::drawableToBitmap) else null

    /** Folder of the last [loadFolderCover], its modification time and the picture chosen (IO). */
    @Volatile private var folderCoverCache: Triple<String, Long, File?>? = null

    /**
     * The folder's picture ([FolderCover]) for a local file without a cover of its own, on
     * [Dispatchers.IO]. The choice is kept per folder until the folder changes.
     */
    private fun loadFolderCover(path: String): Bitmap? {
        if (!StockText.isLocalFile(path)) return null
        val dir = File(path).parentFile ?: return null
        val modified = dir.lastModified()
        val cached = folderCoverCache
        val picture = if (cached != null && cached.first == dir.path && cached.second == modified) {
            cached.third
        } else {
            val names = dir.list()?.toList().orEmpty()
            FolderCover.pick(names)?.let { File(dir, it) }.also {
                folderCoverCache = Triple(dir.path, modified, it)
            }
        }
        val file = picture?.takeIf { it.isFile && it.canRead() && it.length() in 1..FolderCover.MAX_BYTES }
            ?: return null
        return try {
            decodeSampled(file.readBytes(), COVER_MAX_PX)
        } catch (e: IOException) {
            Log.w(TAG, "Cannot read the folder picture ${file.path}", e)
            null
        }
    }

    private fun loadControllerCover(metadata: MediaMetadata, packageName: String): Bitmap? {
        val art = metadata.art()
        if (art != null) return scaleDown(art, COVER_MAX_PX)
        return loadAppIcon(packageName)
    }

    private fun loadAppIcon(packageName: String): Bitmap? {
        if (packageName.isBlank()) return null
        val pm = packageManager
        return try {
            @Suppress("DEPRECATION") // the ApplicationInfoFlags overload needs API 33
            val appInfo = pm.getApplicationInfo(packageName, 0)
            var icon: Drawable? = null
            if (appInfo.icon != 0) {
                try {
                    val appResources = pm.getResourcesForApplication(appInfo)
                    for (density in intArrayOf(640, 480, 320, 240, 160)) { // xxxhdpi .. mdpi
                        icon = try {
                            appResources.getDrawableForDensity(appInfo.icon, density, null)
                        } catch (e: Resources.NotFoundException) {
                            null
                        }
                        if (icon != null) break
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "No high resolution icon for $packageName", e)
                }
            }
            drawableToBitmap(icon ?: pm.getApplicationIcon(appInfo))
        } catch (e: PackageManager.NameNotFoundException) {
            null
        }
    }

    private fun createDefaultCover(): Bitmap {
        val drawable = ContextCompat.getDrawable(this, R.drawable.music_album_def)
        return drawable?.let { drawableToBitmap(it) }
            ?: Bitmap.createBitmap(FALLBACK_ICON_PX, FALLBACK_ICON_PX, Bitmap.Config.ARGB_8888)
    }

    private fun drawableToBitmap(drawable: Drawable): Bitmap {
        if (drawable is BitmapDrawable) {
            drawable.bitmap?.let { return scaleDown(it, COVER_MAX_PX) }
        }
        // Intrinsic size is -1 for color drawables and some adaptive icons.
        val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: FALLBACK_ICON_PX
        val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: FALLBACK_ICON_PX
        val scale = min(1f, COVER_MAX_PX.toFloat() / max(width, height))
        val w = (width * scale).roundToInt().coerceAtLeast(1)
        val h = (height * scale).roundToInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, w, h)
        drawable.draw(canvas)
        return bitmap
    }

    private fun decodeSampled(bytes: ByteArray, maxPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        return scaleDown(decoded, maxPx)
    }

    /** Returns a software bitmap whose longer side is at most [maxPx]. */
    private fun scaleDown(source: Bitmap, maxPx: Int): Bitmap {
        val software = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            source.config == Bitmap.Config.HARDWARE
        ) {
            source.copy(Bitmap.Config.ARGB_8888, false) ?: return source
        } else {
            source
        }
        val longest = max(software.width, software.height)
        if (longest <= maxPx) return software
        val scale = maxPx.toFloat() / longest
        return Bitmap.createScaledBitmap(
            software,
            (software.width * scale).roundToInt().coerceAtLeast(1),
            (software.height * scale).roundToInt().coerceAtLeast(1),
            true
        )
    }

    private fun roundCorners(bitmap: Bitmap): Bitmap = try {
        val width = bitmap.width
        val height = bitmap.height
        val radius = min(width, height) * COVER_CORNER_RATIO
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { color = Color.BLACK }
        val rect = Rect(0, 0, width, height)
        canvas.drawRoundRect(RectF(rect), radius, radius, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(bitmap, rect, rect, paint)
        output
    } catch (e: RuntimeException) {
        bitmap
    }

    // ---------------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------------

    private fun metadataOf(controller: MediaController): MediaMetadata? = try {
        controller.metadata
    } catch (e: RuntimeException) {
        Log.w(TAG, "Cannot read metadata of ${controller.packageName}", e)
        null
    }

    private fun playbackStateOf(controller: MediaController): PlaybackState? = try {
        controller.playbackState
    } catch (e: RuntimeException) { // IllegalArgumentException when a custom action fails to unparcel
        Log.w(TAG, "Cannot read playback state of ${controller.packageName}", e)
        null
    }

    private fun isExcludedPackage(packageName: String): Boolean = packageName in AppPrefs.excludedPackages(this)

    private fun rememberLastController(packageName: String) {
        if (packageName.isBlank() || packageName == lastSavedController) return
        lastSavedController = packageName
        prefs.edit { putString("lastMediaController", packageName) }
    }

    private fun trimCacheOnce() {
        if (cacheTrimmed) return
        cacheTrimmed = true
        // Previously the whole cache was deleted on every status change (on the main thread).
        val app = applicationContext
        AppScope.launch(Dispatchers.IO) {
            // Asking for the folders already looks at the disk.
            val dirs = listOfNotNull(app.cacheDir, app.externalCacheDir)
            dirs.forEach { dir -> dir.listFiles()?.forEach { it.deleteRecursively() } }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Types
    // ---------------------------------------------------------------------------------------------

    private class StatusContent(
        val source: String,
        val packageName: String,
        val song: String,
        val artist: String,
        val totalMs: Long,
        val positionMs: Long,
        val roundCover: Boolean,
        /** Called on a worker. */
        val loadCover: () -> Bitmap?,
        /** The picture could not be read: it is looked for once more. */
        val coverMayFollow: Boolean = false,
        /** The title on the screen where it is more than title and artist; the settings decide when it is shown. */
        val caption: (() -> String)? = null,
    )

    private class FytMetadata(
        val path: String,
        val lastModified: Long,
        val length: Long,
        val title: String?,
        val artist: String?,
        val album: String?,
        val durationMs: Long,
        val picture: ByteArray?,
        /** The file could not be opened. */
        val unread: Boolean = false,
    )

    private class FytInfo(
        val path: String,
        val title: String,
        val artist: String,
        val album: String,
        val fileName: String,
        val durationMs: Long,
        val picture: ByteArray?,
        /** A local file that could not be opened: its picture may be there later. */
        val unread: Boolean,
        val origin: FytOrigin,
        /** Whether [path] is a file of this device (always for com.syu.music). */
        val localFile: Boolean,
        /** The radio: what the station says is on air. */
        val radioText: String = "",
        /** Internet radio: the name of the station's picture. */
        val icon: String = "",
    )

    private data class OverlaySpec(
        val text: String,
        val box: CaptionBox,
        val isFree: Boolean,
        val type: Int,
        val textColor: Int,
        val bgColor: Int,
        val matchBackground: Boolean,
        val textSize: Int,
        val typeface: Int,
        val outlined: Boolean,
        val ttfPath: String?,
        val ttfOffset: Float,
        val alpha: Float,
    )

    /** Callbacks hold only weak references, so the system cannot leak the service through them. */
    private class ControllerCallback(
        private val ref: WeakReference<NotificationListener>,
        private val token: MediaSession.Token,
    ) : MediaController.Callback() {

        override fun onSessionDestroyed() {
            val service = ref.get() ?: return
            if (service.isCurrent(token)) service.onControllerSessionDestroyed()
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            val service = ref.get() ?: return
            if (service.isCurrent(token)) service.onControllerMetadataChanged(metadata)
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            val service = ref.get() ?: return
            if (service.isCurrent(token)) service.onControllerPlaybackStateChanged(state)
        }
    }

    private class SessionListener(
        private val ref: WeakReference<NotificationListener>,
    ) : MediaSessionManager.OnActiveSessionsChangedListener {
        override fun onActiveSessionsChanged(controllers: MutableList<MediaController>?) {
            ref.get()?.onSessionsChanged(controllers)
        }
    }

    private class PlaybackCallback(
        private val ref: WeakReference<NotificationListener>,
    ) : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            ref.get()?.onAudioPlaybackChanged()
        }
    }

    private class CompatReceiver(
        private val ref: WeakReference<NotificationListener>,
    ) : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val service = ref.get() ?: return
            if (service.ignoresRelay()) return
            when (intent.action) {
                MusicService.TITLES_RECEIVER -> {
                    val extras = intent.extras ?: return
                    FytPlayerBus.publish(
                        FytTrack(
                            playing = extras.getBoolean(MusicService.PLAY_STATE, false),
                            title = extras.getString(MusicService.TITLE).orEmpty(),
                            artist = extras.getString(MusicService.PLAY_ARTIST).orEmpty(),
                            album = extras.getString(MusicService.PLAY_ALBUM).orEmpty(),
                            path = extras.getString(MusicService.PLAY_PATH).orEmpty(),
                            durationMs = extras.getLong(MusicService.PLAY_TOTALMINUTES, 0L),
                            positionMs = extras.getLong(MusicService.PLAY_CURMINUTES, 0L),
                            origin = FytOrigin.LAUNCHER_RELAY,
                        )
                    )
                }

                MusicService.REMOVE_RECEIVER -> FytPlayerBus.publishRemove(FytOrigin.SYU_MUSIC_PLAYER)
            }
        }
    }
}

private val ARTIST_KEYS = arrayOf(
    MediaMetadata.METADATA_KEY_ARTIST,
    MediaMetadata.METADATA_KEY_ALBUM_ARTIST,
    MediaMetadata.METADATA_KEY_AUTHOR,
    MediaMetadata.METADATA_KEY_WRITER,
    MediaMetadata.METADATA_KEY_COMPOSER,
    MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,
)

/** The picture a session gives with its metadata. */
private fun MediaMetadata.art(): Bitmap? =
    getBitmap(MediaMetadata.METADATA_KEY_ART)
        ?: getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
        ?: getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)

private fun MediaMetadata?.titleOrNull(): String? {
    if (this == null) return null
    return getString(MediaMetadata.METADATA_KEY_TITLE)?.trim()?.ifEmpty { null }
        ?: getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)?.trim()?.ifEmpty { null }
}

/** Trimmed tag value, or null for empty / placeholder values. */
private fun String?.validTag(): String? {
    val value = this?.trim() ?: return null
    if (value.isEmpty() || value == "null" || value.equals("Unknown", ignoreCase = true) ||
        value.equals("<unknown>", ignoreCase = true)
    ) {
        return null
    }
    return value
}
