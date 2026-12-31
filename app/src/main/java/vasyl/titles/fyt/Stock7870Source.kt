package vasyl.titles.fyt

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import vasyl.titles.FytOrigin
import vasyl.titles.FytPlayerBus
import vasyl.titles.excludeapps.AppScope
import java.io.File

/**
 * The stock sources of the FYT 7870 as one source of FYT tracks for [FytPlayerBus]: com.syu.media's
 * music and internet radio ([SyuMediaClient]), BT audio and the radio ([MsToolkitClient]). Only
 * the source the [Stock7870Arbiter] shows reaches the bus, so the titles see one FYT source, as on
 * the 7862.
 *
 * Rules:
 * - Only what plays is shown: a source that is paused publishes "not playing" (the title goes), a
 *   source with nothing to show or whose service went away publishes a removal.
 * - No empty title ever replaces one on screen ([StockTracks]); a track without a title is the
 *   same as no track. While com.syu.media briefly reports no track (its placeholder), the last
 *   track of that player stays and only its play state follows.
 * - BT and the radio report title, artist and name in separate updates: they are published
 *   [DEBOUNCE_MS] after the first of a burst, so an old artist is not shown with a new title.
 * - The name of a station without RDS comes from [StationNames], asked while the radio is shown.
 * - With "Show the radio" off ([radioShown]) the radio has nothing to show: what was shown before
 *   it goes, as the radio is what is heard.
 * - The cover of the phone's song is a file FYT's Bluetooth app writes ([BtCoverTimes]); it is
 *   kept for the widgets ([btCover]), which hear of it through the bus.
 * - When and how often a track goes to the bus is [StockPublisher]'s.
 * - Everything runs on one thread of its own; the bus is fed on the main thread.
 * - [control] sends a widget button to the source whose track the widget shows; nothing is started
 *   without a press, and a source that is not running is not brought up.
 *
 * [start] and [stop] are called on the main thread; a new [start] after [stop] starts afresh.
 */
object Stock7870Source {

    private const val TAG = "DmtStock7870"
    private const val DEBOUNCE_MS = 300L

    @Volatile
    private var run: Run? = null

    /** "Show the radio" ([RadioSettings]); a change is applied at once. */
    @Volatile
    var radioShown = true
        set(value) {
            if (field == value) return
            field = value
            run?.reevaluate()
        }

    /** The cover of the phone's song now playing, the bytes of an image file; null for none (yet). */
    val btCover: ByteArray?
        get() = run?.btCover

    /** Starts reading the 7870's stock sources; a no-op while it runs. Main thread. */
    fun start(context: Context) {
        if (run != null) return
        run = Run(context.applicationContext).also { it.start() }
    }

    /** Stops reading them and removes what they showed. Main thread. */
    fun stop() {
        run?.stop()
        run = null
    }

    /**
     * Sends a widget button to the source of [origin]. [onResult] says whether it reached the
     * source; false when it does not run or cannot be reached (the caller opens its page then).
     * Any thread; [onResult] may come on another one.
     */
    fun control(origin: FytOrigin, action: StockAction, onResult: (Boolean) -> Unit) {
        val current = run
        if (current == null) {
            onResult(false)
            return
        }
        current.control(origin, action, onResult)
    }

    private class Run(private val app: Context) {

        private val thread = HandlerThread("FytStock").apply { start() }
        private val worker = Handler(thread.looper)
        private val main = Handler(Looper.getMainLooper())

        private val players = PlayerListener()
        private val music = SyuMediaClient(app, StockKind.MEDIA_MUSIC, SyuMediaProtocol.ACTION_MUSIC, worker, players)
        private val online = SyuMediaClient(app, StockKind.MEDIA_ONLINE, SyuMediaProtocol.ACTION_ONLINE, worker, players)
        private val ms = MsToolkitClient(
            app, worker, listOf(MsProtocol.MODULE_MAIN, MsProtocol.MODULE_RADIO, MsProtocol.MODULE_BT), MsListener(),
        )
        private val stationNames = StationNames(app, worker, Stations.of(app, is7870 = true)) { freq, name ->
            val named = radio.withKeptName(freq, name)
            if (named != radio) {
                radio = named
                if (arbiter.shown == StockKind.RADIO) publishOverlaySoon()
            } else if (arbiter.shown == StockKind.RADIO) {
                main.post { FytPlayerBus.publishCover(FytOrigin.RADIO) } // it may have a logo now
            }
        }
        private val publisher = StockPublisher(TAG, worker, FytOrigin.DIRECT_STOCK, ::evaluate)

        @Volatile
        var btCover: ByteArray? = null
            private set

        // worker thread only
        private val arbiter = Stock7870Arbiter()
        private val lastRead = HashMap<StockKind, SyuMediaRead>()
        private val lastSong = HashMap<StockKind, SyuMediaSong>()
        private var radio = RadioState()
        private var bt = BtState()
        private val btTimes = BtCoverTimes()
        private var btCoverPath = ""
        private var btSong = 0
        private var overlayPending = false
        private val overlayPublish = Runnable { overlayPending = false; evaluate() }

        fun start() {
            Log.i(TAG, "reading the FYT 7870's stock sources")
            music.start()
            online.start()
            ms.start()
        }

        fun stop() {
            music.stop()
            online.stop()
            ms.stop()
            worker.post {
                stationNames.stop()
                worker.removeCallbacks(overlayPublish)
                publisher.stop()
            }
            thread.quitSafely()
        }

        fun reevaluate() {
            worker.post { evaluate() }
        }

        fun control(origin: FytOrigin, action: StockAction, onResult: (Boolean) -> Unit) {
            when (origin) {
                FytOrigin.MEDIA_MUSIC -> music.control(action, onResult)
                FytOrigin.MEDIA_ONLINE -> online.control(action, onResult)
                FytOrigin.RADIO, FytOrigin.MEDIA_BT -> {
                    val posted = worker.post {
                        val commands = if (origin == FytOrigin.RADIO) {
                            StockControls.radioCommands(action, arbiter.channel)
                        } else {
                            StockControls.btCommands(action, arbiter.channel)
                        }
                        // Nothing to do (next on a radio that is off) is no failure: nothing opens.
                        val sent = commands.all { ms.cmd(it.module, it.code, it.ints) }
                        Log.d(TAG, "$origin: $action on channel ${arbiter.channel} -> $commands ${if (sent) "sent" else "failed"}")
                        onResult(sent)
                    }
                    if (!posted) onResult(false)
                }
                else -> onResult(false)
            }
        }

        private fun client(kind: StockKind): SyuMediaClient? = when (kind) {
            StockKind.MEDIA_MUSIC -> music
            StockKind.MEDIA_ONLINE -> online
            else -> null
        }

        /** Works out the track of the source shown and publishes it if needed. Worker thread. */
        private fun evaluate() {
            val now = SystemClock.elapsedRealtime()
            val track = when (val kind = arbiter.shown) {
                StockKind.MEDIA_MUSIC, StockKind.MEDIA_ONLINE -> lastRead[kind]?.let { read ->
                    lastSong[kind]?.let { StockTracks.player(kind, it, read.playing, read.progressMs, read.sampledAtMs) }
                }
                StockKind.MEDIA_BT -> StockTracks.bt(bt, arbiter.channel, now)
                StockKind.RADIO ->
                    if (radioShown) StockTracks.radio(radio, arbiter.channel, now) else null
            }
            publisher.show(track)
        }

        /** The phone's song may be another one: its cover is not there yet, see [BtCoverTimes]. */
        private fun onBtTitle(title: String?) {
            if (!btTimes.onTitle(title, SystemClock.elapsedRealtime())) return
            btCover = null
            val song = ++btSong
            for (delay in BtCoverTimes.READ_DELAYS_MS) worker.postDelayed({ readBtCover(song) }, delay)
        }

        /** Reads the cover's file on another thread and keeps it if it is [song]'s. Worker thread. */
        private fun readBtCover(song: Int) {
            val path = btCoverPath
            if (path.isEmpty() || song != btSong) return
            AppScope.launch(Dispatchers.IO) {
                val file = File(path)
                val modified = file.lastModified()
                val bytes = Stations.read(file)
                worker.post {
                    if (song != btSong || bytes == null || bytes.contentEquals(btCover)) return@post
                    val fresh = btTimes.isFresh(modified, System.currentTimeMillis(), SystemClock.elapsedRealtime())
                    Log.d(TAG, "BT cover $path, modified $modified: ${if (fresh) "this song's" else "an earlier song's"}")
                    if (!fresh) return@post
                    btCover = bytes
                    main.post { FytPlayerBus.publishCover(FytOrigin.MEDIA_BT) }
                }
            }
        }

        private fun publishOverlaySoon() {
            if (overlayPending) return
            overlayPending = true
            worker.postDelayed(overlayPublish, DEBOUNCE_MS)
        }

        private inner class PlayerListener : SyuMediaClient.Listener {
            override fun onRead(read: SyuMediaRead) {
                val song = read.song?.takeUnless { it.isPlaceholder }
                if (song != null) lastSong[read.kind] = song
                lastRead[read.kind] = read
                val before = arbiter.shown
                if (arbiter.onPlayerRead(read.kind, read.playing, read.sampledAtMs)) {
                    if (before == StockKind.RADIO) stationNames.onRadioHidden()
                    evaluate()
                }
            }

            override fun onGone(kind: StockKind) {
                lastRead.remove(kind)
                lastSong.remove(kind)
                if (arbiter.onPlayerGone(kind)) evaluate()
            }
        }

        private inner class MsListener : MsToolkitClient.Listener {
            override fun onUpdate(module: Int, code: Int, ints: IntArray?, strs: Array<String?>?) {
                val int = ints?.firstOrNull()
                val str = strs?.firstOrNull().orEmpty()
                when (module) {
                    MsProtocol.MODULE_MAIN -> if (code == MsProtocol.MAIN_APP_ID && int != null) onChannel(int)
                    MsProtocol.MODULE_RADIO -> {
                        when (code) {
                            MsProtocol.RADIO_FREQ -> if (int != null && int != radio.freq) {
                                radio = radio.withFreq(int)
                                if (arbiter.shown == StockKind.RADIO) stationNames.request(int)
                            }
                            MsProtocol.RADIO_PS -> radio = radio.withPs(str)
                            MsProtocol.RADIO_TEXT -> radio = radio.withText(str)
                        }
                        if (arbiter.shown == StockKind.RADIO) publishOverlaySoon()
                    }
                    MsProtocol.MODULE_BT -> {
                        bt = when (code) {
                            MsProtocol.BT_TITLE -> bt.withTitle(str, SystemClock.elapsedRealtime())
                            MsProtocol.BT_ARTIST -> bt.withArtist(str)
                            MsProtocol.BT_ALBUM -> bt.withAlbum(str)
                            MsProtocol.BT_PLAY_STATE -> bt.copy(phonePlaying = int == 1)
                            else -> bt
                        }
                        when (code) {
                            MsProtocol.BT_TITLE -> onBtTitle(str)
                            MsProtocol.BT_COVER -> {
                                btCoverPath = str
                                readBtCover(btSong)
                            }
                        }
                        if (code != MsProtocol.BT_COVER && arbiter.shown == StockKind.MEDIA_BT) publishOverlaySoon()
                    }
                }
            }

            private fun onChannel(channel: Int) {
                val before = arbiter.shown
                if (arbiter.onChannel(channel, SystemClock.elapsedRealtime())) {
                    val shown = arbiter.shown
                    Log.d(TAG, "channel $channel: $shown is shown")
                    if (before == StockKind.RADIO) stationNames.onRadioHidden()
                    when (shown) {
                        StockKind.RADIO -> {
                            ms.registerAgain(MsProtocol.MODULE_RADIO)
                            stationNames.onRadioShown()
                            stationNames.request(radio.freq)
                        }
                        StockKind.MEDIA_BT -> ms.registerAgain(MsProtocol.MODULE_BT)
                        else -> client(shown)?.requestRefresh() // its last read may be old
                    }
                }
                // BT and the radio play only on their channel: what is shown may have stopped.
                evaluate()
            }

            override fun onGone() {
                arbiter.onChannelLost()
                radio = RadioState()
                bt = BtState()
                if (arbiter.shown.overlay) evaluate()
            }
        }
    }
}
